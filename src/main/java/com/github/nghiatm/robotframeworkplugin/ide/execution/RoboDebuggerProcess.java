package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.RobotLineBreakpointHandler;
import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.RobotLineBreakpointProperties;
import com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint.RobotLineBreakpointType;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.breakpoints.XBreakpointHandler;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider;
import com.intellij.xdebugger.frame.XExecutionStack;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XSuspendContext;
import com.intellij.xdebugger.XDebuggerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * XDebugProcess implementation that connects to a robotcode debug server
 * via the Debug Adapter Protocol (DAP) over TCP.
 */
public class RoboDebuggerProcess extends XDebugProcess {

    private final int port;
    private final DapClient dapClient = new DapClient();
    private final RobotLineBreakpointHandler breakpointHandler;
    private final AtomicInteger activeThreadId = new AtomicInteger(-1);

    // Pending breakpoints registered before DAP session is initialized
    private final Map<String, List<XLineBreakpoint<RobotLineBreakpointProperties>>> pendingBreakpoints =
            new ConcurrentHashMap<>();
    private volatile boolean sessionInitialized = false;

    public RoboDebuggerProcess(@NotNull XDebugSession session, int port) {
        super(session);
        this.port = port;
        this.breakpointHandler = new RobotLineBreakpointHandler(this);
        dapClient.setEventHandler(this::handleEvent);
        ApplicationManager.getApplication().executeOnPooledThread(this::initSession);
    }

    // ── lifecycle ────────────────────────────────────────────────────────────

    private void initSession() {
        try {
            // Wait for the robotcode debug server to start (up to 15s)
            connectWithRetry("127.0.0.1", port, 15_000, 200);

            JsonObject initArgs = new JsonObject();
            initArgs.addProperty("clientID", "RobotFrameworkHelper");
            initArgs.addProperty("clientName", "RobotFramework Helper");
            initArgs.addProperty("adapterID", "robotcode");
            initArgs.addProperty("locale", "en");
            initArgs.addProperty("linesStartAt1", true);
            initArgs.addProperty("columnsStartAt1", true);
            initArgs.addProperty("pathFormat", "path");
            initArgs.addProperty("supportsVariableType", true);
            dapClient.sendRequestSync("initialize", initArgs);
            // "initialized" event triggers sendAllBreakpoints() + configurationDone

        } catch (Exception e) {
            getSession().reportError("Failed to connect to robotcode debug server on port " + port + ": " + e.getMessage());
            getSession().stop();
        }
    }

