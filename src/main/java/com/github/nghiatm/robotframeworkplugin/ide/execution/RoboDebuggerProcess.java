package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.PythonLineBreakpointHandler;
import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.RobotLineBreakpointHandler;
import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.RobotLineBreakpointProperties;
import com.intellij.execution.filters.TextConsoleBuilder;
import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.filters.UrlFilter;
import com.intellij.execution.process.KillableProcessHandler;
import com.intellij.execution.process.ProcessAdapter;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.ExecutionConsole;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.MessageType;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.ColoredTextContainer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.XDebuggerUtil;
import com.intellij.xdebugger.XExpression;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.breakpoints.XBreakpoint;
import com.intellij.xdebugger.breakpoints.XBreakpointHandler;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider;
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator;
import com.intellij.xdebugger.frame.XCompositeNode;
import com.intellij.xdebugger.frame.XExecutionStack;
import com.intellij.xdebugger.frame.XNamedValue;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XSuspendContext;
import com.intellij.xdebugger.frame.XValueChildrenList;
import com.intellij.xdebugger.frame.XValueModifier;
import com.intellij.xdebugger.frame.XValueNode;
import com.intellij.xdebugger.frame.XValuePlace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * XDebugProcess that communicates with the bundled rf_debugger_listener.py
 * via the simple line-based protocol in RobotDebugServer.
 */
public class RoboDebuggerProcess extends XDebugProcess {

    private static final Logger LOG = Logger.getInstance(RoboDebuggerProcess.class);
    private static final int INITIAL_BREAKPOINT_HANDSHAKE_DELAY_MS = 300;

    private final RobotDebugServer server;
    private final List<String> discoveredRobotBreakpointLocations = new ArrayList<>();
    private volatile boolean staleBreakpointWarningShown = false;
    private final ProcessHandler processHandler;
    private final RobotLineBreakpointHandler breakpointHandler;
    private final PythonLineBreakpointHandler pyBreakpointHandler;
    private final RobotWslPathMapper pathMapper;

    /** breakpointsByFile: file path → set of 0-based line numbers (IntelliJ convention) */
    private final Map<String, Set<Integer>> breakpointsByFile = new ConcurrentHashMap<>();

    /** Python (pydevd) DAP-like client. Created lazily when we connect to the
     *  pydevd listener port. Null when the channel is not in use. */
    private volatile com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient pydevdClient;
    /** Set when pydevd delivered a CMD_THREAD_SUSPEND notification, so
     *  {@link #resume} / step methods know to forward the action to pydevd
     *  in addition to the Robot channel. */
    private volatile boolean suspendedByPy = false;
    /** breakpoint_id (assigned by us) → (file, 1-based line).  Used to build
     *  an XSuspendContext when pydevd reports a stop (it doesn't include
     *  the source location in the suspend notification, only in a follow-up
     *  GET_THREAD_STACK — for now we just remember the location of the
     *  most recent BP we installed). */
    private final Map<Integer, AbstractMap.SimpleEntry<String, Integer>> pyBpIdToLoc =
            new ConcurrentHashMap<>();
    /** Pre-bound ServerSocket handed to us by the runner, so the subprocess
     *  has a known port to connect to from the first byte. Null when the
     *  Python (pydevd) channel is disabled. */
    private @org.jetbrains.annotations.Nullable java.net.ServerSocket pydevdListenerSocket;
    /** Python breakpoints that arrived before the pydevd client connected. */
    private final Map<String, Set<Integer>> pyBreakpointsByFile = new ConcurrentHashMap<>();
    /** Monotonically increasing IDs we assign to breakpoints for CMD_SET_BREAK. */
    private final java.util.concurrent.atomic.AtomicInteger pyBpId = new java.util.concurrent.atomic.AtomicInteger(1);

    /**
     * Set when ENDED is received from the listener's end_suite callback, meaning all
     * tests completed naturally.  When true, stop() does NOT kill the RF process again
     * (destroyProcess() was already called from onEnded; double-killing is harmless but noisy).
     */
    private volatile boolean rfTestsDone = false;

    public RoboDebuggerProcess(@NotNull XDebugSession session,
                                @NotNull RobotDebugServer server,
                                @NotNull ProcessHandler processHandler) {
        this(session, server, processHandler, null);
    }

