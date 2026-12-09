# Roadmap

> Cập nhật lần cuối: 2026-12-08 — phản ánh trạng thái trên nhánh `develop`
> (plugin `1.2.10.5`, `pluginSinceBuild=233`, target `PC-2024.2`).
>
> Ký hiệu: ✅ done · 🟡 partial · ❌ chưa làm · ⚪ nice-to-have

---

## Trạng thái các mục tiêu gần

### 1. Ổn định compatibility với IntelliJ/PyCharm mới — 🟡 (gần xong)
- ✅ Bỏ các deprecated runtime warning lớn; build bằng IntelliJ Platform Gradle Plugin 2.x.
- ✅ `pluginSinceBuild=233`, bỏ `untilBuild` upper bound (commit `60783fd`).
- ✅ Fix resolution `BuiltIn` / `robot.libraries.*` trên PyCharm 2026.x (`findByQualifiedName` + path tie-break, không cache null).
- ✅ Fix WSL path cho run và debug.
- ❌ Còn `RobotOptionsProvider.getInstance(Project)` `@Deprecated` (~7 callsite) chưa thay bằng `getInstance()`.

### 2. Củng cố performance của PSI / inspection / resolve — 🟡
- ✅ Cache key theo scope trong `RobotFileManager`; cache lookup theo import/resource.
- ✅ Resolve poly-variant (multi-definition chooser) thay vì collapse về 1 kết quả.
- ✅ Giảm false-negative của `RobotKeywordNotFound` / `RobotVariableNotFound` (dùng `multiResolve`).
- ⚪ Chưa có repro case đo cho recursive keyword graph, file lớn, import sâu.
- ⚪ Chưa có profiling hotspot quanh `RobotFileImpl`, `HeadingImpl`, `RobotFileManager`.

### 3. Hoàn thiện run/debug lifecycle — ✅ (phần lớn, thiếu regression)
- ✅ Debug auto-stop sau khi ENDED; fix double `onEnded`; fix resume sau `SET_VAR`.
- ✅ Handshake ổn định (accept → READY); WSL path mapping.
- ✅ Run/Pabot: `suiteName` + `--suite` (đọc `Name` setting lúc chạy).
- ❌ Chưa có **automated regression test** cho các luồng run/debug.
- ❌ `RobotRunConfigurationProducer` cũ vẫn còn file (đã `@Deprecated`, không đăng ký) — nên xoá.

### 4. Audit và compatibility với Robot Framework mới — ✅ (phần lớn)
- ✅ Headings / settings mới: `Name`, `Test Tags`, `Task Tags`, `Keyword Tags`, `Metadata`; setting names case-insensitive; `Postcondition`/`Post Condition`.
- ✅ Control flow tokens: `IF`, `ELSE IF`, `ELSE`, `END`, `FOR`, `IN`, `IN RANGE/ENUMERATE/ZIP`, `WHILE` (kèm `limit=`/`on_limit=`), `TRY`/`EXCEPT`/`FINALLY`, `BREAK`/`CONTINUE`, `RETURN`, `GROUP`.
- ✅ Condition của `IF`/`ELSE IF`/`WHILE` không còn bị báo "keyword not found".
- ✅ `RETURN`/`EXCEPT`/`VAR` value/option cells được lex là argument.
- ✅ `VAR ... scope=TEST|SUITE|GLOBAL`: parse + resolve scope-aware + completion (GLOBAL cross-file).
- ✅ Inline Python `${{ ... }}` lex là 1 variable (kể cả dict literal), không bị báo undefined variable.
- 🟡 Inline `IF` (condition + inline keyword body): đã lex/parse body nhưng **chưa có PSI statement riêng**.
- 🟡 `GROUP` mới ở mức reserved word + recommendation, **chưa model thành block statement** trong parser/PSI.
- ❌ Chưa lập **compatibility matrix xuất bản** (kẻ bảng supported/partial/missing theo từng feature).
- ❌ Chưa verify debugger breakpoint mapping trên dòng `IF`/`TRY`/`WHILE`/`VAR`/`GROUP`.
- ❌ Chưa verify run line marker / run config producer với các syntax mới.

