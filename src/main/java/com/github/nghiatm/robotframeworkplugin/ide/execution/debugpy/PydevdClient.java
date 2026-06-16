package com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hand-rolled client for the JetBrains pydevd wire protocol. See
 * {@code helpers/pydev/_pydevd_bundle/pydevd_comm.py} and
 * {@code helpers/pydev/_pydevd_bundle/pydevd_comm_constants.py}
 * in the bundled JetBrains Python plugin for the canonical spec.
 *
 * <p>Wire format: <code>id\tseq\ttext\n</code> (line-delimited, URL-quoted
 * text portion). We do NOT switch to {@code http} (Content-Length) framing —
 * the {@code quoted-line} default is sufficient and simpler.
 *
 * <p>Only the subset needed for the hybrid Robot + Python debugger is
 * implemented: handshake, setBreakpoint, removeBreakpoint, getStack,
 * step into / step over / continue, exit. Variables and expression
 * evaluation are out of scope.
 */
public class PydevdClient {

    private static final Logger LOG = Logger.getInstance(PydevdClient.class);

    // Pattern to extract <thread id="..."> from a CMD_THREAD_SUSPEND XML payload.
    // Used to remember the stopped thread id so resume/step know which thread
    // to send the run / step command to.
    private static final Pattern THREAD_ID_PATTERN = Pattern.compile(
            "<thread\\s+[^>]*?id=\"([^\"]+)\"", Pattern.DOTALL);

    // Pattern to extract the top <frame id="..." name="..." file="..." line="...">
    // from a CMD_THREAD_SUSPEND XML payload.  We capture id, file, line.
    // pydevd's XML always emits attributes in this order so we anchor on `id`
    // up through `line`.
    private static final Pattern TOP_FRAME_PATTERN = Pattern.compile(
            "<frame\\s+id=\"([^\"]+)\"[^>]*?file=\"([^\"]+)\"\\s+line=\"(\\d+)\"",
            Pattern.DOTALL);

    // ── CMD_* constants (from pydevd_comm_constants.py, JetBrains Python plugin 2024.2) ──
    private static final int CMD_RUN                                 = 101;
    private static final int CMD_LIST_THREADS                       = 102;
    private static final int CMD_THREAD_RUN                         = 106;
    private static final int CMD_STEP_INTO                          = 107;
    private static final int CMD_STEP_OVER                          = 108;
    private static final int CMD_STEP_RETURN                        = 109;
    private static final int CMD_GET_VARIABLE                       = 110;
    private static final int CMD_SET_BREAK                          = 111;
    private static final int CMD_REMOVE_BREAK                       = 112;
    private static final int CMD_GET_FRAME                          = 114;
    private static final int CMD_RUN_TO_LINE                        = 118;
    private static final int CMD_GET_COMPLETIONS                    = 120;
    private static final int CMD_SET_PROJECT_ROOTS                  = 202;
    private static final int CMD_GET_THREAD_STACK                   = 152;
    private static final int CMD_THREAD_SUSPEND_SINGLE_NOTIFICATION = 157;
    private static final int CMD_THREAD_RESUME_SINGLE_NOTIFICATION  = 158;
    private static final int CMD_PROCESS_CREATED_MSG_RECEIVED       = 159;
    private static final int CMD_EXIT                                = 129;
    private static final int CMD_VERSION                            = 501;
    private static final int CMD_RETURN                             = 502;
    private static final int CMD_SET_PROTOCOL                       = 503;
    private static final int CMD_ERROR                               = 901;

    private final String host;
    private final int port;
    private final AtomicInteger seqCounter = new AtomicInteger(1);

