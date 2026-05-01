package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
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

    private final ServerSocket serverSocket;
    private Socket clientSocket;
    private PrintWriter out;
    private BufferedReader in;

    /** Called when the listener sends STOPPED:<file>:<line>. */
    private BiConsumer<String, Integer> onStopped;
    /** Called when the listener sends ENDED. */
    private Runnable onEnded;

    private final Set<String> pendingBreakpoints = new CopyOnWriteArraySet<>();

    public RobotDebugServer() throws IOException {
        this.serverSocket = new ServerSocket(0); // OS picks a free port
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    public void setOnStopped(BiConsumer<String, Integer> handler) {
        this.onStopped = handler;
    }

    public void setOnEnded(Runnable handler) {
        this.onEnded = handler;
    }

    /**
     * Blocks until the listener connects, sends all queued breakpoints, then sends READY.
     * Call this in a background thread.
     */
    public void acceptAndHandshake(Map<String, Set<Integer>> breakpointsByFile) throws IOException {
        clientSocket = serverSocket.accept();
        out = new PrintWriter(clientSocket.getOutputStream(), true);
        in  = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));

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
            if (onEnded != null) onEnded.run();
        }, "rf-debug-server-reader");
        t.setDaemon(true);
        t.start();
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
            if (onEnded != null) onEnded.run();
        }
    }

    // ── commands → listener ──────────────────────────────────────────────────

    public void sendContinue()  { send("CONTINUE"); }
    public void sendStepOver()  { send("STEP_OVER"); }
    public void sendStepInto()  { send("STEP_INTO"); }
    public void sendStop()      { send("STOP"); }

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
        try { if (out != null) out.close(); } catch (Exception ignored) {}
        try { if (in  != null) in.close();  } catch (Exception ignored) {}
        try { if (clientSocket  != null) clientSocket.close();  } catch (Exception ignored) {}
        try { if (serverSocket  != null) serverSocket.close();  } catch (Exception ignored) {}
    }
}