#### Checklist triển khai compatibility RF
- ✅ Rà `RobotKeywordProvider` — đã bổ sung toàn bộ reserved word block syntax mới.
- ✅ Rà `RobotLexer` — tokenization đúng cho block syntax mới + inline python.
- ✅ Rà `RobotParser` — condition statement tách riêng, VAR scope parse.
- 🟡 `GROUP` — đã lex/recommend, chưa parse thành statement/block.
- 🟡 inline `IF` — đã lex body, chưa có PSI statement riêng.
- ❌ Rà `ResolverUtils` để bỏ mapping vá tạm (chưa audit xong).
- ✅ `VAR` — đã parse + highlight + resolve scope-aware (vượt mức "chỉ map ở resolver").
- 🟡 `RETURN`/`[Return]` — cần rà compatibility cũ/mới (chưa đóng).
- 🟡 Inspections/completion/navigation trên block syntax mới — mới cover một phần.
- ❌ Debugger breakpoint mapping trên `IF`/`TRY`/`WHILE`/`VAR`/`GROUP`.
- ❌ Run line marker / run config producer với syntax mới.

---

## Tính năng nên làm tiếp

### 5. Structured test runner output — 🟡 MVP xong
- ✅ Hiển thị suite/test tree trong Run tool window (SM console qua `SMTestRunnerConnectionUtil`).
- ✅ Parse pass/fail/skip/message/duration từ TeamCity service messages do listener Python phát.
- ✅ Ctrl+Click từ node test → nhảy tới dòng định nghĩa (`RobotTestLocator`, protocol `robot://`).
- ❌ Rerun failed tests (`createRerunFailedTestsAction` chưa override — còn nợ).
- Ghi chú: `rf_test_runner_listener.py` emit `##teamcity[...]`; `RobotRunProfileState.execute()`
  dùng `SMTestRunnerConnectionUtil.createAndAttachConsole`. Chỉ áp dụng cho `robot.run`
  (không debug, không pabot). Fallback về text console khi config không phải SM provider.

### 6. Nâng trải nghiệm debugger — 🟡
- ✅ Variables cho scalar/list/dict/custom object (compound expansion qua `CMD_GET_VARIABLE`).
- ✅ Edit variable (Set Value), watches, evaluate expression (xem `PYTHON_DEBUGGER_ROADMAP.md`).
- ⚪ Watch/evaluate nâng cao + stack/context rõ hơn.

### 7. Cải thiện run configuration UX — 🟡
- ✅ `--suite` từ `Name` setting; "Run with tag" cho tag suite-level (regular + Pabot).
- ❌ Preset thuận tiện cho tag/variables/pabot/output dir.
- ❌ Validate input tốt hơn trong editor cấu hình.
- ❌ Làm rõ profile/template args trong UI.

## Cải tiến chất lượng mã

### 8. Giảm code cũ / deprecated nội bộ — 🟡
- ❌ Thay hết callsite `RobotOptionsProvider.getInstance(Project)` (~7).
- ❌ Xoá `RobotRunConfigurationProducer` cũ (đã deprecated, không đăng ký).
- 🟡 Gộp logic trùng giữa run actions / pabot actions.

### 9. Tăng độ tin cậy khi phát hành — 🟡
- 🟡 Test hiện có: 11 test lexer/AST thuần JUnit + 2 platform smoke test (platform test
  **hỏng headless** do `SettingsController`). Cần mở rộng cho navigation/rename/run/debug/imports.
- 🟡 Changelog có cập nhật theo bản; **compatibility matrix** thì chưa có.

---

## Thứ tự ưu tiên đề xuất (đã cập nhật theo thực trạng)

### Phase 1 — Dọn nợ kỹ thuật nhỏ (nhanh, rủi ro thấp)
- Dọn `RobotOptionsProvider.getInstance(Project)` deprecated + xoá producer cũ.
- Tick lại checklist RF còn 🟡 (đóng inline IF / GROUP PSI hoặc ghi rõ "won't model").

### Phase 2 — Tính năng giá trị cao
- **Structured test runner output** (mục 5) — nợ lớn nhất, tác động UX rõ nhất.
- Run configuration UX presets/validation.

### Phase 3 — Độ sâu & độ tin cậy
- Debugger P2 (exception/conditional/log breakpoint, run-to-cursor, step filters).
- Automated regression cho run/debug; metrics repro cho performance.
- Inspection expansion & structure view polish.

## Ghi chú
- Nếu có freeze hoặc warning runtime mới, ưu tiên sửa trước khi thêm feature lớn.
- Giữ mốc `pluginSinceBuild=233` và dọn dần compatibility code theo mốc đó.
