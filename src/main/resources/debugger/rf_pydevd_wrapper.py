"""
Wrapper script that lets the IntelliJ RobotFramework Helper plugin
launch `python -m robot.run --listener ...` under the pydevd debugger
WITHOUT requiring the user to `pip install pydevd-pycharm`.

The IDE copies this file alongside the bundled pydevd files extracted
from the JetBrains Python plugin, prepends that directory to PYTHONPATH,
and runs:

    python <pydevd_dir>/rf_pydevd_wrapper.py <port> -m robot.run --listener ...

What this script does:
  1. Reads the IDE-assigned pydevd port from argv[1].
  2. Calls pydevd.settrace() to attach the JetBrains debugger.
  3. Strips the wrapper-specific leading args and re-execs the remaining
     argv as `python -m robot.run <args>`, which is exactly what the
     RF listener expects.
"""
import os
import runpy
import sys
import threading
import types


# ── fd-2 (stderr file descriptor) filter ──────────────────────────────────
# pydevd's compiled C extension writes wire-level output via `os.write(2, ...)`
# — bypassing Python's `sys.stderr` object entirely.  We replace fd 2 with a
# pipe and forward it to a small filter thread that drops well-known lines.
# This must run as the VERY FIRST thing — before any pydevd import — because
# the import chain can trigger fd-2 writes eagerly.
def _install_fd2_filter():
    """Replace fd 2 with a pipe; a daemon thread filters and writes
    pydevd wire-level lines to the real stderr (fd 11), which Python
    exposes as sys.stderr.

    The "real" fd 2 is duplicated to a high-numbered slot (11) first so
    we have a stable target to write filtered output to.
    """
    # Reserve fd 11 for the "real" stderr that the filter thread will
    # write into.  os.dup2 is atomic; no race.
    try:
        os.dup2(2, 11)
    except OSError:
        return  # nothing we can do; fall back to no filter

    read_fd, write_fd = os.pipe()

    # Replace fd 2 with the write end of the pipe.
    os.dup2(write_fd, 2)
    os.close(write_fd)

    # Now sys.stderr is a Python text stream wrapping a buffer that
    # writes to fd 2 (the pipe).  We want filtered output to go to fd 11
    # (the original stderr), so re-bind sys.stderr to a stream over fd 11.
    _real_stderr = os.fdopen(11, "w", buffering=1, encoding="utf-8",
                             errors="replace", closefd=False)

    _DROP_PREFIXES = (
        "Sending cmd -->",
        "Debugger: received >>",
        "Received command:",
        "('Connecting to ',",
        "('Connected.',)",
        "Pydev debugger:",
        "Using Cython speedups",
        "Unable to load jupyter_debug plugin",
        "PYDEVD_FILTER_LIBRARIES",
        "Added breakpoint:",
        "LIBRARY_ROOTS [",
        "IDE_PROJECT_ROOTS [",
        "('processing internal command ',",
    )
    _MULTI_LINE_PREFIX = "Debugger: received >>"
    _MULTI_LINE_END = "<<"

    def _filter_loop():
        decoder_state = None
        in_dump = False
        # Read in 1 KiB chunks.
        with os.fdopen(read_fd, "r", buffering=1, encoding="utf-8",
                       errors="replace", closefd=True) as r:
            pending = ""
            while True:
                chunk = r.read(4096)
                if not chunk:
                    # Pipe closed — flush whatever is left and exit.
                    if pending:
                        if not in_dump:
                            _real_stderr.write(pending)
                            _real_stderr.flush()
                    break
                pending += chunk
                # Process complete lines only.
                while "\n" in pending:
                    line, pending = pending.split("\n", 1)
                    line_with_nl = line + "\n"
                    if in_dump:
                        if line == _MULTI_LINE_END:
                            in_dump = False
                        # drop
                        continue
                    drop = False
                    for prefix in _DROP_PREFIXES:
                        if line.startswith(prefix):
                            if line.startswith(_MULTI_LINE_PREFIX):
                                in_dump = True
                            drop = True
                            break
                    if not drop:
                        _real_stderr.write(line_with_nl)
                        _real_stderr.flush()
        try:
            _real_stderr.flush()
        except Exception:
            pass

    t = threading.Thread(target=_filter_loop, name="pydevd-stderr-filter",
                         daemon=True)
    t.start()

    # Replace sys.stderr so Python-level writes also go to fd 11.
    sys.stderr = _real_stderr


_install_fd2_filter()


# Suppress pydevd's verbose tracing BEFORE importing it.  PYDEVD_DEBUG=0
# turns off the "Received command: CMD_..." / "Sending cmd --> ..." prints
# that flood the Run console.
os.environ.setdefault("PYDEVD_DEBUG", "0")

# Pre-install a silent stub for pydev_log so that any pydev_log.info/debug
# calls that run during import become no-ops.
def _make_silent_pydev_log():
    m = types.ModuleType("_pydev_bundle.pydev_log")
    def _noop(*_a, **_k):
        return None
    m.debug = _noop
    m.info = _noop
    m.warn = _noop
    m.error = _noop
    m.error_once = _noop
    m.fatal = _noop
    m.exception = _noop
    return m

sys.modules.setdefault("_pydev_bundle.pydev_log", _make_silent_pydev_log())
sys.modules.setdefault("_pydevd_bundle.pydevd_log", _make_silent_pydev_log())


# Suppress wrapper-internal logging in release builds.  Flip to True to debug
# wrapper startup issues locally.
_WRAPPER_VERBOSE = False


def _log(msg):
    if not _WRAPPER_VERBOSE:
        return
    sys.stderr.write("rf_pydevd_wrapper: " + msg + "\n")
    sys.stderr.flush()


