# Anti-Cheat · phím tắt, tải lại và cửa sổ làm bài

## Chính sách

Trước thay đổi này, clipboard, fullscreen và mất focus đã có detector riêng. Heartbeat có thể nhận biết hai phiên đăng nhập hoạt động gần nhau trong 90 giây nhưng không phân biệt được hai tab của cùng một phiên. Tải lại trang chưa có quy tắc chính thức.

Giảng viên cấu hình trên đề nháp. Khi công bố, thông số được lưu vào snapshot của đề. Với đề mới, mặc định tải lại chỉ nhắc nhở, ba quy tắc còn lại tắt. Đề đã công bố trước V15 giữ quy tắc cũ, kể cả tín hiệu hai phiên ghi nhận bởi heartbeat cũ.

| Quy tắc | Nguồn và điều kiện | Chống trùng |
|---|---|---|
| `KEYBOARD_SHORTCUT` | Trình duyệt chuyển sự kiện bàn phím cho trang thi và tổ hợp thuộc danh sách trong `browser-proctoring.js`. Hủy hành vi mặc định nếu sự kiện cho phép. | Bỏ qua giữ phím, dùng khóa sự kiện khi gửi lại và giới hạn cảnh báo chính thức cùng loại. Clipboard và fullscreen tiếp tục dùng detector riêng. |
| `PAGE_RELOAD` | Navigation Timing báo `reload`. Số lần tính cảnh báo chính thức cấu hình từ 1 đến 100, mặc định từ lần 3. | Một lần ghi nhận mỗi tài liệu được tải lại. Reconnect, mở trang lần đầu và thao tác F5/Ctrl+R riêng lẻ không tạo thêm bản ghi. |
| `CONCURRENT_TAB_DETECTED` | Máy chủ chặn yêu cầu chiếm quyền từ tài liệu khác trong cùng phiên đăng nhập. | Tối đa một sự kiện và một cảnh báo cùng loại trên mỗi lượt. |
| `CONCURRENT_SESSION_DETECTED` | Máy chủ chặn yêu cầu chiếm quyền từ phiên đăng nhập khác. Máy chủ không suy ra thiết bị vật lý từ phiên. | Tối đa một sự kiện và một cảnh báo cùng loại trên mỗi lượt. |

UI dùng ba chế độ Tắt, Chỉ nhắc nhở và Cảnh báo chính thức, tương ứng với `OFF`, `REMIND` và `OFFICIAL` trong snapshot. Chỉ cảnh báo do server tạo mới tăng số đếm và có thể kích hoạt trừ điểm, buộc nộp theo ngưỡng hiện có. Tín hiệu kết nối, timeout heartbeat, thay đổi quyền, phiên hết hạn hoặc bị thu hồi vẫn là trạng thái kỹ thuật. Dashboard và lịch sử lấy dữ liệu từ event và warning hiện có, dùng thời gian server, số lần ghi nhận và liên kết tới cảnh báo. Dashboard nhận cập nhật qua WebSocket hiện có.

## Quyền làm bài

Khi ít nhất một quy tắc đồng thời được bật, một tài liệu có quyền làm bài tại một thời điểm. Chế độ riêng của hai quy tắc quyết định loại xung đột nào được ghi nhận và tính cảnh báo. Trình duyệt có một định danh ngẫu nhiên mới cho từng tài liệu, kể cả tab được nhân bản. Máy chủ lưu hash trên lượt thi, gắn với phiên đăng nhập đã xác thực. Khóa hàng lượt thi bảo vệ việc cấp, gia hạn và chuyển quyền. Các thao tác ghi đáp án, gửi sự kiện, xác nhận cảnh báo, nộp bài và tải evidence đều kiểm tra quyền. Nội dung câu hỏi và khởi tạo webcam/AI/WebRTC chỉ có ở tài liệu được cấp quyền. Media và WebRTC dùng vé đọc riêng, gắn với phiên và thời hạn quyền làm bài. URL S3 đã cấp hết hạn theo TTL của media hiện có.

Heartbeat gia hạn quyền trong 90 giây. Khi rời trang, trình duyệt thử giải phóng quyền. Sau crash hoặc ngắt mạng kéo dài, quyền hết hạn theo thời gian server. Một yêu cầu khôi phục do reload vẫn phải chờ quyền cũ được giải phóng hoặc hết hạn. Việc chờ này chỉ chặn truy cập và không tạo cảnh báo đồng thời. Tài liệu cũ mất quyền ghi sau khi chuyển giao. Tất cả kiểm tra phiên đăng nhập, RBAC và CSRF tiếp tục áp dụng.

Migration V15 mở rộng enum cảnh báo và thêm ba cột nullable vào `exam_attempts`. Quyền làm bài được tra bằng khóa chính lượt thi và sự kiện được chống trùng bằng unique key hiện có. V15 giữ dữ liệu và các giá trị enum cũ.

## Giới hạn trình duyệt

Edge hoặc hệ điều hành có thể giữ lại F12, Ctrl+Shift+I/J/C, Ctrl+T/N/W và các tổ hợp khác. Chỉ các sự kiện đến DOM mới phát hiện được. Hệ thống không lưu nội dung bàn phím hoặc clipboard, không suy đoán DevTools và không theo dõi ứng dụng ngoài trình duyệt. Luồng làm bài tiếp tục dùng autosave, bản nháp cục bộ và deadline của server.

## Tệp triển khai

| Phạm vi | Tệp |
|---|---|
| Policy và quyền làm bài | `WarningRule.java`, `ExamServlet.java`, `ExamService.java`, `ExamDao.java`, `ExamClientLease.java`, `AttemptHeartbeatServlet.java`, `AttemptContactService.java`, `AttemptServlet.java`, `AttemptService.java`, `AttemptDao.java`, `detail.jsp` |
| Ghi nhận, cảnh báo và Dashboard | `ProctoringEventServlet.java`, `ProctoringWarningServlet.java`, `ProctoringService.java`, `ProctoringEventDao.java`, `ProctoringWarningDao.java`, `DashboardDao.java`, `events.jsp`, `events.sql`, `proctoring-dashboard.js` |
| Trang làm bài | `take.jsp`, `confirm.jsp`, `ExamAssets.java`, `attempt-focus.css`, `attempt-client.js`, `attempt.js`, `attempt-contact.js`, `attempt-warnings.js`, `browser-proctoring.js`, `exam-window.js` |
| Kiểm tra quyền media và camera | `EvidenceServlet.java`, `EvidenceService.java`, `LiveCameraSocket.java`, `live-camera.js` |
| Migration và runner | `V15__extended_proctoring_and_client_lease.sql`, `VerifyAttempts.java`, `verify-attempt-browser.mjs`, `verify-db-optimization.ps1`, `VerifyProfile.java`, `verify-profile.ps1` |
