package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Type;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/**
 * Simple TCP debug server that the bundled rf_debugger_listener.py connects to.
 *
 * Protocol (line-delimited UTF-8):
 *   IDE → Listener: BREAKPOINT:<file>:<line>, CLEAR:<file>:<line>, READY,
 *                   CONTINUE, STEP_OVER, STEP_INTO, STOP
 *   Listener → IDE: STOPPED:<file>:<line>, ENDED
 */
public class RobotDebugServer {

    private static final Logger LOG = Logger.getInstance(RobotDebugServer.class);
    private static final Gson GSON = new Gson();
    private static final Type VAR_LIST_TYPE = new TypeToken<List<RobotVariable>>(){}.getType();

    private final ServerSocket serverSocket;
    private Socket clientSocket;
    private PrintWriter out;
    private BufferedReader in;
    /**
     * The pydevd channel's port — picked up by the RF subprocess and used
     * to connect back to {@link com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient}.
     * We don't bind it here; the PydevdClient owns the ServerSocket on
     * that port to avoid a brief window where nothing is listening.
     */
    private int pydevdPort = -1;

    /** Called when the listener sends STOPPED:<file>:<line>. */
    private BiConsumer<String, Integer> onStopped;
    /** Called when the listener sends ENDED. */
    private Runnable onEnded;

    private final Set<String> pendingBreakpoints = new CopyOnWriteArraySet<>();
    /** Pending GET_VARS request; completed when VARS: arrives. */
    private final AtomicReference<CompletableFuture<List<RobotVariable>>> pendingVarsRequest =
            new AtomicReference<>();
    /** Guards against firing onEnded twice (once for ENDED line, once when socket closes). */
    private final AtomicBoolean endedFired = new AtomicBoolean(false);

    public RobotDebugServer() throws IOException {
        // Explicitly bind to IPv4 loopback so the Python listener's connect()
        // to '127.0.0.1' always matches (avoids IPv4/IPv6 dual-stack confusion).
        this.serverSocket = new ServerSocket();
        this.serverSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        // 30s timeout so accept() doesn't block forever if robot never connects.
        this.serverSocket.setSoTimeout(30_000);
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    /**
     * Records the port that {@link com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdClient}
     * has chosen to listen on. The port is allocated by the caller
     * (typically the runner) which then hands the actual {@code ServerSocket}
     * to the PydevdClient. We just track the number so the rest of the
     * flow (e.g. for diagnostics) can read it.
     */
    public synchronized void setPydevdPort(int port) {
        this.pydevdPort = port;
    }

    /** Returns the pydevd port previously set by {@link #setPydevdPort(int)},
     *  or -1 if the channel is not in use. */
    public synchronized int getPydevdPort() {
        return pydevdPort;
    }

    public void setOnStopped(BiConsumer<String, Integer> handler) {
        this.onStopped = handler;
    }

    public void setOnEnded(Runnable handler) {
        this.onEnded = handler;
    }

    /**
     * Accepts the incoming connection (blocking), then waits {@code breakpointDelayMs}
     * milliseconds for IntelliJ to finish registering existing breakpoints, then sends
     * all breakpoints and READY to unblock the listener.
     *
     * <p>Call this in a background thread immediately — do NOT add an artificial delay
     * before calling, because the robot process blocks waiting for READY and could be
     * killed by the session if it appears to have exited.
     */
    public void acceptAndHandshake(Map<String, Set<Integer>> breakpointsByFile,
                                   int breakpointDelayMs) throws IOException, InterruptedException {
        clientSocket = serverSocket.accept();  // block until listener connects
        out = new PrintWriter(clientSocket.getOutputStream(), true);
        in  = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));

        // Give IntelliJ time to call registerBreakpoint() for any existing breakpoints.
        if (breakpointDelayMs > 0) Thread.sleep(breakpointDelayMs);

