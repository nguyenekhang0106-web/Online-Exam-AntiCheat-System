# Dashboard WebSocket v1

Tomcat 10.1 cung cấp Jakarta WebSocket 2.1.1 server/client API (scope provided). Jackson Core dùng streaming parser để kiểm tra kiểu, trường lạ, khóa trùng, giới hạn số nguyên và dữ liệu thừa. Endpoint nhận text JSON tại `/ws/teacher/proctoring/dashboard` dưới context của WAR. Khi trang dùng HTTPS, client dùng wss; với HTTP dùng ws.

## Kết nối

Trước khi khởi động Tomcat local, đặt biến PowerShell của tiến trình cha:

```powershell
$env:ONLINE_EXAM_WS_ORIGINS = 'http://127.0.0.1:18080'
```

Production dùng danh sách origin HTTPS chính xác, phân cách bằng dấu phẩy. Đường dẫn context không thuộc origin. Cấu hình trống đóng quyền kết nối. Configurator so khớp Origin trong handshake, bỏ qua Host/forwarded headers; thiếu, null và origin ngoài danh sách bị từ chối. Tomcat lấy HttpSession từ handshake. Sau upgrade endpoint kiểm tra sessionRef phía server, trạng thái ACTIVE, hạn tuyệt đối, idle, thu hồi và TEACHER qua AuthenticationService.current(ref,false) trước khi gửi CONNECTED. Client phải chờ CONNECTED; HTTP 101 riêng lẻ chưa cấp quyền. URL không nhận query parameter. ADMIN chỉ có vai trò ADMIN và STUDENT đều bị đóng socket.

## Lệnh và phản hồi

```json
{"version":1,"type":"SUBSCRIBE","requestId":"r-1","examId":5}
```

UNSUBSCRIBE có cùng cấu trúc và examId phải khớp subscription hiện tại. PING bỏ trường examId. requestId gồm 1–64 ký tự ASCII chữ, số, gạch ngang hoặc gạch dưới. ExamId là số nguyên dương kiểu long. Mỗi kết nối chỉ giữ một đề. Subscribe thành công trả SUBSCRIBED, thay thế subscription cũ. Sai chủ đề trả ERROR/ACCESS_DENIED và giữ đề cũ nếu quyền cũ còn hiệu lực. Hủy đăng ký trả UNSUBSCRIBED; sai đề trả NOT_SUBSCRIBED. PING trả PONG. CONNECTED và các ACK có serverTimeUtc. Lỗi cú pháp/phiên bản/lệnh/trường không hợp lệ trả ERROR/INVALID_COMMAND và bỏ requestId. Lỗi quyền hoặc session đang sử dụng bị thu hồi đóng kết nối.

```json
{"version":1,"type":"SUBSCRIBED","requestId":"r-1","examId":5,"serverTimeUtc":"2026-11-28T05:00:00Z"}
```

## Vòng đời và hạn mức

Registry theo webapp, lưu endpoint riêng của mỗi WebSocket Session (Tomcat cấp ID), người dùng, sessionRef nội bộ, subscription, giờ kết nối và hoạt động cuối. Từng socket tuần tự hóa lệnh/ACK; mutex đăng ký chỉ bảo vệ giới hạn tổng 128 và 8 kết nối/tài khoản, cho phép nhiều tab. Bộ quét chung rà quyền khoảng 15 giây sau mỗi vòng, kiểm lại cả khi nhận lệnh/trước khi phát. Không giữ connection JDBC giữa các lần kiểm. PING/PONG ứng dụng dùng để kiểm tra vòng truyền và giữ socket hoạt động; không touch đồng hồ login. Idle Tomcat 120 giây. Cơ chế này độc lập heartbeat sinh viên 7C. Close/error bỏ socket khỏi registry. Listener dừng executor khi webapp kết thúc.

Text tối đa 1 KiB, 60 lệnh/phút/kết nối, một async send đang bay và thêm tối đa 16 frame đang chờ, timeout gửi 3 giây. Tràn giới hạn đóng socket. Bốn worker phân phối, queue tối đa 256 công việc trên JVM để cô lập sender khỏi I/O của client. Các con số là giới hạn ban đầu cho một instance; chưa định cỡ cho triển khai tải lớn. Queue đầy có thể bỏ hint. Hints đã được xếp trước ACK chuyển đề có thể đến trước ACK. Client tương lai phải kiểm examId và dùng REST khi chuyển đề, reconnect hoặc cần dữ liệu chính thức.

## Phần nối cho 7F.3B

DashboardSockets.dispatch(Change) là API nội bộ, lấy registry từ ServletContext theo tên đầy đủ lớp. Change chứa UUID, loại sự kiện từ enum Kind, examId và attemptId tùy chọn. Wire envelope chứa version, type, eventId, examId, attemptId và serverTimeUtc. Payload chỉ là định danh phục vụ tải lại. Worker xác nhận subscription và quyền khi gửi; không bảo đảm thứ tự giữa nhiều publisher, lưu bền hoặc exactly-once. Chỉ gọi sau commit ở giai đoạn tiếp theo. Publisher nghiệm thu chỉ được biên dịch vào bản sao WAR trong target/tomcat-smoke khi DB_URL khớp schema test cô lập.

## Tái lập

Từ root, đặt JAVA_HOME cho JDK 21+, chạy `.\mvnw.cmd clean package` và `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1`. Runner xác minh datadir của MySQL riêng trên 13367 và chạy Tomcat tại 18085. Dashboard 7F.2 tiếp tục tải thủ công từ ba REST API.