    private void connectWithRetry(String host, int port, long timeoutMs, long retryMs) throws Exception {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            try {
                dapClient.connect(host, port);
                return;
            } catch (Exception ignored) {
                Thread.sleep(retryMs);
            }
        }
        throw new Exception("Timed out waiting for DAP server on " + host + ":" + port);
    }

    private void handleEvent(JsonObject event) {
        String eventName = event.has("event") ? event.get("event").getAsString() : "";
        switch (eventName) {
            case "initialized":
                sessionInitialized = true;
                sendAllBreakpoints();
                JsonObject cdArgs = new JsonObject();
                dapClient.sendRequestNoWait("configurationDone", cdArgs);
                break;
            case "stopped":
                handleStopped(event);
                break;
            case "terminated":
            case "exited":
                ApplicationManager.getApplication().invokeLater(() -> getSession().stop());
                break;
            default:
                break;
        }
    }

    private void handleStopped(JsonObject event) {
        JsonObject body = event.has("body") ? event.getAsJsonObject("body") : new JsonObject();
        int threadId = body.has("threadId") ? body.get("threadId").getAsInt() : 1;
        activeThreadId.set(threadId);

        // Query the top stack frame to get source position
        JsonObject stArgs = new JsonObject();
        stArgs.addProperty("threadId", threadId);
        stArgs.addProperty("startFrame", 0);
        stArgs.addProperty("levels", 20);
        JsonObject stResponse = dapClient.sendRequestSync("stackTrace", stArgs);

        List<FrameInfo> frames = parseFrames(stResponse);

        ApplicationManager.getApplication().invokeLater(() ->
                getSession().positionReached(new RobotSuspendContext(threadId, frames)));
    }

    // ── breakpoints ──────────────────────────────────────────────────────────

    public void registerBreakpoint(XLineBreakpoint<RobotLineBreakpointProperties> bp) {
        String path = getPath(bp);
        if (path == null) return;
        pendingBreakpoints.computeIfAbsent(path, k -> new ArrayList<>()).add(bp);
        if (sessionInitialized) sendBreakpointsForFile(path);
    }

    public void unregisterBreakpoint(XLineBreakpoint<RobotLineBreakpointProperties> bp) {
        String path = getPath(bp);
        if (path == null) return;
        List<XLineBreakpoint<RobotLineBreakpointProperties>> list = pendingBreakpoints.get(path);
        if (list != null) {
            list.remove(bp);
            if (sessionInitialized) sendBreakpointsForFile(path);
        }
    }

    private void sendAllBreakpoints() {
        for (String path : pendingBreakpoints.keySet()) {
            sendBreakpointsForFile(path);
        }
    }

    private void sendBreakpointsForFile(String path) {
        List<XLineBreakpoint<RobotLineBreakpointProperties>> bps =
                pendingBreakpoints.getOrDefault(path, List.of());

        JsonObject source = new JsonObject();
        source.addProperty("path", path);

        JsonArray breakpointsArr = new JsonArray();
        for (XLineBreakpoint<RobotLineBreakpointProperties> bp : bps) {
            JsonObject b = new JsonObject();
            b.addProperty("line", bp.getLine() + 1); // DAP is 1-based
            breakpointsArr.add(b);
        }

        JsonObject args = new JsonObject();
        args.add("source", source);
        args.add("breakpoints", breakpointsArr);
        dapClient.sendRequestNoWait("setBreakpoints", args);
    }

    @Nullable
    private static String getPath(XLineBreakpoint<?> bp) {
        XSourcePosition pos = bp.getSourcePosition();
        if (pos == null) return null;
        VirtualFile vf = pos.getFile();
        return vf != null ? vf.getPath() : null;
    }

    // ── XDebugProcess overrides ───────────────────────────────────────────────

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
        JsonObject args = new JsonObject();
        args.addProperty("threadId", activeThreadId.get());
        dapClient.sendRequestNoWait("continue", args);
    }

    @Override
    public void startStepOver(@Nullable XSuspendContext context) {
        JsonObject args = new JsonObject();
        args.addProperty("threadId", activeThreadId.get());
        dapClient.sendRequestNoWait("next", args);
    }

    @Override
    public void startStepInto(@Nullable XSuspendContext context) {
        JsonObject args = new JsonObject();
        args.addProperty("threadId", activeThreadId.get());
        dapClient.sendRequestNoWait("stepIn", args);
    }

    @Override
    public void startStepOut(@Nullable XSuspendContext context) {
        JsonObject args = new JsonObject();
        args.addProperty("threadId", activeThreadId.get());
        dapClient.sendRequestNoWait("stepOut", args);
    }

    @Override
    public void stop() {
        JsonObject args = new JsonObject();
        args.addProperty("restart", false);
        dapClient.sendRequestNoWait("disconnect", args);
        dapClient.disconnect();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static List<FrameInfo> parseFrames(@Nullable JsonObject response) {
        List<FrameInfo> result = new ArrayList<>();
        if (response == null) return result;
        JsonObject body = response.has("body") ? response.getAsJsonObject("body") : null;
        if (body == null || !body.has("stackFrames")) return result;
        JsonArray frames = body.getAsJsonArray("stackFrames");
        for (int i = 0; i < frames.size(); i++) {
            JsonObject frame = frames.get(i).getAsJsonObject();
            int id = frame.has("id") ? frame.get("id").getAsInt() : -1;
            String name = frame.has("name") ? frame.get("name").getAsString() : "frame";
            int line = frame.has("line") ? frame.get("line").getAsInt() : 0;
            String path = null;
            if (frame.has("source")) {
                JsonObject src = frame.getAsJsonObject("source");
                if (src.has("path")) path = src.get("path").getAsString();
            }
            result.add(new FrameInfo(id, name, path, line));
        }
        return result;
    }

    // ── inner data classes ────────────────────────────────────────────────────

    private static class FrameInfo {
        final int id;
        final String name;
        @Nullable final String path;
        final int line; // 1-based (DAP)

        FrameInfo(int id, String name, @Nullable String path, int line) {
            this.id = id;
            this.name = name;
            this.path = path;
            this.line = line;
        }
    }

    private class RobotSuspendContext extends XSuspendContext {
        private final RobotExecutionStack stack;

        RobotSuspendContext(int threadId, List<FrameInfo> frames) {
            this.stack = new RobotExecutionStack(threadId, frames);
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
        private final List<FrameInfo> frames;

        RobotExecutionStack(int threadId, List<FrameInfo> frames) {
            super("Thread " + threadId);
            this.frames = frames;
        }

        @Override
        public @Nullable XStackFrame getTopFrame() {
            return frames.isEmpty() ? null : new RobotStackFrame(frames.get(0));
        }

        @Override
        public void computeStackFrames(int firstFrameIndex, @NotNull XStackFrameContainer container) {
            List<XStackFrame> result = new ArrayList<>();
            for (int i = firstFrameIndex; i < frames.size(); i++) {
                result.add(new RobotStackFrame(frames.get(i)));
            }
            container.addStackFrames(result, true);
        }
    }

    private static class RobotStackFrame extends XStackFrame {
        private final FrameInfo info;

        RobotStackFrame(FrameInfo info) {
            this.info = info;
        }

        @Override
        public @Nullable XSourcePosition getSourcePosition() {
            if (info.path == null) return null;
            VirtualFile vf = LocalFileSystem.getInstance().findFileByPath(info.path);
            if (vf == null) return null;
            return XDebuggerUtil.getInstance().createPosition(vf, info.line - 1); // convert to 0-based
        }

        @Override
        public void customizePresentation(@NotNull com.intellij.ui.ColoredTextContainer component) {
            component.append(info.name, SimpleTextAttributes.REGULAR_ATTRIBUTES);
            if (info.path != null) {
                String shortPath = info.path.contains("/")
                        ? info.path.substring(info.path.lastIndexOf('/') + 1)
                        : info.path;
                component.append("  " + shortPath + ":" + info.line,
                        SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
        }
    }
}
