package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Simple Debug Adapter Protocol (DAP) client over TCP.
 * Messages are framed with "Content-Length: N\r\n\r\n{json}".
 */
public class DapClient {

    private static final Gson GSON = new Gson();
    private static final long REQUEST_TIMEOUT_SEC = 10;

    private Socket socket;
    private OutputStream out;
    private BufferedReader reader;
    private final AtomicInteger seq = new AtomicInteger(1);
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private Consumer<JsonObject> eventHandler;
    private volatile boolean running = false;

    public void connect(@NotNull String host, int port) throws IOException {
        socket = new Socket(host, port);
        out = socket.getOutputStream();
        reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        running = true;
        Thread t = new Thread(this::readLoop, "DAP-Reader");
        t.setDaemon(true);
        t.start();
    }

    public void setEventHandler(@NotNull Consumer<JsonObject> handler) {
        this.eventHandler = handler;
    }

    /**
     * Send a DAP request and return a future for the response.
     * Returns null immediately if not connected.
     */
    @NotNull
    public CompletableFuture<JsonObject> sendRequest(@NotNull String command, @Nullable JsonObject args) {
        int seqNum = seq.getAndIncrement();
        JsonObject msg = new JsonObject();
        msg.addProperty("seq", seqNum);
        msg.addProperty("type", "request");
        msg.addProperty("command", command);
        if (args != null) {
            msg.add("arguments", args);
        }
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        pending.put(seqNum, future);
        sendRaw(msg);
        return future;
    }

    /** Fire-and-forget — no response tracking. */
    public void sendRequestNoWait(@NotNull String command, @Nullable JsonObject args) {
        sendRequest(command, args);
    }

    private void sendRaw(JsonObject msg) {
        if (!running) return;
        try {
            byte[] body = GSON.toJson(msg).getBytes(StandardCharsets.UTF_8);
            String header = "Content-Length: " + body.length + "\r\n\r\n";
            synchronized (this) {
                out.write(header.getBytes(StandardCharsets.UTF_8));
                out.write(body);
                out.flush();
            }
        } catch (IOException e) {
            running = false;
        }
    }

    private void readLoop() {
        try {
            while (running) {
                String line = reader.readLine();
                if (line == null) break;
                int contentLength = 0;
                if (line.startsWith("Content-Length:")) {
                    contentLength = Integer.parseInt(line.substring("Content-Length:".length()).trim());
                }
                // consume blank separator line
                reader.readLine();
                if (contentLength <= 0) continue;

                char[] buf = new char[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = reader.read(buf, read, contentLength - read);
                    if (n < 0) { running = false; return; }
                    read += n;
                }
                JsonObject msg = GSON.fromJson(new String(buf), JsonObject.class);
                dispatch(msg);
            }
        } catch (Exception ignored) {
        } finally {
            running = false;
            // fail all pending futures
            pending.values().forEach(f -> f.completeExceptionally(new IOException("DAP connection closed")));
            pending.clear();
        }
    }

    private void dispatch(JsonObject msg) {
        String type = msg.has("type") ? msg.get("type").getAsString() : "";
        if ("response".equals(type)) {
            int reqSeq = msg.has("request_seq") ? msg.get("request_seq").getAsInt() : -1;
            CompletableFuture<JsonObject> future = pending.remove(reqSeq);
            if (future != null) future.complete(msg);
        } else if ("event".equals(type)) {
            if (eventHandler != null) eventHandler.accept(msg);
        }
    }

    /** Block until a response arrives, or return null on timeout/error. */
    @Nullable
    public JsonObject sendRequestSync(@NotNull String command, @Nullable JsonObject args) {
        try {
            return sendRequest(command, args).get(REQUEST_TIMEOUT_SEC, TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    public void disconnect() {
        running = false;
        try {
            if (socket != null && !socket.isClosed()) socket.close();
        } catch (IOException ignored) {}
    }

    public boolean isConnected() {
        return running && socket != null && !socket.isClosed();
    }
}