        // Send all current breakpoints before READY
        if (breakpointsByFile != null) {
            for (Map.Entry<String, Set<Integer>> entry : breakpointsByFile.entrySet()) {
                String file = entry.getKey();
                for (int line : entry.getValue()) {
                    send("BREAKPOINT:" + file + ":" + line);
                }
            }
        }
        // Also send any breakpoints queued via addBreakpoint() before we connected
        for (String bp : pendingBreakpoints) {
            send("BREAKPOINT:" + bp);
        }
        send("READY");
    }

    /** Starts the background read-loop. Call after acceptAndHandshake(). */
    public void startReadLoop() {
        Thread t = new Thread(() -> {
            try {
                String line;
                while ((line = in.readLine()) != null) {
                    handleIncoming(line.trim());
                }
            } catch (IOException e) {
                LOG.debug("Debug server read loop ended", e);
            }
            // Socket closed (either gracefully or by IOException). If ENDED was not
            // already delivered as an explicit message, fire the handler now.
            fireEnded();
        }, "rf-debug-server-reader");
        t.setDaemon(true);
        t.start();
    }

    private void fireEnded() {
        if (endedFired.compareAndSet(false, true)) {
            LOG.warn("Debug session ENDED received (or socket closed)");
            if (onEnded != null) onEnded.run();
        }
    }

    private void handleIncoming(@NotNull String line) {
        if (line.startsWith("STOPPED:")) {
            String rest = line.substring("STOPPED:".length());
            // rest = "<file>:<line>"  — split on last ':'
            int lastColon = rest.lastIndexOf(':');
            if (lastColon > 0) {
                String file = rest.substring(0, lastColon);
                try {
                    int lineNo = Integer.parseInt(rest.substring(lastColon + 1));
                    if (onStopped != null) onStopped.accept(file, lineNo);
                } catch (NumberFormatException ignored) {}
            }
        } else if (line.equals("ENDED")) {
            fireEnded();
        } else if (line.startsWith("VARS:")) {
            String json = line.substring("VARS:".length());
            CompletableFuture<List<RobotVariable>> future = pendingVarsRequest.getAndSet(null);
            if (future != null) {
                try {
                    List<RobotVariable> vars = GSON.fromJson(json, VAR_LIST_TYPE);
                    future.complete(vars != null ? vars : new ArrayList<>());
                } catch (Exception e) {
                    future.complete(new ArrayList<>());
                }
            }
        }
    }

    // ── commands → listener ──────────────────────────────────────────────────

    public void sendContinue()  { send("CONTINUE"); }
    public void sendStepOver()  { send("STEP_OVER"); }
    public void sendStepInto()  { send("STEP_INTO"); }
    public void sendStop()      { send("STOP"); }

    /**
     * Requests the current RF variables from the listener.
     * Returns a future that is completed when VARS: response arrives.
     */
    public CompletableFuture<List<RobotVariable>> requestVars() {
        CompletableFuture<List<RobotVariable>> future = new CompletableFuture<>();
        pendingVarsRequest.set(future);
        send("GET_VARS");
        return future;
    }

    /** Sends a SET_VAR command with a pre-serialised JSON payload. */
    public void sendSetVar(@NotNull String jsonPayload) {
        send("SET_VAR:" + jsonPayload);
    }

    public void addBreakpoint(@NotNull String file, int line) {
        String key = file + ":" + line;
        pendingBreakpoints.add(key);
        send("BREAKPOINT:" + key);
    }

    public void removeBreakpoint(@NotNull String file, int line) {
        String key = file + ":" + line;
        pendingBreakpoints.remove(key);
        send("CLEAR:" + key);
    }

    private void send(@Nullable String msg) {
        if (out != null && msg != null) {
            out.println(msg);
        }
    }

    public void close() {
        // Unblock any pending variable request
        CompletableFuture<List<RobotVariable>> pending = pendingVarsRequest.getAndSet(null);
        if (pending != null) pending.complete(new ArrayList<>());
        try { if (out != null) out.close(); } catch (Exception ignored) {}
        try { if (in  != null) in.close();  } catch (Exception ignored) {}
        try { if (clientSocket  != null) clientSocket.close();  } catch (Exception ignored) {}
        try { if (serverSocket  != null) serverSocket.close();  } catch (Exception ignored) {}
        // The pydevd listener socket is owned by PydevdClient — its close()
        // will release it. Nothing to do here.
    }
}
