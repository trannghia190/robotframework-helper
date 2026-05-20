package com.github.nghiatm.robotframeworkplugin.ide.execution;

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
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.breakpoints.XBreakpoint;
import com.intellij.xdebugger.breakpoints.XBreakpointHandler;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider;
import com.intellij.xdebugger.frame.XCompositeNode;
import com.intellij.xdebugger.frame.XExecutionStack;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XSuspendContext;
import com.intellij.xdebugger.frame.XValueChildrenList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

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

    /** breakpointsByFile: file path → set of 0-based line numbers (IntelliJ convention) */
    private final Map<String, Set<Integer>> breakpointsByFile = new ConcurrentHashMap<>();

    /**
     * Set when ENDED is received from the listener's end_suite callback, meaning all
     * tests completed naturally.  When true, stop() does NOT kill the RF process again
     * (destroyProcess() was already called from onEnded; double-killing is harmless but noisy).
     */
    private volatile boolean rfTestsDone = false;

    public RoboDebuggerProcess(@NotNull XDebugSession session,
                                @NotNull RobotDebugServer server,
                                @NotNull ProcessHandler processHandler) {
        super(session);
        this.server = server;
        this.processHandler = processHandler;
        this.breakpointHandler = new RobotLineBreakpointHandler(this);

        server.setOnStopped(this::handleStopped);
        server.setOnEnded(() -> {
            // All tests finished (ENDED from end_suite) or socket was closed.
            // Ask the process to exit first; if it lingers, escalate to a force kill
            // so IntelliJ receives processTerminated and fully closes the debug tab.
            rfTestsDone = true;
            terminateProcessAfterRunEnds();
        });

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
        return path + ":" + (position.getLine() + 1);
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
        int line = pos.getLine();
        Set<Integer> lines = breakpointsByFile.get(path);
        if (lines != null) lines.remove(line);
        server.removeBreakpoint(path, line + 1);
    }

    // ── stopped event ─────────────────────────────────────────────────────────

    private void handleStopped(@NotNull String filePath, int lineNo1Based) {
        LOG.warn("handleStopped: filePath=" + filePath + " line=" + lineNo1Based);
        VirtualFile vf = LocalFileSystem.getInstance().findFileByPath(filePath);
        if (vf == null) {
            // Try case-insensitive lookup on some systems
            vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(filePath);
        }
        if (vf == null) {
            LOG.warn("handleStopped: VirtualFile not found for path: " + filePath);
        }
        final VirtualFile finalVf = vf;
        final int line0 = lineNo1Based - 1; // convert to 0-based

        ApplicationManager.getApplication().invokeLater(() ->
                getSession().positionReached(new RobotSuspendContext(finalVf, line0, filePath, server)));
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
        return new XBreakpointHandler<?>[]{breakpointHandler};
    }

    @Override
    public void resume(@Nullable XSuspendContext context) {
        server.sendContinue();
    }

    @Override
    public void startStepOver(@Nullable XSuspendContext context) {
        server.sendStepOver();
    }

    @Override
    public void startStepInto(@Nullable XSuspendContext context) {
        server.sendStepInto();
    }

    @Override
    public void startStepOut(@Nullable XSuspendContext context) {
        // Listener doesn't distinguish step-out; treat as continue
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
}
