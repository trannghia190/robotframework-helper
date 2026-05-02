"""
Robot Framework debug listener for RobotFramework Helper IntelliJ plugin.

Usage: --listener /path/to/rf_debugger_listener.py:<port>

Protocol (line-delimited UTF-8 over TCP):
  IDE → Listener:
    BREAKPOINT:<file>:<line>   set a breakpoint
    CLEAR:<file>:<line>        clear a breakpoint
    READY                      all breakpoints sent; start execution
    CONTINUE                   resume
    STEP_OVER                  step to next keyword at same/higher level
    STEP_INTO                  step into next keyword
    STOP                       abort the run

  Listener → IDE:
    STOPPED:<file>:<line>      paused at a breakpoint or step
    ENDED                      run finished
"""
import os
import json
import re
import socket
import sys
import threading
import time


class rf_debugger_listener:
    ROBOT_LISTENER_API_VERSION = 2

    def __init__(self, port=6612):
        self._port = int(port)
        self._breakpoints = set()   # "file:line" strings (normalised lower-case path)
        self._pause_next = False
        self._step_depth = None     # keyword depth when STEP_OVER was issued
        self._depth = 0             # current keyword nesting depth
        self._suite_depth = 0       # outermost suite depth (0 = not inside any suite yet)
        self._stopped = False       # set by STOP command; disables future pauses
        self._lock = threading.Lock()
        self._resume_event = threading.Event()
        self._sock = None
        self._reader = None         # buffered text reader (socket → IDE)
        self._writer = None         # buffered text writer (IDE ← listener)
        self._current_file = ''     # tracks current .robot file from suite/test events
        self._cached_vars_json = '[]'  # vars snapshot taken on RF main thread when paused

        print(f'[RF-DBG] Listener init, connecting to port {self._port}', file=sys.stderr, flush=True)
        self._connect()
        self._wait_for_ready()
        self._reader_thread = threading.Thread(target=self._read_loop, daemon=True)
        self._reader_thread.start()

    # ── connection ────────────────────────────────────────────────────────────

    def _connect(self):
        # Retry a few times in case the IDE server socket isn't ready yet.
        last_err = None
        for attempt in range(20):  # retry for up to 2 seconds
            try:
                sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                # Use explicit IPv4 loopback to avoid localhost→::1 mismatches.
                sock.connect(('127.0.0.1', self._port))
                self._sock = sock
                # Use separate reader/writer file objects for thread-safety:
                # _reader is used only in _wait_for_ready / _read_loop (background thread)
                # _writer is used only in _send (RF main thread and reader thread for close)
                self._reader = sock.makefile('r', encoding='utf-8', errors='replace')
                self._writer = sock.makefile('w', encoding='utf-8', errors='replace')
                return
            except OSError as e:
                last_err = e
                time.sleep(0.1)
        raise RuntimeError(f"rf_debugger_listener: could not connect to IDE on port {self._port}: {last_err}")

    def _send(self, msg):
        try:
            self._writer.write(msg + '\n')
            self._writer.flush()
        except Exception:
            pass

    # ── initial handshake: receive breakpoints then READY ────────────────────

    def _wait_for_ready(self):
        try:
            for raw in self._reader:
                line = raw.strip()
                if not line:
                    continue
                if line == 'READY':
                    break
                self._apply_command(line)
        except Exception as e:
            print(f'[RF-DBG] _wait_for_ready error: {e}', file=sys.stderr, flush=True)
        # Always report how many breakpoints we received
        print(f'[RF-DBG] Ready. Registered {len(self._breakpoints)} breakpoint(s): '
              f'{sorted(self._breakpoints)}', file=sys.stderr, flush=True)

    # ── background command reader ─────────────────────────────────────────────

    def _read_loop(self):
        try:
            for raw in self._reader:
                line = raw.strip()
                if not line:
                    continue
                # Catch per-command errors so the loop keeps running on any handler bug.
                try:
                    self._apply_command(line)
                except Exception as e:
                    print(f'[RF-DBG] _apply_command error ({line!r}): {e}',
                          file=sys.stderr, flush=True)
        except Exception as e:
            print(f'[RF-DBG] _read_loop connection error: {e}', file=sys.stderr, flush=True)
        # Only reach here on genuine socket close / IDE disconnect.
        self._resume_event.set()

    def _apply_command(self, line):
        if line.startswith('BREAKPOINT:'):
            rest = line[len('BREAKPOINT:'):]
            with self._lock:
                self._breakpoints.add(self._norm(rest))
        elif line.startswith('CLEAR:'):
            rest = line[len('CLEAR:'):]
            with self._lock:
                self._breakpoints.discard(self._norm(rest))
        elif line == 'CONTINUE':
            with self._lock:
                self._pause_next = False
                self._step_depth = None
            self._resume_event.set()
        elif line == 'STEP_OVER':
            with self._lock:
                self._step_depth = self._depth
                self._pause_next = False
            self._resume_event.set()
        elif line == 'STEP_INTO':
            with self._lock:
                self._pause_next = True
                self._step_depth = None
            self._resume_event.set()
        elif line == 'STOP':
            # IDE requested abort — resume any pending pause and disable future ones.
            self._stopped = True
            self._resume_event.set()
        elif line == 'GET_VARS':
            self._send('VARS:' + self._cached_vars_json)
        elif line.startswith('SET_VAR:'):
            rest = line[len('SET_VAR:'):]
            try:
                data = json.loads(rest)
                self._set_variable(data.get('name', ''), data.get('value', ''))
                # Refresh cache so next GET_VARS reflects the updated value.
                # Safe: RF main thread is still paused in _resume_event.wait().
                self._cached_vars_json = self._get_vars_json()
            except Exception as e:
                print(f'[RF-DBG] SET_VAR parse error: {e}', file=sys.stderr, flush=True)

    # ── listener callbacks ────────────────────────────────────────────────────

    def start_suite(self, name, attrs):
        """Track the current source file from the suite so we can fall back to it."""
        self._suite_depth += 1
        src = attrs.get('source') or ''
        if src:
            self._current_file = str(src)

    def end_suite(self, name, attrs):
        """When the outermost suite ends, all tests are done — signal the IDE immediately.

        This fires *before* RF writes output.xml/report.html, so the debug session
        can close right away without waiting for (potentially slow) report generation
        or a Selenium browser teardown that may be hanging.
        """
        self._suite_depth -= 1
        if self._suite_depth == 0:
            self._send('ENDED')

    def start_test(self, name, attrs):
        """Track the source file from each test (same as suite for single-file suites)."""
        src = attrs.get('source') or ''
        if src:
            self._current_file = str(src)

    def start_keyword(self, name, attrs):
        self._depth += 1
        # In RF 4+, 'source' is a pathlib.Path — always convert to str.
        raw_source = attrs.get('source')
        kw_source = str(raw_source) if raw_source else ''
        lineno = attrs.get('lineno') or 0

        # Prefer the keyword-call source if it points to a .robot/.resource file;
        # otherwise fall back to the current suite/test source tracked above.
        if kw_source and (kw_source.endswith('.robot') or kw_source.endswith('.resource')):
            source = kw_source
        elif self._current_file and (
                self._current_file.endswith('.robot') or self._current_file.endswith('.resource')):
            source = self._current_file
        else:
            source = kw_source

        if source and lineno:
            self._maybe_pause(source, int(lineno))

    def end_keyword(self, name, attrs):
        self._depth = max(0, self._depth - 1)

    def close(self):
        try:
            self._send('ENDED')
        except Exception:
            pass
        try:
            self._writer.close()
        except Exception:
            pass
        try:
            self._reader.close()
        except Exception:
            pass
        try:
            self._sock.close()
        except Exception:
            pass

    # ── variable inspection / modification ───────────────────────────────────

    def _get_vars_json(self):
        try:
            from robot.libraries.BuiltIn import BuiltIn
            variables = BuiltIn().get_variables()
            result = []
            for name, value in sorted(variables.items()):
                if self._is_builtin_var(name):
                    continue
                if isinstance(value, (list, tuple)):
                    str_val = '[' + ', '.join(repr(v) for v in list(value)[:30]) + ']'
                elif isinstance(value, dict):
                    items = list(value.items())[:30]
                    str_val = '{' + ', '.join(f'{repr(k)}: {repr(v)}' for k, v in items) + '}'
                else:
                    str_val = str(value)
                result.append({'name': name, 'value': str_val, 'type': type(value).__name__})
            return json.dumps(result)
        except Exception as e:
            print(f'[RF-DBG] get_vars error: {e}', file=sys.stderr, flush=True)
            return '[]'

    def _set_variable(self, name, value_str):
        try:
            from robot.libraries.BuiltIn import BuiltIn
            try:
                value = int(value_str)
            except ValueError:
                try:
                    value = float(value_str)
                except ValueError:
                    value = value_str
            bi = BuiltIn()
            try:
                bi.set_local_variable(name, value)   # RF 4.0+: sets in innermost scope
            except AttributeError:
                bi.set_test_variable(name, value)    # fallback for older RF
            print(f'[RF-DBG] SET {name} = {value!r}', file=sys.stderr, flush=True)
        except Exception as e:
            print(f'[RF-DBG] set_var error {name}={value_str}: {e}', file=sys.stderr, flush=True)

    @staticmethod
    def _is_builtin_var(name):
        """Return True for RF automatic variables (ALL_CAPS names like ${TEST NAME})."""
        m = re.match(r'^[\$@&]\{(.+)\}$', name)
        if not m:
            return True
        inner = m.group(1)
        # Built-ins are all-uppercase or well-known singleton names
        return inner == inner.upper() or inner in ('True', 'False', 'None')

    # ── pause logic ───────────────────────────────────────────────────────────

    def _maybe_pause(self, source, lineno):
        if self._stopped:
            return
        key = self._norm(source + ':' + str(lineno))
        with self._lock:
            bp_hit = key in self._breakpoints
            step_hit = (self._pause_next or
                        (self._step_depth is not None and self._depth <= self._step_depth))
            if not bp_hit and not step_hit:
                return
            self._pause_next = False
            self._step_depth = None
            # Clear the event INSIDE the lock to avoid a race where CONTINUE
            # arrives between releasing the lock and clearing the event.
            self._resume_event.clear()

        print(f'[RF-DBG] PAUSING at {source}:{lineno}', file=sys.stderr, flush=True)
        # Snapshot variables NOW on the RF main thread — safe and immediate.
        self._cached_vars_json = self._get_vars_json()
        self._send('STOPPED:' + source + ':' + str(lineno))
        self._resume_event.wait()

    @staticmethod
    def _norm(path_colon_line):
        """Normalize a 'path:line' string: resolve realpath, lowercase, forward slashes."""
        s = str(path_colon_line).replace('\\', '/')
        # Split off the ':line' suffix — careful to skip 'C:' drive letters on Windows.
        last_colon = s.rfind(':')
        if last_colon > 1:  # > 1 avoids treating 'C:' as a suffix
            file_part = s[:last_colon]
            line_part = s[last_colon:]
            try:
                # realpath resolves symlinks (e.g. macOS /tmp → /private/tmp)
                file_part = os.path.realpath(file_part)
            except Exception:
                pass
            return (file_part.replace('\\', '/') + line_part).lower()
        return s.lower()