    @Nullable private ServerSocket listenerSocket;
    @Nullable private Socket socket;
    @Nullable private OutputStream out;
    @Nullable private BufferedReader in;
    @Nullable private ExecutorService reader;
    /** Stop event with no location — used for resumes that don't need a frame. */
    @Nullable private Runnable onStopped;
    /** Stop event with file/line (best-effort, from last registered BP). */
    @Nullable private BiConsumer<String, Integer> onStoppedAt;
    @Nullable private Runnable onContinued;
    @Nullable private Runnable onTerminated;
    private volatile boolean connected = false;
    /** The thread id of the most recent suspend event (used for step/continue). */
    private volatile String lastStoppedThreadId;
    /** The frame id of the most recent suspend event (used to query variables). */
    private volatile String lastStoppedFrameId;
    /** Pending CMD_GET_VARIABLE requests, keyed by their seq number. */
    private final java.util.Map<Integer, Consumer<String>> pendingVarRequests = new java.util.concurrent.ConcurrentHashMap<>();
    /** Project root(s) — used to map breakpoint paths from the IDE to files
     *  actually loaded by Python (pydevd normalises paths relative to a
     *  project root).  Set via {@link #setProjectRoots(java.util.List)}. */
    private @org.jetbrains.annotations.Nullable java.util.List<String> projectRoots;

    public PydevdClient(@NotNull String host, int port) {
        this.host = host;
        this.port = port;
    }

    /** Set the project roots that pydevd will use as the base for resolving
     *  breakpoint paths.  Typically the project base dir; pass empty/null
     *  to keep IDE defaults (which usually means pydevd uses absolute paths). */
    public void setProjectRoots(@org.jetbrains.annotations.Nullable java.util.List<String> roots) {
        this.projectRoots = roots;
    }

    /**
     * Inject a pre-bound ServerSocket. Required before {@link #connect()}.
     * The runner typically allocates a free port with {@code new ServerSocket(0)},
     * binds to 127.0.0.1, and hands it here so the subprocess command line
     * can include the port number from the start.
     */
    public void setListenerSocket(@NotNull ServerSocket listenerSocket) {
        this.listenerSocket = listenerSocket;
    }