# ── Stderr filter ─────────────────────────────────────────────────────────
# pydevd's compiled C extension writes wire-level trace output directly to
# sys.stderr with `sys.stderr.write(...)` — bypassing pydev_log and any
# env-var flags.  Install a wrapper EARLY (before any pydevd import) that
# drops the well-known lines so they don't flood the user's Run console.
_FILTER_INSTALLED = False


def _install_stderr_filter():
    global _FILTER_INSTALLED
    if _FILTER_INSTALLED:
        return
    _FILTER_INSTALLED = True

    _PYDEVD_DROP_PREFIXES = (
        "Sending cmd -->",
        "Debugger: received >>",
        "Received command:",
        "('Connecting to ',",
        "('Connected.',)",
        "Pydev debugger:",
        "Using Cython speedups",
        "Unable to load jupyter_debug plugin",
        "PYDEVD_FILTER_LIBRARIES",
        "Added breakpoint:",
        "LIBRARY_ROOTS [",
        "IDE_PROJECT_ROOTS [",
        "('processing internal command ',",
    )
    # When we are inside a multi-line "Debugger: received" dump we want to
    # drop every indented continuation until the closing "<<".
    _MULTI_LINE_PREFIX = "Debugger: received >>"
    _MULTI_LINE_END = "<<"

    class _FilteredStderr(object):
        def __init__(self, real):
            self._real = real
            self._in_dump = False

        def write(self, s):
            if not isinstance(s, str):
                try:
                    s = s.decode("utf-8", errors="replace")
                except Exception:
                    pass
            if not s:
                return
            for line in s.splitlines(keepends=True):
                # Keep leading whitespace so we can match the indented
                # continuation lines of a multi-line dump.
                stripped = line.rstrip("\n").rstrip("\r")
                drop = False
                if self._in_dump:
                    if stripped == _MULTI_LINE_END:
                        self._in_dump = False
                    drop = True
                else:
                    for prefix in _PYDEVD_DROP_PREFIXES:
                        if stripped.startswith(prefix):
                            if stripped.startswith(_MULTI_LINE_PREFIX):
                                self._in_dump = True
                            drop = True
                            break
                if not drop:
                    self._real.write(line)

        def flush(self):
            try:
                self._real.flush()
            except Exception:
                pass

        def __getattr__(self, name):
            return getattr(self._real, name)

    sys.stderr = _FilteredStderr(sys.stderr)


def main():
    # Install the stderr filter FIRST — before importing pydevd, since
    # pydevd's import chain may emit wire-level output eagerly.
    _install_stderr_filter()

    if len(sys.argv) < 2:
        _log("missing port arg, exiting")
        sys.exit(2)

    # ── 1. Read the IDE's pydevd port from argv[1]. ────────────────────
    try:
        port = int(sys.argv[1])
    except ValueError:
        _log("invalid port %r, exiting" % sys.argv[1])
        sys.exit(2)
    _log("starting wrapper, pydevd port=%d, sys.executable=%s" % (port, sys.executable))
    _log("sys.path[0:5]=%s" % (sys.path[:5],))

    # Drop argv[0] (script name) and argv[1] (port) — the rest is the
    # original command the IDE wanted to run (e.g. "-m", "robot.run",
    # "--listener", "...").
    sys.argv = [sys.argv[0]] + sys.argv[2:]
    _log("after strip, sys.argv=%s" % (sys.argv,))

    # ── 2. Attach the pydevd debugger. ────────────────────────────────
    try:
        import pydevd_pycharm
    except ImportError as e:
        _log("pydevd_pycharm ImportError: %s — falling back to no-debug" % e)
        # Fall back: run the underlying command without debugging so the
        # user still gets RF results — better than a hard crash.
        runpy.run_module(sys.argv[1].lstrip("-m").strip() or "robot.run",
                         run_name="__main__", alter_sys=True)
        return

    _log("pydevd_pycharm imported from: %s" % (pydevd_pycharm.__file__,))
    # Connect to the IDE.  `suspend=False` lets RF start without waiting
    # for a Continue click — the RF listener handles the keyword-level
    # pause flow on its own, so the two channels don't fight.
    _log("calling pydevd_pycharm.settrace(host=127.0.0.1, port=%d)..." % port)
    try:
        pydevd_pycharm.settrace(
            host="127.0.0.1",
            port=port,
            suspend=False,
            stdoutToServer=False,
            stderrToServer=False,
        )
    except Exception as e:
        _log("settrace raised: %r — falling back" % e)
        if len(sys.argv) >= 2 and sys.argv[1] == "-m":
            module = sys.argv[2]
            sys.argv = [sys.argv[0]] + sys.argv[3:]
            runpy.run_module(module, run_name="__main__", alter_sys=True)
        return
    _log("settrace returned — pydevd attached, ready to run robot.run")

    # ── 3. Hand control to robot.run with the remaining argv. ─────────
    if len(sys.argv) >= 2 and sys.argv[1] == "-m":
        module = sys.argv[2]
        sys.argv = [sys.argv[0]] + sys.argv[3:]
        _log("running module: %s with argv=%s" % (module, sys.argv))
        runpy.run_module(module, run_name="__main__", alter_sys=True)
    else:
        # Direct script invocation (rare for RF, but be safe).
        script = sys.argv[1]
        sys.argv = [sys.argv[0]] + sys.argv[2:]
        _log("running script: %s with argv=%s" % (script, sys.argv))
        runpy.run_path(script, run_name="__main__")


if __name__ == "__main__":
    main()