    public RoboDebuggerProcess(@NotNull XDebugSession session,
                                @NotNull RobotDebugServer server,
                                @NotNull ProcessHandler processHandler,
                                @org.jetbrains.annotations.Nullable java.net.ServerSocket pydevdListenerSocket) {
        super(session);
        this.server = server;
        this.processHandler = processHandler;
        this.pydevdListenerSocket = pydevdListenerSocket;
        this.pathMapper = RobotWslPathMapper.create(session.getProject(), RobotRunProfileState.getRobotPythonSdk(session.getProject()));
        this.breakpointHandler = new RobotLineBreakpointHandler(this);
        this.pyBreakpointHandler = new PythonLineBreakpointHandler(this);

        server.setOnStopped(this::handleStopped);
        server.setOnEnded(() -> {
            // All tests finished (ENDED from end_suite) or socket was closed.
            // Ask the process to exit first; if it lingers, escalate to a force kill
            // so IntelliJ receives processTerminated and fully closes the debug tab.
            rfTestsDone = true;
            terminateProcessAfterRunEnds();
        });

        // Spin up the Python (pydevd) channel if a port was reserved for it.
        // All exceptions are caught — a broken pydevd channel must never
        // affect the RF keyword-level path.
        if (pydevdListenerSocket != null) {
            ApplicationManager.getApplication().executeOnPooledThread(this::connectPydevd);
        } else {
            LOG.info("RoboDebuggerProcess: pydevd listener socket is null, Python debug disabled");
        }

        // When the OS process exits, stop the debug session.
        processHandler.addProcessListener(new ProcessAdapter() {
            @Override
            public void processTerminated(@NotNull ProcessEvent event) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!getSession().isStopped()) getSession().stop();
                });
            }
        });

        // Start handshake in background. A short delay lets IntelliJ register
        // existing breakpoints via registerBreakpoint() before we send READY.
        // NOTE: startNotify() is called by createConsole() — do NOT call it here;
        // calling it twice causes a SEVERE "startNotify called already" log error.
        ApplicationManager.getApplication().executeOnPooledThread(this::runHandshake);
    }

    private void runHandshake() {
        try {
            refreshDiscoveredRobotBreakpoints();
            LOG.info("Robot debugger discovered " + discoveredRobotBreakpointLocations.size() + " Robot-file breakpoint(s) before handshake");
            // Accept the connection IMMEDIATELY — the Python listener is blocked
            // waiting for READY, so the process won't exit. Only after the TCP
            // connection is established do we pause to let IntelliJ finish
            // registering breakpoints before sending READY.
            server.acceptAndHandshake(toOneBasedMap(), INITIAL_BREAKPOINT_HANDSHAKE_DELAY_MS);
            LOG.info("Robot debugger registered " + countRegisteredBreakpoints() + " breakpoint(s) across " + breakpointsByFile.size() + " file(s) at handshake time");
            reportBreakpointRegistrationIssuesIfNeeded();
            server.startReadLoop();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // If the session was already stopped (user clicked Stop, or process
            // exited normally), a SocketException is expected — don't show dialog.
            if (!getSession().isStopped()) {
                LOG.warn("Debug handshake failed", e);
                ApplicationManager.getApplication().invokeLater(() ->
                        getSession().reportError("Debug handshake failed: " + e.getMessage()));
            } else {
                LOG.debug("Debug handshake interrupted because session stopped", e);
            }
        }
    }

    private void terminateProcessAfterRunEnds() {
        if (processHandler.isProcessTerminated()) {
            return;
        }

        processHandler.destroyProcess();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }

            if (processHandler.isProcessTerminated()) {
                return;
            }

            if (processHandler instanceof KillableProcessHandler) {
                ((KillableProcessHandler) processHandler).killProcess();
            } else {
                processHandler.destroyProcess();
            }
        });
    }

    /** Converts internal 0-based line map to 1-based for the listener. */
    private Map<String, Set<Integer>> toOneBasedMap() {
        Map<String, Set<Integer>> result = new ConcurrentHashMap<>();
        for (Map.Entry<String, Set<Integer>> entry : breakpointsByFile.entrySet()) {
            Set<Integer> lines1 = ConcurrentHashMap.newKeySet();
            for (int line0 : entry.getValue()) lines1.add(line0 + 1);
            result.put(entry.getKey(), lines1);
        }
        return result;
    }

    private void refreshDiscoveredRobotBreakpoints() {
        discoveredRobotBreakpointLocations.clear();
        XBreakpoint<?>[] allBreakpoints = XDebuggerManager.getInstance(getSession().getProject())
                .getBreakpointManager()
                .getAllBreakpoints();
        for (XBreakpoint<?> breakpoint : allBreakpoints) {
            if (!(breakpoint instanceof XLineBreakpoint<?>)) {
                continue;
            }
            XSourcePosition position = ((XLineBreakpoint<?>) breakpoint).getSourcePosition();
            if (position == null || !isRobotBreakpointFile(position.getFile())) {
                continue;
            }
            String location = canonicalBreakpointLocation(position);
            discoveredRobotBreakpointLocations.add(location);
            LOG.info("Discovered Robot-file breakpoint in manager: " + location + " type=" + breakpoint.getType().getId());
        }
    }

    private void reportBreakpointRegistrationIssuesIfNeeded() {
        if (staleBreakpointWarningShown) {
            return;
        }
        if (discoveredRobotBreakpointLocations.isEmpty()) {
            LOG.info("Robot debugger started with no Robot-file breakpoints in the breakpoint manager");
            return;
        }
        if (!breakpointsByFile.isEmpty()) {
            LOG.info("Robot debugger has registered breakpoint(s) for this session");
            return;
        }
        staleBreakpointWarningShown = true;
        String message = "Robot-file breakpoints were found, but none were registered for this debug session. " +
                "These breakpoints are likely stale or of the wrong type. Remove and re-add the gutter breakpoint, then restart debugging.";
        LOG.warn(message + " Discovered breakpoints: " + discoveredRobotBreakpointLocations);
        getSession().reportMessage(message, MessageType.WARNING);
    }

    private int countRegisteredBreakpoints() {
        int count = 0;
        for (Set<Integer> lines : breakpointsByFile.values()) {
            count += lines.size();
        }
        return count;
    }

    private boolean isRobotBreakpointFile(@NotNull VirtualFile file) {
        String extension = file.getExtension();
        return "robot".equalsIgnoreCase(extension) || "resource".equalsIgnoreCase(extension);
    }

    private @NotNull String canonicalBreakpointLocation(@NotNull XSourcePosition position) {
        String path = position.getFile().getPath();
        try {
            path = new java.io.File(path).getCanonicalPath();
        } catch (Exception ignored) {
        }
        path = normalizeRobotRuntimePath(path);
        return path + ":" + (position.getLine() + 1);
    }

    private @NotNull String normalizeRobotRuntimePath(@NotNull String idePath) {
        String runtimePath = pathMapper.toRuntimePath(idePath);
        return pathMapper.normalizeRuntimePath(runtimePath);
    }

    private @NotNull String mapRuntimePathToIde(@NotNull String runtimePath) {
        String idePath = pathMapper.toIdePath(runtimePath);
        return idePath != null ? idePath : runtimePath;
    }

    private @Nullable VirtualFile findIdeFileForRuntimePath(@NotNull String runtimePath) {
        String idePath = mapRuntimePathToIde(runtimePath);
        VirtualFile vf = LocalFileSystem.getInstance().findFileByPath(idePath);
        if (vf == null) {
            vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(idePath);
        }
        if (vf == null && !idePath.equals(runtimePath)) {
            vf = LocalFileSystem.getInstance().findFileByPath(runtimePath);
            if (vf == null) {
                vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(runtimePath);
            }
        }
        return vf;
    }

    // ── breakpoints ───────────────────────────────────────────────────────────

    public void registerBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> bp) {
        XSourcePosition pos = bp.getSourcePosition();
        if (pos == null) return;
        String path = pos.getFile().getPath();
        // Use canonical path to resolve symlinks (e.g. macOS /tmp → /private/tmp)
        try {
            path = new java.io.File(path).getCanonicalPath();
        } catch (Exception ignored) {}
        path = normalizeRobotRuntimePath(path);
        int line = pos.getLine(); // 0-based
        LOG.info("Registering Robot breakpoint for session: " + path + ":" + (line + 1));
        breakpointsByFile.computeIfAbsent(path, k -> ConcurrentHashMap.newKeySet()).add(line);
        server.addBreakpoint(path, line + 1); // listener uses 1-based
    }

    public void unregisterBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> bp) {
        XSourcePosition pos = bp.getSourcePosition();
        if (pos == null) return;
        String path = pos.getFile().getPath();
        try {
            path = new java.io.File(path).getCanonicalPath();
        } catch (Exception ignored) {}
        path = normalizeRobotRuntimePath(path);
        int line = pos.getLine();
        Set<Integer> lines = breakpointsByFile.get(path);
        if (lines != null) lines.remove(line);
        server.removeBreakpoint(path, line + 1);
    }

    // ── stopped event ─────────────────────────────────────────────────────────

    private void handleStopped(@NotNull String filePath, int lineNo1Based) {
        LOG.warn("handleStopped: filePath=" + filePath + " line=" + lineNo1Based);
        String idePath = mapRuntimePathToIde(filePath);
        VirtualFile vf = findIdeFileForRuntimePath(filePath);
        if (vf == null) {
            LOG.warn("handleStopped: VirtualFile not found for path: " + filePath + " mapped=" + idePath);
        }
        final VirtualFile finalVf = vf;
        final int line0 = lineNo1Based - 1; // convert to 0-based
        final String displayPath = vf != null ? vf.getPath() : idePath;

        ApplicationManager.getApplication().invokeLater(() ->
                getSession().positionReached(new RobotSuspendContext(finalVf, line0, displayPath, server)));
    }

    // ── XDebugProcess ─────────────────────────────────────────────────────────

    @Override
    protected @Nullable ProcessHandler doGetProcessHandler() {
        return processHandler;
    }

    /**
     * Creates the output console and attaches it to the process handler so that
     * robot's stdout/stderr appear in the debug console.
     * Also calls startNotify() here — at this point the console is attached so
     * no output will be lost (robot is still blocked waiting for READY).
     */
    @Override
    public @NotNull ExecutionConsole createConsole() {
        TextConsoleBuilder builder = TextConsoleBuilderFactory.getInstance()
                .createBuilder(getSession().getProject());
        builder.addFilter(new UrlFilter());
        builder.addFilter(new RobotLocalFileHyperlinkFilter(getSession().getProject()));
        builder.addFilter(new RobotReportHyperlinkFilter(getSession().getProject()));
        ConsoleView console = builder.getConsole();
        console.attachToProcess(processHandler);
        // Start the stdout/stderr reader thread so RF output appears in the console
        // and processTerminated fires when the process exits.
        // This is the ONLY call to startNotify() — do not call it in the constructor
        // or anywhere else (a second call logs a SEVERE "startNotify called already").
        processHandler.startNotify();
        return console;
    }

    @Override
    public @NotNull XDebuggerEditorsProvider getEditorsProvider() {
        return new RobotDebuggerEditorsProvider();
    }

    @Override
    public XBreakpointHandler<?>[] getBreakpointHandlers() {
        return new XBreakpointHandler<?>[]{breakpointHandler, pyBreakpointHandler};
    }

    // ── Python (pydevd) channel — fully isolated helpers ────────────────

    private void connectPydevd() {
        try {
            if (pydevdListenerSocket == null) {
                LOG.info("RoboDebuggerProcess: no pydevd listener socket; Python debug disabled");
                return;
            }
            // Drop stale state from any previous connect.  pydevd's BP ids
            // are per-session, so reusing old ids would silently fail.
            pyBpIdToLoc.clear();
            pyBpId.set(1);
            pyBreakpointsByFile.clear();
            int pydevdPort = pydevdListenerSocket.getLocalPort();
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient client =
                    new com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient("127.0.0.1", pydevdPort);
            client.setListenerSocket(pydevdListenerSocket);
            // Tell pydevd where the project is — needed so it can normalise
            // breakpoint paths to actual files on disk.
            String basePath = getSession().getProject().getBasePath();
            if (basePath != null) {
                String runtimeBasePath = normalizeRobotRuntimePath(basePath);
                client.setProjectRoots(java.util.Collections.singletonList(runtimeBasePath));
                LOG.info("RoboDebuggerProcess: pydevd project root = " + runtimeBasePath);
            }
            client.setOnStopped(() -> ApplicationManager.getApplication().invokeLater(this::onPyStopped));
            client.setOnStoppedAt((file, line) ->
                    ApplicationManager.getApplication().invokeLater(() -> onPyStoppedAt(file, line)));
            client.setOnTerminated(() -> {
                com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient old = pydevdClient;
                pydevdClient = null;
                if (old != null) old.disconnect();
                // Drop all cached BP ids from the previous session — pydevd
                // resets its own counter on the new connect, so old ids
                // would be stale and `CMD_REMOVE_BREAK` for them would be
                // silently ignored (or worse, removed in error).
                pyBpIdToLoc.clear();
                pyBpId.set(1);
                pyBreakpointsByFile.clear();
            });
            if (!client.connect()) {
                LOG.warn("RoboDebuggerProcess: failed to connect pydevd client to port " + pydevdPort);
                return;
            }
            pydevdClient = client;
            // Push any BP that arrived before connect
            for (Map.Entry<String, Set<Integer>> e : pyBreakpointsByFile.entrySet()) {
                for (Integer line : e.getValue()) {
                    installPyBreakpoint(e.getKey(), line);
                }
            }
        } catch (Exception e) {
            LOG.warn("RoboDebuggerProcess: connectPydevd error — " + e.getMessage());
        }
    }

    private void onPyStopped() {
        if (getSession().isStopped()) return;
        LOG.warn("RoboDebuggerProcess: pydevd reported a stop event (no location)");
    }

    /**
     * Build a minimal XSuspendContext for a pydevd stop event and show it on
     * the session.  pydevd's single-notification doesn't include file/line,
     * so we look up the most recently installed breakpoint that hasn't been
     * cleared and use that as the "current" location — good enough for the
     * resume/step actions to work, even if the highlighted line is the
     * breakpoint location rather than the exact stop point.
     */
    private void onPyStoppedAt(String file, int line1Based) {
        if (getSession().isStopped()) return;

        // Prefer the location reported by pydevd in the CMD_THREAD_SUSPEND XML
        // (always accurate — it's the actual frame the tracer hit).  Fall back
        // to the last installed BP location if pydevd somehow passed us an
        // empty file (older pydevd builds that use only the 157 notification).
        String locFile;
        int locLine1;
        if (file != null && !file.isEmpty() && line1Based > 0) {
            locFile = file;
            locLine1 = line1Based;
        } else {
            AbstractMap.SimpleEntry<String, Integer> loc = null;
            for (AbstractMap.SimpleEntry<String, Integer> v : pyBpIdToLoc.values()) {
                loc = v;  // ConcurrentHashMap iteration order is not stable; take
            }            // any one — BP is usually unique per debug session.
            if (loc == null) {
                LOG.warn("RoboDebuggerProcess: pydevd stop, but no BP location known");
                onPyStopped();
                return;
            }
            locFile = loc.getKey();
            locLine1 = loc.getValue();
        }

        String ideLocFile = mapRuntimePathToIde(locFile);
        VirtualFile vf = findIdeFileForRuntimePath(locFile);
        if (vf == null) {
            LOG.warn("RoboDebuggerProcess: pydevd stop but VirtualFile not found: " + locFile + " mapped=" + ideLocFile);
            onPyStopped();
            return;
        }
        int line0 = Math.max(0, locLine1 - 1);
        XSourcePosition pos = XDebuggerUtil.getInstance().createPosition(vf, line0);
        LOG.info("RoboDebuggerProcess: pydevd stop at " + locFile + ":" + locLine1);
        suspendedByPy = true;
        getSession().positionReached(new PySuspendContext(vf, line0, pos, this));
    }

    /** Public hook used by PythonLineBreakpointHandler.registerBreakpoint. */
    public void installPyBreakpoint(@NotNull String file, int line0Based) {
        String runtimeFile = normalizeRobotRuntimePath(file);
        int line1Based = line0Based + 1;
        pyBreakpointsByFile.computeIfAbsent(runtimeFile, k -> ConcurrentHashMap.newKeySet()).add(line0Based);
        com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient client = pydevdClient;
        LOG.info("RoboDebuggerProcess: installPyBreakpoint file=" + runtimeFile + " line=" + line1Based + " client=" + (client != null ? "ready" : "null"));
        if (client != null) {
            int id = pyBpId.getAndIncrement();
            pyBpIdToLoc.put(id, new AbstractMap.SimpleEntry<>(runtimeFile, line1Based));
            client.setBreakpoint(id, runtimeFile, line1Based);
        }
        // If the client isn't connected yet, the BP will be sent after
        // connectPydevd() pushes queued breakpoints.
    }

    /** Public hook used by PythonLineBreakpointHandler.unregisterBreakpoint. */
    public void clearPyBreakpoint(@NotNull String file, int line0Based) {
        String runtimeFile = normalizeRobotRuntimePath(file);
        int line1Based = line0Based + 1;
        Set<Integer> lines = pyBreakpointsByFile.get(runtimeFile);
        if (lines != null) lines.remove(line0Based);
        // Find the assigned breakpoint id for this (file,line) and tell
        // pydevd to remove it.  We have to scan the map because the
        // listener doesn't carry the id around.
        Integer bpId = null;
        for (Map.Entry<Integer, AbstractMap.SimpleEntry<String, Integer>> e
                : pyBpIdToLoc.entrySet()) {
            AbstractMap.SimpleEntry<String, Integer> v = e.getValue();
            if (runtimeFile.equals(v.getKey()) && line1Based == v.getValue()) {
                bpId = e.getKey();
                break;
            }
        }
        if (bpId != null) {
            pyBpIdToLoc.remove(bpId);
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient client = pydevdClient;
            if (client != null) {
                LOG.info("RoboDebuggerProcess: clearPyBreakpoint file=" + runtimeFile + " line=" + line1Based + " id=" + bpId);
                client.removeBreakpoint(bpId, runtimeFile);
            }
        }
    }

    @Override
    public void resume(@Nullable XSuspendContext context) {
        // Forward the resume action to BOTH channels.  The Robot listener
        // ignores CONTINUE unless a keyword is currently paused on its
        // side, and pydevd ignores it unless a thread is suspended there,
        // so the cross-talk is safe.
        if (suspendedByPy) {
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = pydevdClient;
            if (c != null) c.resume();
            suspendedByPy = false;
        }
        server.sendContinue();
    }

    @Override
    public void startStepOver(@Nullable XSuspendContext context) {
        if (suspendedByPy) {
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = pydevdClient;
            if (c != null) c.stepOver();
            suspendedByPy = false;
            return;
        }
        server.sendStepOver();
    }

    @Override
    public void startStepInto(@Nullable XSuspendContext context) {
        if (suspendedByPy) {
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = pydevdClient;
            if (c != null) c.stepInto();
            suspendedByPy = false;
            return;
        }
        server.sendStepInto();
    }

    @Override
    public void startStepOut(@Nullable XSuspendContext context) {
        // pydevd has no direct "step out" via the simple wire commands we use,
        // and the Robot listener doesn't model step-out either — treat both
        // as continue.
        if (suspendedByPy) {
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = pydevdClient;
            if (c != null) c.resume();
            suspendedByPy = false;
            return;
        }
        server.sendContinue();
    }

    @Override
    public void stop() {
        server.sendStop();
        server.close();
        // destroyProcess() was already called from onEnded when tests finish naturally.
        // Only call it here if the user clicked Stop before tests were done.
        if (!rfTestsDone && !processHandler.isProcessTerminated()) {
            processHandler.destroyProcess();
        }
    }

    // ── suspend context / stack frame ─────────────────────────────────────────

    private static class RobotSuspendContext extends XSuspendContext {
        private final RobotExecutionStack stack;

        RobotSuspendContext(@Nullable VirtualFile vf, int line0, @NotNull String rawPath,
                            @NotNull RobotDebugServer server) {
            this.stack = new RobotExecutionStack(vf, line0, rawPath, server);
        }

        @Override
        public @Nullable XExecutionStack getActiveExecutionStack() {
            return stack;
        }

        @Override
        public XExecutionStack @NotNull [] getExecutionStacks() {
            return new XExecutionStack[]{stack};
        }
    }

    private static class RobotExecutionStack extends XExecutionStack {
        private final RobotStackFrame topFrame;

        RobotExecutionStack(@Nullable VirtualFile vf, int line0, @NotNull String rawPath,
                            @NotNull RobotDebugServer server) {
            super("Robot Framework");
            this.topFrame = new RobotStackFrame(vf, line0, rawPath, server);
        }

        @Override
        public @Nullable XStackFrame getTopFrame() {
            return topFrame;
        }

        @Override
        public void computeStackFrames(int firstFrameIndex, @NotNull XStackFrameContainer container) {
            List<XStackFrame> frames = firstFrameIndex == 0
                    ? Collections.singletonList(topFrame)
                    : new ArrayList<>();
            container.addStackFrames(frames, true);
        }
    }

    private static class RobotStackFrame extends XStackFrame {
        @Nullable private final VirtualFile vf;
        private final int line0;
        @NotNull private final String rawPath;
        @NotNull private final RobotDebugServer server;

        RobotStackFrame(@Nullable VirtualFile vf, int line0, @NotNull String rawPath,
                        @NotNull RobotDebugServer server) {
            this.vf      = vf;
            this.line0   = line0;
            this.rawPath = rawPath;
            this.server  = server;
        }

        @Override
        public @Nullable XSourcePosition getSourcePosition() {
            if (vf == null) return null;
            return XDebuggerUtil.getInstance().createPosition(vf, line0);
        }

        /** Populate the Variables panel by requesting current RF variables. */
        @Override
        public void computeChildren(@NotNull XCompositeNode node) {
            CompletableFuture<List<RobotVariable>> future = server.requestVars();
            future.orTimeout(5, TimeUnit.SECONDS)
                    .thenAccept(vars -> {
                        XValueChildrenList list = new XValueChildrenList();
                        for (RobotVariable v : vars) {
                            list.add(v.name, new RobotXValue(v, server));
                        }
                        node.addChildren(list, true);
                    })
                    .exceptionally(ex -> {
                        node.addChildren(new XValueChildrenList(), true);
                        return null;
                    });
        }

        @Override
        public void customizePresentation(@NotNull ColoredTextContainer component) {
            String name = rawPath.contains("/")
                    ? rawPath.substring(rawPath.lastIndexOf('/') + 1)
                    : rawPath;
            component.append(name, SimpleTextAttributes.REGULAR_ATTRIBUTES);
            component.append(":" + (line0 + 1), SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
    }

    // ── Python (pydevd) suspend context ──────────────────────────────────
    // pydevd doesn't include source location in its single-notification
    // suspend event, so we synthesise an XSuspendContext from the file/line
    // of the most recently installed Python breakpoint.  The IDE highlights
    // that line and the resume/step buttons work — good enough for the MVP.
    private static class PySuspendContext extends XSuspendContext {
        private final PyExecutionStack stack;

        PySuspendContext(@NotNull VirtualFile vf, int line0, @NotNull XSourcePosition pos,
                         @NotNull RoboDebuggerProcess process) {
            this.stack = new PyExecutionStack(vf, line0, pos, process);
        }

        @Override
        public @Nullable XExecutionStack getActiveExecutionStack() { return stack; }

        @Override
        public XExecutionStack @NotNull [] getExecutionStacks() {
            return new XExecutionStack[]{stack};
        }
    }

    private static class PyExecutionStack extends XExecutionStack {
        private final PyStackFrame topFrame;

        PyExecutionStack(@NotNull VirtualFile vf, int line0, @NotNull XSourcePosition pos,
                         @NotNull RoboDebuggerProcess process) {
            super("Python (" + vf.getName() + ")");
            this.topFrame = new PyStackFrame(vf, line0, pos, process);
        }

        @Override
        public @Nullable XStackFrame getTopFrame() { return topFrame; }

        @Override
        public void computeStackFrames(int firstFrameIndex, @NotNull XStackFrameContainer container) {
            // We only have the top frame.  Asking for later frames returns
            // an empty list and `isLastPart = true` to terminate the request.
            if (firstFrameIndex == 0) {
                container.addStackFrames(Collections.singletonList(topFrame), true);
            } else {
                container.addStackFrames(Collections.emptyList(), true);
            }
        }
    }

    private static class PyStackFrame extends XStackFrame {
        @NotNull private final VirtualFile vf;
        private final int line0;
        @NotNull private final XSourcePosition pos;
        @NotNull private final RoboDebuggerProcess process;

        PyStackFrame(@NotNull VirtualFile vf, int line0, @NotNull XSourcePosition pos,
                     @NotNull RoboDebuggerProcess process) {
            this.vf = vf;
            this.line0 = line0;
            this.pos = pos;
            this.process = process;
        }

        @Override
        public @Nullable XSourcePosition getSourcePosition() { return pos; }

        @Override
        public @Nullable XDebuggerEvaluator getEvaluator() {
            // Enables Watches tab + Evaluate dialog in the IDE.
            return new PyEvaluator(process);
        }

        @Override
        public void customizePresentation(@NotNull ColoredTextContainer component) {
            component.append(vf.getName(), SimpleTextAttributes.REGULAR_ATTRIBUTES);
            component.append(":" + (line0 + 1), SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }

        @Override
        public void computeChildren(@NotNull XCompositeNode node) {
            // MUST call addChildren (even with EMPTY) or the IDE debugger tab
            // hangs in "collecting data..." state and disables all resume/step buttons.
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = process.pydevdClient;
            if (c == null) {
                node.addChildren(XValueChildrenList.EMPTY, true);
                return;
            }
            // pydevd emits <var name="x" type="T" qualifier="..." value="v"/> for
            // builtins, with attributes possibly in different orders.  Tolerant
            // pattern: capture name, type, value in any order.
            Pattern varPattern = Pattern.compile(
                    "<var\\s+[^>]*?name=\"([^\"]+)\"[^>]*?type=\"([^\"]*)\"[^>]*?value=\"([^\"]*)\"");
            c.requestVariables(xml -> {
                if (node.isObsolete()) return;
                if (xml == null) {
                    node.addChildren(XValueChildrenList.EMPTY, true);
                    return;
                }
                XValueChildrenList list = new XValueChildrenList();
                Matcher m = varPattern.matcher(xml);
                while (m.find()) {
                    String name = m.group(1);
                    String type = m.group(2);
                    String value = m.group(3);
                    list.add(name, new PyVariableValue(name, type, value, process));
                }
                LOG.info("RoboDebuggerProcess: parsed " + list.size() + " variable(s) for frame");
                node.addChildren(list, true);
            });
        }
    }

    /**
     * Lightweight value shown in the Variables panel.  Supports setValue() and
     * child expansion for compound types (dict, list, tuple, set, custom
     * class instances).
     *
     * <p>Compound detection is heuristic — anything whose type name does NOT
     * start with a primitive name is treated as compound.  On expand, the
     * plugin sends {@code CMD_GET_VARIABLE} (110) with the variable's
     * {@code attrs} path and parses the response XML.
     */
    private static String urlDecode(String s) {
        if (s == null || s.indexOf('%') < 0) return s;
        try {
            return java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }

    private static class PyVariableValue extends XNamedValue {
        private final String name;
        private final String type;
        private volatile String value;
        private final RoboDebuggerProcess process;
        /** Tab-separated path used by pydevd to resolve this value. */
        private final String attrs;
        PyVariableValue(@NotNull String name, @NotNull String type, @NotNull String value,
                        @NotNull RoboDebuggerProcess process) {
            this(name, type, value, name, process);
        }

        PyVariableValue(@NotNull String name, @NotNull String type, @NotNull String value,
                        @NotNull String attrsRaw, @NotNull RoboDebuggerProcess process) {
            // pydevd's XML escapes each attribute value (name/type/value are
            // URL-encoded). Decode those for human display.
            // For dict keys, pydevd appends " (id)" to disambiguate non-string
            // keys; strip that suffix from the display name only.
            super(stripObjectIdSuffix(urlDecode(name)));
            this.name = urlDecode(name);
            this.type = urlDecode(type);
            this.value = urlDecode(value);
            // The attrs path passed to CMD_GET_VARIABLE must keep the EXACT
            // string pydevd emitted (the resolver does not decode it). So
            // children should be built from attrsRaw, NOT from a decoded name.
            this.attrs = attrsRaw;
            this.process = process;
        }

        /**
         * Strips the trailing {@code " (<digits>)"} object id that pydevd
         * appends to dict key names to disambiguate non-string keys.  Only
         * strips the suffix when the digits are preceded by a space and
         * surrounded by parentheses — leaves normal strings untouched.
         */
        private static String stripObjectIdSuffix(@NotNull String name) {
            int paren = name.lastIndexOf(" (");
            if (paren < 0 || !name.endsWith(")")) return name;
            String inside = name.substring(paren + 2, name.length() - 1);
            for (int i = 0; i < inside.length(); i++) {
                if (!Character.isDigit(inside.charAt(i))) return name;
            }
            return name.substring(0, paren);
        }

        @Override
        public void computePresentation(@NotNull XValueNode node, @NotNull XValuePlace place) {
            boolean compound = isCompound(type);
            node.setPresentation(null, type, value, compound);
        }

        @Override
        public void computeChildren(@NotNull XCompositeNode node) {
            if (!isCompound(type)) {
                super.computeChildren(node);
                return;
            }
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = process.pydevdClient;
            if (c == null) {
                node.setErrorMessage("No pydevd client");
                return;
            }
            c.requestVariableChildren(attrs, xml -> {
                if (xml == null) {
                    node.setErrorMessage("pydevd returned no children");
                    return;
                }
                XValueChildrenList list = parseVarChildrenXml(xml, attrs, process);
                node.addChildren(list, true);
            });
        }

        @Override
        public XValueModifier getModifier() {
            // Cannot edit compound children easily because pydevd's CMD_CHANGE_VARIABLE
            // replaces tab paths with dots (e.g. `obj.key` instead of `obj['key']`),
            // which breaks dictionary element assignment.  For now, only root variables
            // (no tab in their path) are editable.
            if (attrs.indexOf('\t') >= 0) return null;

            LOG.info("RoboDebuggerProcess: getModifier() called for " + name);
            return new XValueModifier() {
                @Override
                public void setValue(@NotNull XExpression expression,
                                     @NotNull XModificationCallback callback) {
                    LOG.info("RoboDebuggerProcess: setValue(" + name + " = " + expression.getExpression() + ")");
                    com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = process.pydevdClient;
                    if (c == null) {
                        LOG.warn("RoboDebuggerProcess: setValue: pydevdClient is null");
                        callback.errorOccurred("No pydevd client — debug session is not active for Python");
                        return;
                    }
                    c.setVariable(attrs, expression.getExpression(), xml -> {
                        if (xml == null) {
                            callback.errorOccurred("pydevd rejected the new value");
                            return;
                        }
                        // Response: <xml><var name="x" type="T" value="V"/></xml>
                        Pattern p = Pattern.compile("value=\"([^\"]*)\"");
                        Matcher m = p.matcher(xml);
                        if (m.find()) {
                            value = m.group(1);
                        }
                        callback.valueModified();
                    });
                }
            };
        }

        /** Heuristic: type names not starting with a primitive prefix are compound. */
        private static boolean isCompound(@NotNull String type) {
            if (type.isEmpty()) return false;
            // Strip the leading prefix; pydevd often returns things like
            // "dict", "list[int]", "MyClass", "MyClass$Inner", "MyClass()".
            String head = type;
            int paren = head.indexOf('(');
            if (paren > 0) head = head.substring(0, paren);
            int bracket = head.indexOf('[');
            if (bracket > 0) head = head.substring(0, bracket);
            int dot = head.indexOf('.');
            if (dot > 0) head = head.substring(0, dot);
            switch (head) {
                case "int":
                case "float":
                case "complex":
                case "bool":
                case "str":
                case "bytes":
                case "NoneType":
                case "type":
                    return false;
                default:
                    return true;
            }
        }
    }

    /**
     * Parses a CMD_GET_VARIABLE / CMD_GET_FRAME response into a list of
     * {@link PyVariableValue}.  Recurses one level: a child whose type is
     * also compound gets a longer {@code attrs} path so the next expand
     * re-fetches correctly.
     */
    private static XValueChildrenList parseVarChildrenXml(@NotNull String xml,
                                                          @NotNull String parentAttrs,
                                                          @NotNull RoboDebuggerProcess process) {
        XValueChildrenList list = new XValueChildrenList();
        // Match <var name="X" ... type="T" ... value="V" .../>
        Pattern p = Pattern.compile(
                "<var\\s+[^>]*?name=\"([^\"]+)\"[^>]*?type=\"([^\"]*)\"[^>]*?(?:qualifier=\"[^\"]*\"[^>]*?)?value=\"([^\"]*)\"");
        Matcher m = p.matcher(xml);
        int count = 0;
        while (m.find()) {
            String childNameRaw = m.group(1);   // URL-encoded, as pydevd emitted
            String childType = m.group(2);
            String childValue = m.group(3);
            // Decode the name once for human display, and the dict key for
            // pydevd's resolver.  The raw form still has %28/%29 instead of (),
            // which breaks DictResolver's "key contains '('" branch.
            String childName = urlDecode(childNameRaw);
            if (childName.indexOf('\t') >= 0 || childName.indexOf('\n') >= 0) {
                continue;
            }
            // attrs path must be the DECODED form so pydevd's resolver sees
            // real '(' and the matching id for dict keys (e.g. "'k2' (4540...)").
            String childAttrs = parentAttrs + "\t" + childName;
            list.add(childName, new PyVariableValue(childNameRaw, childType, childValue, childAttrs, process));
            count++;
        }
        LOG.info("RoboDebuggerProcess: parsed " + count + " child(ren) for attrs=" + parentAttrs);
        return list;
    }

    /**
     * Evaluator that forwards Watches / Evaluate-dialog expressions to pydevd
     * via CMD_EVALUATE_EXPRESSION.  Result is parsed from the XML response and
     * delivered to the IDE as an {@link PyVariableValue} child node.
     */
    private static class PyEvaluator extends XDebuggerEvaluator {
        private final RoboDebuggerProcess process;

        PyEvaluator(@NotNull RoboDebuggerProcess process) {
            this.process = process;
        }

        @Override
        public void evaluate(@NotNull String expression,
                             @NotNull XDebuggerEvaluator.XEvaluationCallback callback,
                             @Nullable XSourcePosition expressionPosition) {
            com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient c = process.pydevdClient;
            if (c == null) {
                callback.errorOccurred("No pydevd client");
                return;
            }
            c.evaluateExpression(expression, xml -> {
                if (xml == null) {
                    callback.errorOccurred("pydevd did not respond");
                    return;
                }
                // pydevd CMD_EVALUATE_EXPRESSION success response:
                //   <xml><var name="result" type="T" value="V"/></xml>
                // Error response:
                //   <xml><error ...>...</error></xml>
                if (xml.contains("<error")) {
                    callback.errorOccurred(xml);
                    return;
                }
                Pattern p = Pattern.compile(
                        "<var\\s+[^>]*?name=\"([^\"]+)\"[^>]*?type=\"([^\"]*)\"[^>]*?value=\"([^\"]*)\"");
                Matcher m = p.matcher(xml);
                if (!m.find()) {
                    callback.errorOccurred("pydevd returned an unexpected response");
                    return;
                }
                String type = m.group(2);
                String value = m.group(3);
                // Wrap the result in a PyVariableValue so the IDE can show it
                // with its type/value presentation.  Single XValue is enough —
                // Watches re-queries on every step so we don't need to keep state.
                PyVariableValue result = new PyVariableValue("Result", type, value, process);
                callback.evaluated(result);
            });
        }
    }
}
