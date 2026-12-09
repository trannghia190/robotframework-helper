"""Robot Framework listener that reports test progress to the IntelliJ
RobotFramework Helper plugin using TeamCity service messages.

The IDE's built-in ``OutputToGeneralTestEventsConverter`` parses lines of the
form ``##teamcity[command key='value' ...]`` from the process stdout and turns
them into a structured test tree (suites / tests / pass-fail / duration /
failure messages) in the Run tool window.

Each started suite/test advertises a ``robot://<absolute path>#<line>``
``locationHint``. ``RobotTestLocator`` on the Java side resolves that protocol
back to a PSI location so clicking a node jumps to the test definition.

Only the ``##teamcity[...]`` lines are consumed by the converter; everything
else robot prints stays in the console tab verbatim.

The listener uses API version 2, which Robot Framework supports from 3.x
through 7.x, matching the bundled debug listener.
"""

import os


def _esc(value):
    """Escape a value for a TeamCity service-message attribute.

    Reserved characters are escaped with a leading pipe.
    See https://www.jetbrains.com/help/teamcity/service-messages.html
    """
    text = "" if value is None else str(value)
    return (
        text.replace("|", "||")
        .replace("'", "|'")
        .replace("\n", "|n")
        .replace("\r", "|r")
        .replace("[", "|[")
        .replace("]", "|]")
    )


def _location(attrs):
    """Build a ``robot://`` location hint from a v2 listener attribute dict."""
    source = attrs.get("source") if attrs else None
    if not source:
        return ""
    try:
        absolute = os.path.abspath(str(source))
    except Exception:
        absolute = str(source)
    try:
        line = int(attrs.get("lineno") or 0)
    except (TypeError, ValueError):
        line = 0
    return "robot://%s#%d" % (absolute, line)


def _emit(message):
    # A newline-terminated, flushed line is required: the converter splits the
    # process output on newlines and only recognises whole-line messages.
    print(message, flush=True)


class rf_test_runner_listener:
    """Robot Framework v2 listener. Class name must match the module file."""

    ROBOT_LISTENER_API_VERSION = 2

    def start_suite(self, name, attrs):
        _emit("##teamcity[testSuiteStarted name='%s']" % _esc(name))

    def end_suite(self, name, attrs):
        _emit("##teamcity[testSuiteFinished name='%s']" % _esc(name))

    def start_test(self, name, attrs):
        location = _location(attrs)
        if location:
            _emit("##teamcity[testStarted name='%s' locationHint='%s']" % (_esc(name), _esc(location)))
        else:
            _emit("##teamcity[testStarted name='%s']" % _esc(name))

    def end_test(self, name, attrs):
        status = (attrs or {}).get("status", "PASS")

        if status == "FAIL":
            message = (attrs or {}).get("message", "") or ""
            _emit(
                "##teamcity[testFailed name='%s' message='%s' details='%s']"
                % (_esc(name), _esc(message), _esc(message))
            )
        elif status == "SKIP":
            message = (attrs or {}).get("message", "") or ""
            _emit("##teamcity[testIgnored name='%s' message='%s']" % (_esc(name), _esc(message)))

        duration = 0
        try:
            duration = int((attrs or {}).get("elapsedtime") or 0)
        except (TypeError, ValueError):
            duration = 0
        _emit("##teamcity[testFinished name='%s' duration='%d']" % (_esc(name), duration))
