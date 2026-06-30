# Roadmap

## Mục tiêu gần

### 1. Ổn định compatibility với IntelliJ/PyCharm mới
- Hoàn tất việc bỏ các deprecated runtime warning còn lại.
- Nâng `pluginSinceBuild` lên mốc phù hợp với phạm vi support thực tế.
- Rà các extension point/action/run configuration để tránh `PluginException` trên build mới.

### 2. Củng cố performance của PSI / inspection / resolve
- Tiếp tục giảm resolve lặp lại trong inspections.
- Thêm guard/caching cho keyword/variable resolution qua import graph.
- Tạo các repro case cho recursive keyword graph, file lớn, import sâu.
- Theo dõi thêm các hotspot quanh `RobotFileImpl`, `HeadingImpl`, `RobotFileManager`.

### 3. Hoàn thiện run/debug lifecycle
- Kiểm tra lại đầy đủ run/debug sau các fix gần đây.
- Thêm regression coverage cho:
  - debug auto-stop
  - run thường không báo lỗi framework quit unexpectedly
  - action update thread / run configuration factory compatibility
- Dọn các class/flow cũ không còn dùng nếu đã được thay bằng V2.

### 4. Audit và nâng compatibility với Robot Framework mới
- Lập compatibility matrix theo từng nhóm feature từ User Guide / BuiltIn hiện tại:
  - headings / settings
  - control flow (`IF`, `ELSE IF`, `ELSE`, `END`, `TRY`, `EXCEPT`, `FINALLY`, `WHILE`)
  - flow keywords (`BREAK`, `CONTINUE`, `RETURN`)
  - variable syntax mới (`VAR`)
  - task/template/group syntax
  - BuiltIn keywords liên quan tạo variable và control flow
- Với mỗi feature, đánh dấu rõ trạng thái:
  - supported
  - partial
  - missing / risky
- Tạo repro checklist thủ công cho mỗi feature ở sandbox IDE.

#### Checklist triển khai compatibility RF
- [ ] Rà `RobotKeywordProvider` để bổ sung keyword/recommendation còn thiếu theo docs mới.
- [ ] Rà `RobotLexer` để xác nhận tokenization đúng cho block syntax mới và syntax inline nếu có.
- [ ] Rà `RobotParser` để xác định chỗ đang chỉ nhận diện token nhưng chưa model đúng statement/block semantics.
- [ ] Kiểm tra explicit support cho `GROUP` syntax; nếu chưa có thì thêm vào backlog implementation đầu tiên.
- [ ] Kiểm tra explicit support cho inline `IF`; nếu mới chỉ có recommendation thì đưa vào backlog parser/PSI.
- [ ] Rà `ResolverUtils` để bỏ các mapping vá tạm nếu cần thay bằng support parser/PSI chuẩn hơn.
- [ ] Kiểm tra `VAR` hiện mới được map ở resolver hay đã được parse/highlight/inspection đầy đủ.
- [ ] Kiểm tra `RETURN`/`[Return]` compatibility để tránh lệch giữa syntax cũ và mới.
- [ ] Kiểm tra inspections/completion/navigation trên các block syntax mới.
- [ ] Kiểm tra debugger breakpoint mapping trên `IF` / `TRY` / `WHILE` / `VAR` / `GROUP` lines.
- [ ] Kiểm tra run line marker / run configuration producer có bị ảnh hưởng bởi syntax mới không.
- [ ] Sau khi chốt gaps, tách implementation thành các patch nhỏ theo thứ tự: parser/lexer → resolve/inspection → debug.

## Tính năng nên làm tiếp

### 5. Structured test runner output

### 4. Structured test runner output
- Hiển thị suite/test tree trong Run tool window.
- Parse pass/fail/message tốt hơn thay vì chỉ console text.
- Hỗ trợ rerun failed tests và điều hướng nhanh tới test lỗi.

### 5. Nâng trải nghiệm debugger
- Hiển thị variables tốt hơn cho scalar/list/dict.
- Cải thiện watch/evaluate/edit variable khi paused.
- Nếu khả thi, mở rộng protocol listener để hỗ trợ stack/context rõ hơn.

### 6. Cải thiện run configuration UX
- Làm rõ profile/template args trong UI.
- Hỗ trợ preset thuận tiện cho tag, variables, pabot, output dir.
- Validate input tốt hơn trong editor cấu hình.

## Cải tiến chất lượng mã

### 7. Giảm code cũ / deprecated nội bộ
- Thay hết callsite của `RobotOptionsProvider.getInstance(Project)`.
- Xem lại các producer cũ đã đánh dấu deprecated.
- Loại bỏ logic trùng giữa run actions / pabot actions nếu có thể gộp an toàn.

### 8. Tăng độ tin cậy khi phát hành
- Bổ sung test/repro checklist cho các luồng quan trọng:
  - navigation / completion
  - rename/refactor
  - run / debug / pabot
  - imports / variables / Python library resolution
- Cập nhật changelog và compatibility matrix rõ hơn theo từng bản.

## Thứ tự ưu tiên đề xuất

### Phase 1
- Compatibility warnings
- Resolver/inspection performance
- Run/debug regression checks

### Phase 2
- Structured test runner output
- Debugger UX improvements
- Run configuration UX

### Phase 3
- Refactor/deprecation cleanup
- Inspection expansion
- Project/structure view polish

## Ghi chú
- Nếu có freeze hoặc warning runtime mới, ưu tiên sửa trước khi thêm feature lớn.
- Nếu muốn support từ 2023 trở lên, cân nhắc chốt `pluginSinceBuild=233` và dọn compatibility code theo mốc đó.