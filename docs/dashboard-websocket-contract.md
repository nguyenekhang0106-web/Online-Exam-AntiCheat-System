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

Text tối đa 1 KiB, 60 lệnh/phút/kết nối, một async send đang bay và thêm tối đa 16 frame đang chờ, timeout gửi 3 giây. Tràn giới hạn đóng socket. Bốn worker phân phối, queue tối đa 256 công việc trên JVM để cô lập sender khỏi I/O của client. Các con số là giới hạn ban đầu cho một instance; chưa định cỡ cho triển khai tải lớn. Khi queue đầy, kết nối bị ảnh hưởng được đóng để client đồng bộ lại. Hints đã được xếp trước ACK chuyển đề có thể đến trước ACK. Client tương lai phải kiểm examId và dùng REST khi chuyển đề, reconnect hoặc cần dữ liệu chính thức.

## Tín hiệu nghiệp vụ 7F.3B

```json
{"version":1,"type":"ATTEMPT_FORCED_SUBMITTED","eventId":"5191d8e2-4492-4ef4-a2b5-20de484bbe1a","examId":5,"attemptId":21,"serverTimeUtc":"2026-11-28T05:00:00.123Z"}
```

Mỗi frame yêu cầu đọc lại các khu vực dưới đây. `attemptId` là null cho thay đổi cấp đề. UUID nhận diện một hint trong JVM, dùng chung cho các tab nhận cùng lần phát. Thời gian UTC do server ghi nhận sau commit, trước khi xếp hàng. Thứ tự đến có thể khác thứ tự commit.

| type | Khu vực REST cần làm mới |
| --- | --- |
| ATTEMPT_STARTED, ATTEMPT_SUBMITTED | summary, participants, events nếu đang lọc theo trạng thái |
| ATTEMPT_PROGRESS_UPDATED, HEARTBEAT_UPDATED | summary, participants |
| CONNECTION_STATUS_CHANGED, CONCURRENT_SESSION_CHANGED | summary, participants, events |
| PROCTORING_EVENT_CREATED, WARNING_CREATED | summary, participants, events |
| ATTEMPT_FORCED_SUBMITTED, REVIEW_UPDATED | summary, participants, events |
| EXAM_UPDATED | thông tin đề và phạm vi PUBLIC, summary, participants, events |

Service đăng ký thay đổi trên connection đang thực hiện transaction. JdbcUnitOfWork chuyển các thay đổi cho listener sau khi commit thành công và đóng connection. Lỗi ghi, chấm điểm hoặc audit hủy toàn bộ danh sách. Một giao dịch có thể phát nhiều loại hint. Lỗi gửi được xử lý riêng sau commit. Retry lưu nguyên lựa chọn, retry cùng client event và tiếp tục lượt đã tồn tại đều dùng nhánh nghiệp vụ cũ. Nội dung đáp án, điểm và token không xuất hiện trên wire.

Registry bỏ qua đề chưa có người subscribe. Các lần lưu tiến độ và heartbeat trong cùng cửa sổ 500 ms dùng chung một ô theo (examId, attemptId, type), tối đa 512 ô trên JVM. Cảnh báo, kết thúc và đổi trạng thái được chuyển ngay đến pool 4 worker với 256 vị trí chờ. Khi pool hoặc bảng gộp đầy, lượt flush kế tiếp đóng socket bị ảnh hưởng và ghi log an toàn. Hàng đợi riêng tối đa 16 frame/socket. Frame mang định danh subscription nội bộ. Worker và bước lấy frame để gửi kiểm tra đúng subscription, session và quyền sở hữu đề. Mỗi lần gửi hint cần kiểm tra lại quyền, số truy vấn phụ thuộc logic authentication. Không truy vấn dữ liệu câu trả lời để dựng frame.

Bộ quét 7C chạy sau mỗi 30 giây, lấy tối đa 50 session ứng viên rồi khóa lượt, đọc lại lý do, chỉ đóng session còn đủ điều kiện. Heartbeat quá 90 giây được quan sát ngay cả khi browser im lặng. Độ trễ còn phụ thuộc backlog và khóa MySQL. Các session đã đóng vì TIMEOUT không lặp tín hiệu timeout; lượt kết thúc không tạo tín hiệu mất kết nối. Một sinh viên có nhiều session có thể vẫn CONNECTED sau khi một session timeout. Chỉ REST xác định trạng thái tổng hợp. 7F.3B tái sử dụng bộ quét và các event 7C hiện hữu, không thêm lần quét hoặc dòng log nghiệp vụ riêng.

**Hợp đồng cho client 7F.3C.** Sau SUBSCRIBED, đổi đề hoặc reconnect, tải đủ ba snapshot REST. Khi nhận hint đúng đề, gộp các vùng cần tải lại, giữ filter và trang hiện tại, bỏ response cũ khi đã chuyển đề. Nếu có hint trong lúc fetch, tải lại các vùng còn thay đổi sau khi fetch xong. Một frame tiến độ đến muộn không thể xác định trạng thái lượt thi. Khi socket đóng, reconnect có backoff và đồng bộ lại dù chưa thấy hint. Endpoint không cung cấp replay hoặc sequence toàn cục.

Publisher nằm trong bộ nhớ của một Tomcat JVM. JVM dừng sau commit có thể làm mất hint. Khi undeploy, listener ngắt publisher, dừng scheduler và worker, xóa hàng chờ và đóng socket. Các cập nhật trực tiếp qua PHP, SQL hay node khác cần tải lại REST. Thay đổi gián tiếp như thêm thành viên lớp, ghi danh, khóa tài khoản hoặc thay vai trò cũng cần làm mới snapshot danh sách phân công. EXAM_UPDATED bao phủ thao tác sửa đề và phân công trực tiếp qua ExamService.

## Tái lập

Từ root, đặt JAVA_HOME cho JDK 21+, chạy `.\mvnw.cmd clean package` và `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1`. Runner xác minh datadir của MySQL riêng trên 13367 và chạy Tomcat tại 18085. Dashboard 7F.2 tiếp tục tải thủ công từ ba REST API.
