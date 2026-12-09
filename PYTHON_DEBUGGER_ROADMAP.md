# Python Debugger — Implementation Roadmap

> Cập nhật lần cuối: 2026-12-08 (nhánh `develop`, plugin `1.2.10.5`).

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

## ✅ P1 — DONE

| ID  | Feature                                  | Status   | Notes                                                                                  |
|-----|------------------------------------------|----------|----------------------------------------------------------------------------------------|
| 3   | Compound variable expansion (dict/list)  | **DONE** | `PyVariableValue.isCompound` + `computeChildren` → `CMD_GET_VARIABLE` qua `PydevdClient.requestVariableChildren`; children lazy, parse XML, expand đệ quy |

### Đã triển khai cho #3

- `isCompound(type)` heuristic: type không bắt đầu bằng primitive → compound (dict/list/tuple/set/custom class).
- `CMD_GET_VARIABLE` (110) với `attrs` path (`obj\tattr1\tattr2`), parse XML trả về thành child `XValue`.
- Con lazy, recurse khi user click ▶; `attrs` giữ nguyên chuỗi gốc pydevd emit (không decode).
- Bỏ `CMD_GET_ARRAY` (offset handling lỗi) — một fetch đủ cho dict/list thường gặp.

---

## 📋 P2 — Important, Not Yet Started

| ID  | Feature                                  | Status   | Notes                                                                 |
|-----|------------------------------------------|----------|-----------------------------------------------------------------------|
| 1   | Step Into Python keyword from Robot line | ❌ todo  | Verify resume protocol on Robot-side listener sends `pydevd` STEP_INTO |
| 2   | Python breakpoint syncing                | 🟡 partial | `CMD_SET_BREAK` 10-field format đã dùng; chưa verify hit count / condition |
| 4   | Exception breakpoints                    | 🟡 partial | `RobotExceptionBreakpointType` **đã đăng ký** nhưng **chưa nối** `CMD_SET_PY_EXCEPTION` (122) |
| 5   | Conditional breakpoints                  | ❌ todo  | `cond`/`expr` hiện gửi `"None"`; `pydevd` hỗ trợ `condition` trên `CMD_SET_BREAK` |
| 6   | Log message breakpoint                   | ❌ todo  | `pydevd` hỗ trợ `isLogpoint`/`log_message` trên `CMD_SET_BREAK`       |
| 7   | Drop Frame / Resume Frame                | ❌ todo  | `CMD_SET_NEXT_STATEMENT` (113) — needs careful frame-id handling     |
| 8   | Run to cursor (Python file)              | ❌ todo  | `CMD_RUN_TO_LINE` (118); hằng số đã khai báo nhưng chưa wire UI      |
| 9   | Step filters (skip stdlib)               | ❌ todo  | `pydevd_stepping` filters — register via DBG_SEND_TYPE_RUNTIME        |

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
