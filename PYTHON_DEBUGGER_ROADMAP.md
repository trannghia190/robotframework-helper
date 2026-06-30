# Python Debugger — Implementation Roadmap

Status of the Python (.py file) debugger inside the
RobotFramework Helper IntelliJ plugin.

The Python debugger piggybacks on a bundled `pydevd` and uses a custom
`PydevdClient` (Java) that speaks the pydevd wire protocol over a
local TCP socket.  Robot-level breakpoints still use the bundled
`rf_debugger_listener.py` and `RobotDebugServer`.

> **Note:** The plugin-level roadmap (`ROADMAP.md`) covers the broader
> plugin (compatibility, PSI, RF syntax).  This file is scoped to the
> Python debugger feature only.

---

## ✅ P0 — Core MVP (DONE)

| Feature                                  | Notes                                                                 |
|------------------------------------------|-----------------------------------------------------------------------|
| Breakpoints in `.robot` files            | `RobotLineBreakpointType` + `RobotLineBreakpointHandler`              |
| Breakpoints in `.py` files               | `PythonLineBreakpointType` registered via `pydevd` CMD_SET_BREAK      |
| Launch (Run / Debug)                     | `RobotDebugProgramRunner` spawns robot with `--listener` + `pydevd`   |
| Step Over / Step Into / Resume / Stop    | Forwarded to pydevd + listener as appropriate                         |
| Console view with hyperlinks             | `TextConsoleBuilder` + `UrlFilter`                                    |
| Variables panel (locals)                 | `CMD_GET_FRAME` (group 0) returns `<var>` rows; parsed by regex       |
| Edit variable (Set Value)                | `CMD_CHANGE_VARIABLE` with URL-decode + smart literal-vs-string quoting |
| Watches                                  | `CMD_EVALUATE_EXPRESSION` (113)                                       |
| Evaluate Expression dialog               | `XDebuggerEvaluator` in `PyStackFrame` → `CMD_EVALUATE_EXPRESSION`   |
| Log-level toggle (Verbose)               | `VERBOSE` flag in `rf_debugger_listener.py`                           |
| 1-based ↔ 0-based line conversion        | Handled in `RoboDebuggerProcess.toOneBasedMap` / pydevd's own        |

---

## 🚧 P1 — In Progress

| ID  | Feature                                  | Status   | Notes                                                                                  |
|-----|------------------------------------------|----------|----------------------------------------------------------------------------------------|
| 3   | Compound variable expansion (dict/list)  | **NOW**  | Currently `hasChildren=false`; user cannot expand dict/list/object                     |

### Scope for #3