    /**
     * Accept the wrapper's connection on the given pre-bound ServerSocket.
     * The caller (typically the runner) creates and binds the ServerSocket
     * BEFORE the subprocess starts, so the port is reserved and known to
     * the command line — eliminating any "port not listening" window.
     */
    public boolean connect() {
        if (listenerSocket == null) {
            LOG.warn("PydevdClient: listenerSocket was not set before connect()");
            return false;
        }
        try {
            LOG.info("PydevdClient: waiting for connection from wrapper on port " + listenerSocket.getLocalPort());
            // Block until the wrapper (subprocess) connects via pydevd.settrace().
            socket = listenerSocket.accept();
            LOG.info("PydevdClient: wrapper connected! Remote: " + socket.getRemoteSocketAddress());
            socket.setSoTimeout(0);
            out = socket.getOutputStream();
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            connected = true;
        } catch (IOException e) {
            LOG.warn("PydevdClient: accept failed — " + e.getMessage());
            return false;
        }

        // 1) Handshake: CMD_VERSION with breakpoints_by=ID (modern)
        LOG.info("PydevdClient: sending CMD_VERSION...");
        sendRaw(CMD_VERSION, "RobotFramework Helper\tUNIX\tID");
        // 2) Unblock the settrace() busy-wait in pydevd
        LOG.info("PydevdClient: sending CMD_RUN...");
        sendRaw(CMD_RUN, "");
        // 3) Tell pydevd which roots to use for path resolution.  Without this
        //    pydevd treats the project as "no roots" and may fail to match
        //    breakpoints whose paths come from the IDE.
        if (projectRoots != null && !projectRoots.isEmpty()) {
            String joined = String.join("\t", projectRoots);
            LOG.info("PydevdClient: sending CMD_SET_PROJECT_ROOTS with " + projectRoots.size() + " root(s)");
            sendRaw(CMD_SET_PROJECT_ROOTS, joined);
        } else {
            LOG.info("PydevdClient: no project roots configured, pydevd will use defaults");
        }

        // Start the read loop
        reader = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "pydevd-client-reader");
            t.setDaemon(true);
            return t;
        });
        reader.submit(this::readLoop);
        return true;
    }

    /** Install a line breakpoint. file must be an absolute path; line is 1-based. */
    public void setBreakpoint(int breakpointId, @NotNull String file, int line) {
        // 10-field format (breakpoints_by=ID, with suspend_policy):
        //   id\ttype\tfile\tline\tfunc\tcond\texpr\thit\tisLogpoint\tsuspendPolicy
        // Notes on field choices (matched against pydevd_process_net_command.py):
        //   - func_name = "None" → match anything. Empty string means match global.
        //   - condition / expression / hit_condition = "None" (string) → pydevd
        //     treats them as no condition (it normalises "None" to Python None).
        //   - is_logpoint = "False" → becomes Python False.
        //   - suspend_policy = "NONE" (default) — breakpoint pauses all threads.
        String body = breakpointId + "\tpython-line\t" + file + "\t" + line
                + "\tNone\tNone\tNone\tNone\tFalse\tNONE";
        sendRaw(CMD_SET_BREAK, body);
    }

    public void removeBreakpoint(int breakpointId, @NotNull String file) {
        // pydevd expects: breakpoint_type\tfile\tid  (3 fields, splits on \t)
        // The breakpoint_type must match what we passed to CMD_SET_BREAK.
        String body = "python-line\t" + file + "\t" + breakpointId;
        sendRaw(CMD_REMOVE_BREAK, body);
    }

    /** Continue execution of the most recently suspended thread (or all). */
    public void resume() {
        String tid = lastStoppedThreadId;
        if (tid != null) {
            sendRaw(CMD_THREAD_RUN, tid);
        } else {
            sendRaw(CMD_RUN, "");
        }
    }

    public void stepInto() {
        String tid = lastStoppedThreadId;
        if (tid == null) return;
        sendRaw(CMD_STEP_INTO, tid);
    }

    public void stepOver() {
        String tid = lastStoppedThreadId;
        if (tid == null) return;
        sendRaw(CMD_STEP_OVER, tid);
    }

    public void disconnect() {
        if (!connected) return;
        try {
            sendRaw(CMD_EXIT, "");
        } catch (Exception ignored) {}
        close();
    }

    public void setOnStopped(@NotNull Runnable r)    { this.onStopped = r; }
    public void setOnStoppedAt(@NotNull BiConsumer<String, Integer> r) { this.onStoppedAt = r; }
    public void setOnContinued(@NotNull Runnable r)  { this.onContinued = r; }
    public void setOnTerminated(@NotNull Runnable r) { this.onTerminated = r; }

    // ── wire I/O ──────────────────────────────────────────────────────────

    /**
     * Send a command to pydevd.
     *
     * <p>The pydevd wire format is:
     * <pre>{@code <cmd_id>\t<seq>\t<text>\n}</pre>
     * where {@code text} is a tab-separated payload that pydevd splits with
     * {@code text.split(u'\t')} and does <b>NOT</b> URL-decode.
     *
     * <p>This is critical: if the caller URL-encodes the whole payload,
     * pydevd sees a single string with no tab separators and falls back to
     * default / legacy parsing.  For example, with {@code CMD_VERSION} the
     * payload {@code "name\tUNIX\tID"} would become {@code "name%09UNIX%09ID"}
     * and {@code breakpoints_by} would be parsed as {@code "line"} (the
     * default), causing every subsequent {@code CMD_SET_BREAK} to take the
     * legacy "no-id" branch and fail to parse.
     *
     * <p>For commands that embed user values (variable names / expressions)
     * pydevd handles {@code "@_@NEW_LINE_CHAR@_@"} / {@code "@_@TAB_CHAR@_@"}
     * placeholders inside the payload itself — it does <b>not</b> URL-encode
     * the surrounding command.
     */
    private void sendRaw(int cmdId, @NotNull String text) {
        if (!connected || out == null) return;
        int seq = seqCounter.getAndIncrement();
        sendRaw(cmdId, seq, text);
    }

    /**
     * Same as {@link #sendRaw(int, String)} but uses a caller-supplied seq number.
     * Required for request/response pairs (e.g. CMD_GET_VARIABLE / CMD_RETURN) so
     * the client can match a response to the request that produced it.
     */
    private void sendRaw(int cmdId, int seq, @NotNull String text) {
        if (!connected || out == null) return;
        try {
            String line = cmdId + "\t" + seq + "\t" + text + "\n";
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.flush();
            LOG.info("PydevdClient: SENT CMD_" + cmdName(cmdId) + " (" + cmdId + ") seq=" + seq + " text=" + (text.length() > 200 ? text.substring(0, 200) + "..." : text));
        } catch (IOException e) {
            LOG.warn("PydevdClient: send CMD " + cmdId + " failed — " + e.getMessage());
        }
    }

    private static String cmdName(int id) {
        switch (id) {
            case 101: return "RUN";
            case 102: return "LIST_THREADS";
            case 106: return "THREAD_RUN";
            case 107: return "STEP_INTO";
            case 108: return "STEP_OVER";
            case 109: return "STEP_RETURN";
            case 110: return "GET_VARIABLE";
            case 111: return "SET_BREAK";
            case 112: return "REMOVE_BREAK";
            case 114: return "GET_FRAME";
            case 118: return "RUN_TO_LINE";
            case 120: return "GET_COMPLETIONS";
            case 202: return "SET_PROJECT_ROOTS";
            case 152: return "GET_THREAD_STACK";
            case 157: return "THREAD_SUSPEND";
            case 158: return "THREAD_RESUME";
            case 501: return "VERSION";
            default:   return "?" + id;
        }
    }

    private void readLoop() {
        try {
            String line;
            while (connected && (line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                LOG.info("PydevdClient: RECV raw: " + (line.length() > 200 ? line.substring(0, 200) + "..." : line));
                handleLine(line);
            }
        } catch (IOException e) {
            LOG.debug("PydevdClient: read loop ended — " + e.getMessage());
        } finally {
            connected = false;
            if (onTerminated != null) onTerminated.run();
        }
    }

    private void handleLine(@NotNull String line) {
        // Format: <id>\t<seq>\t<text>
        String[] parts = line.split("\t", 3);
        if (parts.length < 2) return;
        int id;
        try { id = Integer.parseInt(parts[0]); } catch (NumberFormatException e) { return; }
        String text = parts.length > 2 ? parts[1 + 1 - 1] : "";  // always parts[2] when length==3
        if (parts.length > 2) {
            // The third part may be url-quoted. Decode for our purposes.
            try {
                text = URLDecoder.decode(parts[2], "UTF-8");
            } catch (Exception ignored) {
                text = parts[2];
            }
        }

        switch (id) {
            case 149:  // CMD_PROCESS_CREATED — pydevd announces a new debug process.
                // Payload: <process/> — IDE must ACK with CMD_PROCESS_CREATED_MSG_RECEIVED
                sendRaw(CMD_PROCESS_CREATED_MSG_RECEIVED, "");
                break;
            case 105:  // CMD_THREAD_SUSPEND — full XML form (frame_eval mode).
                // pydevd 2024.2 uses this as the canonical stop notification;
                // it contains the entire thread stack with file/line for every
                // frame.  Top frame = the actual paused location.
                // Payload shape:
                //   <xml><thread id="..." stop_reason="..." suspend_type="...">
                //     <frame id="..." name="..." file="..." line="N"></frame>
                //     ...
                //   </thread></xml>
                handleThreadSuspendXml(text);
                break;
            case CMD_THREAD_SUSPEND_SINGLE_NOTIFICATION: {
                // Older "single notification" path (rare in modern pydevd):
                // JSON payload: {"thread_id": "x", "stop_reason": 111, ...}
                // The XML 105 path usually fires first and gives us the file/line
                // directly, so by the time we land here the suspend UI is
                // already up.  Still fire onStopped to keep the callback chain
                // consistent.
                String tid = extractJsonString(text, "thread_id");
                if (tid != null) lastStoppedThreadId = tid;
                if (onStopped != null) onStopped.run();
                break;
            }
            case CMD_THREAD_RESUME_SINGLE_NOTIFICATION:
                if (onContinued != null) onContinued.run();
                break;
            case 110:  // CMD_GET_VARIABLE
            case 113:  // CMD_EVALUATE_EXPRESSION
            case 114:  // CMD_GET_FRAME
            case 115:  // CMD_EXEC_EXPRESSION
            case 117:  // CMD_CHANGE_VARIABLE
            case CMD_RETURN: {
                // Response to a request (CMD_GET_VARIABLE, CMD_EVALUATE_EXPRESSION, etc.).
                // Wire format: <cmd_id>\t<seq>\t<text>
                // The seq is in parts[1] (after the cmd id) — see handleLine().
                // pydevd usually echoes the same cmd_id for successful responses, or
                // returns a specific response cmd (like 502/CMD_RETURN).
                int respSeq = -1;
                try { respSeq = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                if (respSeq > 0) {
                    Consumer<String> cb = pendingVarRequests.remove(respSeq);
                    if (cb != null) {
                        cb.accept(text);
                    }
                }
                break;
            }
            case CMD_ERROR: {
                LOG.warn("PydevdClient: CMD_ERROR — " + text);
                int respSeq = -1;
                try { respSeq = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                if (respSeq > 0) {
                    Consumer<String> cb = pendingVarRequests.remove(respSeq);
                    if (cb != null) {
                        cb.accept(null); // error response -> complete smoothly with null
                    }
                }
                break;
            }
            default:
                // Many other events are silently ignored (CMD_THREAD_CREATE/KILL,
                // CMD_WRITE_TO_CONSOLE, etc.)
                break;
        }
    }

    private static @Nullable String extractJsonString(@NotNull String json, @NotNull String key) {
        // Tolerant regex extractor — we don't want to pull in a JSON lib.
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"");
        Matcher m = p.matcher(json);
        return m.find() ? m.group(1) : null;
    }

    /**
     * Parses the XML payload of a CMD_THREAD_SUSPEND (105) and extracts
     * the top frame's file + line.  Fires {@code onStoppedAt(file, line)}
     * and {@code onStopped} so the IDE can show the suspend UI exactly
     * where pydevd paused.
     */
    private void handleThreadSuspendXml(@NotNull String xml) {
        // Remember the stopped thread id so resume/step know which thread to
        // send CMD_THREAD_RUN / CMD_STEP_* to.  Without this, IDE resume would
        // fall back to the global CMD_RUN and pydevd would ignore it.
        Matcher tidMatcher = THREAD_ID_PATTERN.matcher(xml);
        if (tidMatcher.find()) {
            lastStoppedThreadId = tidMatcher.group(1);
        }

        // The first <frame ...> is the top frame (where the BP/exception hit).
        // We extract: id (so we can query variables), file, line.
        Matcher frameMatcher = TOP_FRAME_PATTERN.matcher(xml);
        if (!frameMatcher.find()) {
            LOG.warn("PydevdClient: CMD_THREAD_SUSPEND with no <frame file line> — " +
                    (xml.length() > 200 ? xml.substring(0, 200) + "..." : xml));
            if (onStopped != null) onStopped.run();
            return;
        }
        lastStoppedFrameId = frameMatcher.group(1);
        String file = frameMatcher.group(2);
        int line;
        try {
            line = Integer.parseInt(frameMatcher.group(3));
        } catch (NumberFormatException e) {
            LOG.warn("PydevdClient: CMD_THREAD_SUSPEND bad line number — " + frameMatcher.group(3));
            if (onStopped != null) onStopped.run();
            return;
        }
        LOG.info("PydevdClient: thread suspended at " + file + ":" + line);
        if (onStoppedAt != null) onStoppedAt.accept(file, line);
        if (onStopped != null) onStopped.run();
    }

    /**
     * Sends CMD_GET_FRAME (114) to pydevd for the currently stopped frame to get locals/globals,
     * and delivers the raw XML response (or {@code null} on timeout) to {@code onResult}.
     *
     * <p>We use CMD_GET_FRAME instead of CMD_GET_VARIABLE because standard
     * pydevd 2024.2 has bug in CMD_GET_VARIABLE's handling of empty attributes
     * (crashing with either KeyError: '' or AttributeError depending on None vs "").
     */
    public void requestVariables(Consumer<String> onResult) {
        String tid = lastStoppedThreadId;
        String fid = lastStoppedFrameId;
        if (tid == null || fid == null) {
            LOG.warn("PydevdClient: requestVariables with no stopped frame");
            onResult.accept(null);
            return;
        }
        int seq = seqCounter.incrementAndGet();
        pendingVarRequests.put(seq, onResult);

        // Scope "FRAME", group_type 0 (NORMAL group: locals + globals)
        // (The frame.f_locals query bypasses the broken CMD_GET_VARIABLE path.)
        String payload = tid + "\t" + fid + "\tFRAME\t" + 0;
        try {
            sendRaw(114 /* CMD_GET_FRAME */, seq, payload);
        } catch (Exception e) {
            LOG.warn("PydevdClient: CMD_GET_FRAME send failed", e);
            pendingVarRequests.remove(seq);
            onResult.accept(null);
        }
    }

    /**
     * Sends CMD_CHANGE_VARIABLE (117) to pydevd to set a local variable's value
     * and delivers the response XML (or {@code null} on error) to {@code onResult}.
     *
     * <p>Wire format: {@code <thread_id>\t<frame_id>\t<scope>\t<attr>\t<value>}
     * where {@code attr} is the variable name (local) and {@code value} is the
     * new value as a Python string representation.
     */
    public void setVariable(@NotNull String name, @NotNull String value, @NotNull Consumer<String> onResult) {
        String tid = lastStoppedThreadId;
        String fid = lastStoppedFrameId;
        if (tid == null || fid == null) {
            LOG.warn("PydevdClient: setVariable with no stopped frame");
            onResult.accept(null);
            return;
        }
        int seq = seqCounter.incrementAndGet();
        pendingVarRequests.put(seq, onResult);
        // IntelliJ's Variables editor URL-encodes the value text (e.g. parens
        // become %28/%29).  Decode first so the expression is what the user
        // actually typed.
        String decoded = urlDecode(value);
        // pydevd's change_attr_expression has a buggy heuristic — it does
        //     value = frame.f_locals.get(expression) or f_globals.get(expression) or eval(expression, ...)
        // If the user types a raw string literal like 'new value', the .get()
        // calls return None and the bare eval() raises NameError.
        // We detect whether the value is a recognizable Python expression
        // (int, float, bool, None, list/dict/tuple literal, identifier, etc.)
        // and if not, wrap in single quotes so eval() yields the right string.
        String expr = quoteIfString(decoded);
        // CMD_CHANGE_VARIABLE wire format:
        //   <thread_id>\t<frame_id>\t<scope>\t<attr>\t<value>
        // The last 2 fields are stored as "attr\tvalue" — pydevd splits on
        // the LAST tab.
        String payload = tid + "\t" + fid + "\tLOCAL\t" + name + "\t" + expr;
        try {
            sendRaw(117 /* CMD_CHANGE_VARIABLE */, seq, payload);
        } catch (Exception e) {
            LOG.warn("PydevdClient: CMD_CHANGE_VARIABLE send failed", e);
            pendingVarRequests.remove(seq);
            onResult.accept(null);
        }
    }

    private static String urlDecode(@NotNull String s) {
        if (s.indexOf('%') < 0) return s;
        try {
            return java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }

    /**
     * If the value looks like a Python expression (int, float, bool, None,
     * list/dict/tuple literal, identifier, attribute access, etc.), return
     * it as-is.  Otherwise treat it as a string literal and wrap it in
     * single quotes (with proper escaping) so pydevd's eval() yields the
     * original string verbatim.
     *
     * <p>For example:
     * <ul>
     *   <li>{@code "hello"}     → {@code "'hello'"}</li>
     *   <li>{@code "42"}        → {@code "42"}</li>
     *   <li>{@code "[1, 2]"}    → {@code "[1, 2]"}</li>
     *   <li>{@code "foo.bar"}   → {@code "foo.bar"}</li>
     * </ul>
     */
    private static String quoteIfString(@NotNull String value) {
        String s = value.stripLeading();
        if (s.isEmpty()) return "''";
        if (looksLikeLiteral(s)) return value;
        return escapeForPythonSingleQuote(value);
    }

    private static boolean looksLikeLiteral(@NotNull String s) {
        if (s.equals("True") || s.equals("False") || s.equals("None")) return true;
        if (Character.isDigit(s.charAt(0)) || s.charAt(0) == '-' || s.charAt(0) == '+') {
            // int / float
            try { Double.parseDouble(s); return true; } catch (NumberFormatException ignored) {}
        }
        char c = s.charAt(0);
        if (c == '\'' || c == '"' || c == '[' || c == '{' || c == '(') return true;
        if (Character.isLetter(c) || c == '_') {
            // Allow identifier, attribute access, calls, and subscripts.
            // E.g. foo, foo.bar, foo[0], foo(), foo(x).y, foo(1, 2) + 1, etc.
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (!(Character.isLetterOrDigit(ch)
                        || ch == '_' || ch == '.' || ch == '[' || ch == ']' || ch == ':'
                        || ch == '(' || ch == ')' || ch == ',' || ch == ' '
                        || ch == '+' || ch == '-' || ch == '*' || ch == '/'
                        || ch == '%' || ch == '=' || ch == '<' || ch == '>'
                        || ch == '!' || ch == '&' || ch == '|' || ch == '^'
                        || ch == '~' || ch == '?' || ch == ':')) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static String escapeForPythonSingleQuote(@NotNull String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('\'');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '\'': sb.append("\\'"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(c);
            }
        }
        sb.append('\'');
        return sb.toString();
    }

    /**
     * Sends CMD_EVALUATE_EXPRESSION (113) to pydevd to evaluate a Python
     * expression in the context of the currently stopped frame and delivers
     * the response XML to {@code onResult}.
     *
     * <p>Wire format: {@code <thread_id>\t<frame_id>\t<scope>\t<expression>\t<trim>\t<temp_name>}
     * The last 3 fields (trim, temp_name) are optional.
     */
    public void evaluateExpression(@NotNull String expression, @NotNull Consumer<String> onResult) {
        String tid = lastStoppedThreadId;
        String fid = lastStoppedFrameId;
        if (tid == null || fid == null) {
            LOG.warn("PydevdClient: evaluateExpression with no stopped frame");
            onResult.accept(null);
            return;
        }
        int seq = seqCounter.incrementAndGet();
        pendingVarRequests.put(seq, onResult);
        // LOCAL scope + trim=1 (true) + no temp name.
        // Note: pydevd parses trim via int(...) so we must use "1"/"0", not "True"/"False".
        String payload = tid + "\t" + fid + "\tLOCAL\t" + expression + "\t1\t";
        try {
            sendRaw(113 /* CMD_EVALUATE_EXPRESSION */, seq, payload);
        } catch (Exception e) {
            LOG.warn("PydevdClient: CMD_EVALUATE_EXPRESSION send failed", e);
            pendingVarRequests.remove(seq);
            onResult.accept(null);
        }
    }

    /**
     * Sends CMD_GET_VARIABLE (110) to pydevd to fetch the children of a
     * compound variable (dict, list, tuple, object) at {@code attrs} path
     * inside the currently stopped frame, and delivers the response XML
     * (or {@code null} on error) to {@code onResult}.
     *
     * <p>Wire format: {@code <thread_id>\t<frame_id>\t<scope>\t<dummy>\t<attrs>}
     * where {@code dummy} is discarded by pydevd, and {@code attrs} is a
     * tab-separated path of keys/indices (e.g. {@code "msg"} for the root var,
     * {@code "msg\thkey"} for a dict child).
     */
    public void requestVariableChildren(@NotNull String attrs, @NotNull Consumer<String> onResult) {
        String tid = lastStoppedThreadId;
        String fid = lastStoppedFrameId;
        if (tid == null || fid == null) {
            LOG.warn("PydevdClient: requestVariableChildren with no stopped frame");
            onResult.accept(null);
            return;
        }
        int seq = seqCounter.incrementAndGet();
        pendingVarRequests.put(seq, onResult);
        // LOCAL scope + dummy token + attrs path.
        // pydevd's CMD_GET_VARIABLE parser does:
        //    scope, _, attrs = text.split('\t', 2)
        // so it EXPECTS a dummy token before the actual attrs! If we omit it,
        // pydevd hits a ValueError (need 3 elements, got 2) and drops the cmd.
        String payload = tid + "\t" + fid + "\tLOCAL\tDUMMY\t" + attrs;
        try {
            sendRaw(110 /* CMD_GET_VARIABLE */, seq, payload);
        } catch (Exception e) {
            LOG.warn("PydevdClient: CMD_GET_VARIABLE send failed", e);
            pendingVarRequests.remove(seq);
            onResult.accept(null);
        }
    }

    private void close() {
        connected = false;
        try { if (out != null) out.close(); } catch (IOException ignored) {}
        try { if (in != null) in.close(); } catch (IOException ignored) {}
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        try { if (listenerSocket != null) listenerSocket.close(); } catch (IOException ignored) {}
        if (reader != null) reader.shutdownNow();
    }
}