- Detect compound types from the `type` attribute of `<var>` (heuristic: starts with `dict`, `list`, `tuple`, `set`, custom class names — anything that's not a primitive `int/float/str/bool/None`).
- Issue `CMD_GET_VARIABLE` (110) with the variable's `attrs` path to fetch children.  pydevd returns `<xml><var name="key" type="..." value="..."/>...</xml>`.
- Build a child `XValue` per returned `<var>` row with lazy `getModifier` / `computeChildren`.  Recurse on demand when user clicks ▶.
- Use the `attrs` path syntax: `obj\tattr1\tattr2` — pydevd splits on tabs and walks the resolver.
- Avoid `CMD_GET_ARRAY` for now — pydevd's progressive-loading has buggy offset handling; one fetch is enough for typical Robot test dicts.

---

## 📋 P2 — Important, Not Yet Started

| ID  | Feature                                  | Notes                                                                 |
|-----|------------------------------------------|-----------------------------------------------------------------------|
| 1   | Step Into Python keyword from Robot line | Verify resume protocol on Robot-side listener sends `pydevd` STEP_INTO |
| 2   | Python breakpoint syncing                | `CMD_SET_BREAK` works but verify hit counts and condition handling    |
| 4   | Exception breakpoints                    | `CMD_SET_PY_EXCEPTION` (122) + listener-side listener change         |
| 5   | Conditional breakpoints                  | `pydevd` supports `condition` field on `CMD_SET_BREAK`               |
| 6   | Log message breakpoint                   | `pydevd` supports `log_message` field on `CMD_SET_BREAK`             |
| 7   | Drop Frame / Resume Frame                | `CMD_SET_NEXT_STATEMENT` (113) — needs careful frame-id handling     |
| 8   | Run to cursor (Python file)              | `CMD_RUN_TO_LINE` (118) on the cursor line in editor                  |
| 9   | Step filters (skip stdlib)               | `pydevd_stepping` filters — register via DBG_SEND_TYPE_RUNTIME        |

---

## 🎁 P3 — Nice to Have

| ID  | Feature                                  | Notes                                                                 |
|-----|------------------------------------------|-----------------------------------------------------------------------|
| 10  | Inline variable values (inlays)          | `InlayHintsProvider` for debug session only                            |
| 11  | Console input (REPL `evaluate`)          | Reuse `XDebuggerEvaluator.evaluate` on a synthetic frame              |
| 12  | Attach to running process                | Use `pydevd` "remote attach" mode + custom `RunConfiguration`          |
| 13  | Multi-scope Variables (globals/closure)  | `CMD_GET_FRAME` with `group_type=1` or 2 (SPECIAL, RETURN)            |
| 14  | `pydevd.settrace()` outside IDE          | Document the bundled pydevd path for non-IDE-driven debugging          |

---

## Files of Interest

- `src/main/java/.../ide/execution/RoboDebuggerProcess.java` — main XDebugProcess; `PyStackFrame`, `PyVariableValue`, `PyEvaluator`
- `src/main/java/.../ide/execution/debugpy/PydevdClient.java` — pydevd wire protocol client
- `src/main/resources/debugger/rf_debugger_listener.py` — Robot listener (line-based)
- `src/main/resources/debugger/` — bundled pydevd extracted here at runtime
- `src/main/resources/META-INF/plugin.xml` — breakpoint type + runner registration

## Wire Protocol Cheat-Sheet (pydevd)

| Cmd  | ID  | Direction | Wire format |
|------|-----|-----------|-------------|
| SET_BREAK            | 111 | IDE→pydevd | `<file>\t<line>\t<type>\t<condition>\t<log>\t<hit_count>...` |
| REMOVE_BREAK         | 112 | IDE→pydevd | `<file>\t<line>` |
| EVALUATE_EXPRESSION  | 113 | IDE→pydevd | `<tid>\t<fid>\t<scope>\t<expr>\t<trim>\t<temp_name>` |
| GET_FRAME            | 114 | IDE→pydevd | `<tid>\t<fid>\t<scope>\t<group_type>` |
| EXEC_EXPRESSION      | 115 | IDE→pydevd | same as EVALUATE_EXPRESSION but `doExec=True` |
| GET_VARIABLE         | 110 | IDE→pydevd | `<tid>\t<fid>\t<scope>\t<attrs>` (used for compound expansion) |
| CHANGE_VARIABLE      | 117 | IDE→pydevd | `<tid>\t<fid>\t<scope>\t<attr>\t<value>` (the value is eval'd) |
| RUN_TO_LINE          | 118 | IDE→pydevd | `<tid>\t<file>\t<line>` |
| RUN                  | 101 | IDE→pydevd | empty |

## Known pydevd Quirks (Workarounds in this plugin)

| Issue                                                | Workaround in this plugin                                       |
|------------------------------------------------------|------------------------------------------------------------------|
| `CMD_GET_VARIABLE` with empty `attrs` → pydevd KeyError | Use `CMD_GET_FRAME` for the root locals instead                |
| `change_attr_expression` returns `None` for literal  | `quoteIfString` wraps raw text in single quotes                  |
| `EVALUATE_EXPRESSION`'s `trim` field parsed as int   | Send `"1"` / `"0"`, not `"True"` / `"False"`                     |
| `get_offset("")` raises `ValueError` in pydevd < 2.9 | Avoid empty attrs in `CMD_GET_VARIABLE` for now                 |
| IntelliJ Variables editor URL-encodes text           | `urlDecode` runs on the value before quoting                     |
