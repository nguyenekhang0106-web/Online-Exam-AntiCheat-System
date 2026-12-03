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

**Tích hợp client 7F.3C đã triển khai.** `proctoring-dashboard.js` mở tối đa một Native WebSocket tới `/ws/teacher/proctoring/dashboard` (tự chọn `ws://` hoặc `wss://` từ `window.location.protocol` + `window.location.host` + context path từ `dashboard.jsp`, không hardcode host/port và không truyền token trên URL). Sau `CONNECTED`, client gửi `SUBSCRIBE` cho đề đang chọn; sau `SUBSCRIBED` (khởi tạo, chuyển đề hoặc reconnect), tải đủ ba REST snapshot (`summary`, `participants`, `events`). `summary.sql` bổ sung cờ boolean `publicExam` tương thích ngược để chú thích `PUBLIC` và tên/trạng thái đề tự cập nhật khi nhận `EXAM_UPDATED` mà không cần tải lại trang.

Client kiểm tra chặt JSON v1 (`version===1`, `type`, `eventId`, `examId`, `attemptId`, `serverTimeUtc`), bỏ qua frame hỏng/lệch đề, chống trùng `eventId` bằng bộ nhớ giới hạn 512 khóa, gộp tín hiệu theo vùng bằng debounce có cận trên (`250 ms` thường, `60 ms` ưu tiên cho `WARNING_CREATED`/`ATTEMPT_FORCED_SUBMITTED`/`ATTEMPT_SUBMITTED`, `maxWait 1000 ms`), giữ cờ dirty khi panel đang fetch để không mất tín hiệu đến trong lúc tải, và hủy/bỏ response cũ bằng `AbortController` + `selectionGen` + `reqGen`. Giao diện giữ nguyên bộ lọc, từ khóa, sắp xếp, kích thước trang, `<details>` đang mở và tự lùi trang nếu trang hiện tại rỗng; không dùng `setInterval` gọi REST. Health check gửi `PING` mỗi 30 giây (timeout `PONG` 10 giây), xử lý `online`/`offline`/`visibilitychange`/`pagehide`/`pageshow`, reconnect theo exponential backoff có jitter (`1s → 30s`). Khi nhận close `1008`, client kiểm tra thẩm quyền qua REST `summary` để phân biệt hết phiên/đăng xuất (302 về `/login`), mất vai trò (`403`), mất quyền sở hữu đề (JSON `404`) với server đang reload/restart (`503`/lỗi mạng/non-JSON `404`). Nếu WebSocket không khả dụng ngay từ đầu khi REST vẫn hoạt động, Dashboard tự động chuyển về chế độ REST dự phòng cùng nút `Làm mới dữ liệu`. `scripts/run-local.ps1` mặc định khai báo `ONLINE_EXAM_WS_ORIGINS=http://127.0.0.1:$Port,http://localhost:$Port` khi chạy local qua VS Code task (`Ctrl+Shift+B`) mà không sửa `.env` hay hardcode trong mã Java.

Publisher nằm trong bộ nhớ của một Tomcat JVM. JVM dừng sau commit có thể làm mất hint. Khi undeploy, listener ngắt publisher, dừng scheduler và worker, xóa hàng chờ và đóng socket. Các cập nhật trực tiếp qua PHP, SQL hay node khác cần tải lại REST (hoặc bấm `Làm mới dữ liệu` / reconnect). Thay đổi gián tiếp như thêm thành viên lớp, ghi danh, khóa tài khoản hoặc thay vai trò cũng cần làm mới snapshot danh sách phân công. EXAM_UPDATED bao phủ thao tác sửa đề và phân công trực tiếp qua ExamService.

## Tái lập

Từ root, đặt JAVA_HOME cho JDK 21+, chạy `.\mvnw.cmd clean package` và `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1`. Runner xác minh datadir của MySQL riêng trên 13367, chạy Tomcat tại 18085 và kiểm thử Dashboard Real-time qua Edge headless (`scripts/verify-attempt-browser.mjs` và `scripts/verify-dashboard-realtime.mjs`).

## Cập nhật hiệu năng & bảo mật 7F.4

- **Chặn Binary WebSocket frame:** `DashboardSocket` cấu hình `maxBinaryMessageBufferSize=1024` và từ chối mọi binary frame bằng `1003 CANNOT_ACCEPT` (`Text JSON only`).
- **Tối ưu delivery, gộp lô và xác thực 1 truy vấn:** `DashboardSockets` dùng pool cố định 8 worker / hàng đợi 1024, chu kỳ `flush` 200 ms (bảng gộp tối đa 1024 ô) gửi theo lô `deliverBatch` theo từng socket; `DashboardSocket` nâng hàng đợi mỗi socket lên 128 frame, gộp các frame `ATTEMPT_PROGRESS_UPDATED`/`HEARTBEAT_UPDATED` trùng khi hàng đợi đang có ≥ 16 frame và gọi `DashboardDao.authorized(...)` qua 1 truy vấn read-only duy nhất (thay vì 2 kết nối chưa pool mỗi frame). Vẫn kiểm tra lại tươi từ MySQL ở đầu mỗi lệnh, mỗi batch/burst mới và bộ quét sức khỏe 15 giây.
- **Tối ưu độ trễ phát hiện heartbeat timeout (giữ nguyên ngưỡng 90 giây):** `AttemptExpiry` giảm chu kỳ quét `AttemptContactService.inspect()` từ 30 giây xuống 2 giây và xả tối đa 10 lô (500 phiên/nhịp). Độ trễ bổ sung sau mốc 90 giây giảm từ trung vị 28,8 giây xuống ~0,6 giây với chi phí truy vấn `AttemptSessionDao.pending` < 1 ms.
- **Connection Pool đọc/ghi tích hợp (`ConnectionFactory`):** tách Write Pool (mặc định 48 kết nối, cấu hình qua `ONLINE_EXAM_DB_POOL_MAX`) và Read Pool (32 kết nối) cho Dashboard REST, `DashboardSocket.revalidate()` và `AuthenticationService.currentReadOnly`; giải phóng sạch khi undeploy/reload thông qua `JdbcDeployment.contextDestroyed`.
- **Triển khai HTTPS/WSS qua reverse proxy (production):** đặt `ONLINE_EXAM_WS_ORIGINS=https://exam.example.edu` (không có path, không wildcard). Trên Nginx/Apache phía trước Tomcat, chuyển tiếp `Upgrade` và `Connection "upgrade"`, `Host`, `X-Forwarded-Proto https`, tăng `proxy_read_timeout` ≥ 180s để phù hợp idle timeout 120s và `PING` 30s của Dashboard. Kiểm thử local bằng `scripts/verify-7f4.ps1` (MySQL cô lập cổng 13368, Tomcat 18086, TLS proxy `https://127.0.0.1:18443`).

### Caddy HTTPS và HTTP 403 trên WebSocket

Dashboard và Live Camera dùng chung `DashboardSocket.Handshake.checkOrigin`. Browser gửi Origin của trang, ví dụ `https://dut-online-exam.duckdns.org`, kể cả khi Caddy chuyển tiếp vào Tomcat qua HTTP loopback. Allowlist so khớp nguyên chuỗi Origin gồm scheme, host và cổng nếu cổng khác mặc định. Với HTTPS cổng 443 dùng `https://dut-online-exam.duckdns.org`, không ghi thêm `:443`, dấu `/`, path hay `wss://`. Thiếu biến môi trường, giá trị sai hoặc chỉ có Origin local khiến Tomcat trả 403 trước khi gọi `modifyHandshake` và `@OnOpen`. Phiên và RBAC được kiểm tra sau HTTP 101 qua quyền truy cập của từng endpoint. Dashboard đóng phiên không hợp lệ bằng close code 1008. Live Camera đóng với lý do `UNAUTHORIZED` đối với tài khoản không đủ quyền.

Trên EC2, đặt đúng một dòng trong `/etc/online-exam/production.env`:

```ini
ONLINE_EXAM_WS_ORIGINS=https://dut-online-exam.duckdns.org
```

Kiểm tra service Tomcat đang đọc file bằng `sudo systemctl show tomcat10 -p EnvironmentFiles --no-pager`. Nếu file chưa được khai báo, dùng `sudo systemctl edit tomcat10` và thêm:

```ini
[Service]
EnvironmentFile=/etc/online-exam/production.env
```

Sau khi chọn thời điểm restart phù hợp, chạy `sudo systemctl daemon-reload` nếu vừa đổi drop-in, rồi `sudo systemctl restart tomcat10`. Xác minh **tiến trình thực** đã nạp đúng biến mà không in các biến khác:

```bash
pid=$(systemctl show tomcat10 -p MainPID --value)
test "$pid" -gt 0 &&
  sudo grep -zFxq 'ONLINE_EXAM_WS_ORIGINS=https://dut-online-exam.duckdns.org' "/proc/$pid/environ" &&
  printf '%s\n' 'Tomcat WebSocket origin loaded'
```

Với Caddy, site HTTPS có thể dùng `reverse_proxy 127.0.0.1:8080`. Giữ `Host` và `Origin` mà trình duyệt gửi. Caddy tự nâng cấp WebSocket và đặt `X-Forwarded-Proto` cho backend HTTP. Giữ connector Tomcat trên loopback và RemoteIpValve chỉ tin proxy loopback. Allowlist ứng dụng không suy ra Origin từ `Host` hoặc `X-Forwarded-*`. [Caddy reverse_proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy) · [Tomcat RemoteIpValve](https://tomcat.apache.org/tomcat-10.1-doc/api/org/apache/catalina/valves/RemoteIpValve.html)

Sau restart, đăng nhập lại bằng trình duyệt. DevTools Network → WS phải thấy 101 cho Dashboard, Live Camera STUDENT khi bật camera, và Live Camera TEACHER khi chọn xem. Kiểm tra Dashboard nhận sự kiện, video giải mã và dừng được. Nếu cả ba trả 101, các socket đã qua xác thực nhưng WebRTC báo ICE failed, điều tra kết nối NAT/STUN/TURN riêng. Không chia sẻ HAR, cookie hoặc query `view` của Live Camera khi gửi log.

**Kiểm chứng ngày 02/12/2026:** cùng WAR, Caddy 2.10.2 kết thúc TLS tại `https://127.0.0.1:18445` và chuyển HTTP đến Tomcat 10.1.61 có RemoteIpValve giới hạn loopback. Khi chỉ có Origin HTTP trong allowlist, cả ba endpoint trả 403. Sau khi thêm đúng Origin HTTPS vào môi trường của Tomcat, Edge đăng nhập qua Caddy và nhận 101 cho cả ba endpoint. Origin sai, sai cổng, thiếu hoặc `null` vẫn trả 403 dù chèn forwarded headers. Sinh viên dùng vai trò giảng viên và giảng viên mở sai đề bị chặn khi kiểm tra phiên/quyền. Dashboard nhận thay đổi sau khi subscribe. Hai lần xem video giải mã ở 320×240, dừng xem giữ camera nguồn, xem lại thành công và nộp bài đóng phiên xem. Kiểm thử trực tiếp HTTP local cũng nhận 101 và PONG. Log `target/caddy-wss-verify.log`. Chưa đọc biến môi trường của JVM trên EC2 hoặc kiểm thử lại production sau đổi cấu hình.

## 7D.3 · Webcam trong REST snapshot

Participants trả webcamState, webcamReportedAt, faceEventCount và latestFaceAt. Thời điểm hiển thị dùng server_received_at UTC. Số tín hiệu AI chỉ đếm NO_FACE/MULTIPLE_FACES của lượt tương ứng. Lịch sử events cung cấp từng mã, thời điểm, nguồn và trạng thái review. CAMERA_READY là lần báo sẵn sàng gần nhất; OFF biểu thị đề tắt webcam, NOT_STARTED là chưa bật, UNKNOWN là thiếu thông tin hoặc lượt không còn kết nối. CAMERA_INTERRUPTED và AI_UNAVAILABLE phân biệt gián đoạn camera với lỗi nhận diện.

Sau commit dùng PROCTORING_EVENT_CREATED và luồng invalidation hiện có để làm mới REST snapshot. Client không truyền frame, ảnh, video hay kết quả suy luận qua WebSocket. Dashboard thể hiện quan sát cuối cùng có thời điểm, không xác thực độc lập tình trạng camera.

## 7D.3B · Tối ưu hiệu năng Dashboard, Connection Pool và WebSocket

- **Tối ưu truy vấn SQL (`dashboard/base.sql`, `summary.sql`, `participants.sql`, `events.sql`, `AttemptDao.java`):** chuyển `ROW_NUMBER() ... priority` sang riêng `summary.sql` (loại bỏ bước window/sort thừa ở `participants` và `events`); lọc ngắn mạch `s.closed_at IS NULL AND s.last_seen_at > UTC_TIMESTAMP(3) - INTERVAL 90 SECOND` ngay trong điều kiện `LEFT JOIN login_sessions` của CTE `sessions`; dùng `STRAIGHT_JOIN` trong `assigned` và `AttemptDao.allOptions` (gỡ bảng `questions` thừa để tránh nghẽn optimizer `statistics`); phân trang `event_page` trước khi chạy subquery `violation_reviews` trong `events.sql`; thay CTE 3 window function trong `participants.sql` bằng `camera_counts` (`GROUP BY`) + `LEFT JOIN LATERAL` cho `ev` và `cam` có ngắn mạch `Impossible WHERE` khi tắt webcam; tối ưu `AttemptService.save` truy vấn đúng 1 câu hỏi (`AttemptDao.question`) và chuyển `AttemptService.paper` sang Read Pool không khóa.
- **Tối ưu Connection Pool & xác thực (`ConnectionFactory.java`, `AuthenticationService.java`, `AuthDao.java`, `DashboardService.java`):** giới hạn Write Pool mặc định `16–24` (theo số lõi, vẫn ghi đè được bằng `ONLINE_EXAM_DB_POOL_MAX`) và Read Pool `12–24` để tránh quá tải `Threads_running` trên InnoDB; lưu trạng thái `readOnly`/`isolation` trên kết nối vật lý để bỏ các lệnh `SET TRANSACTION`/`SELECT @@transaction_isolation` dư thừa; `AuthenticationService.current` đọc xác thực bằng `AuthDao.activeShared` (`FOR SHARE` trên Read Pool) và chỉ mở Write transaction gọi `touch` khi `last_seen_at` quá 10 giây (giữ nguyên tuần tự hóa khi thu hồi phiên đồng thời); `DashboardService` gộp các yêu cầu đồng thời trùng khóa `(owner, view, query)` đang bay (`in-flight single-flight`, không cache sau khi trả kết quả và không chia sẻ giữa các giảng viên).
- **Tối ưu phân phối WebSocket (`DashboardSockets.java`):** giảm chu kỳ `flush` xuống `100 ms` và đưa các sự kiện không khẩn cấp (`ATTEMPT_STARTED`, `PROCTORING_EVENT_CREATED`, `ATTEMPT_SUBMITTED`, `CONNECTION_STATUS_CHANGED`, `CONCURRENT_SESSION_CHANGED`) vào danh sách `pendingDistinct` không gộp để dùng chung một lần `revalidate()`/`deliverBatch` trên mỗi socket mà vẫn bảo toàn từng sự kiện riêng biệt (chỉ gộp `ATTEMPT_PROGRESS_UPDATED`/`HEARTBEAT_UPDATED` đúng hợp đồng); giữ gửi ngay cho `WARNING_CREATED`, `ATTEMPT_FORCED_SUBMITTED`, `REVIEW_UPDATED`, `EXAM_UPDATED`; giảm chu kỳ kiểm tra sức khỏe `health` từ 15 giây xuống 5 giây để phát hiện thu hồi quyền sở hữu/đăng xuất nhanh hơn.

## 7D.5A · Signaling camera

Dashboard tiếp tục nhận hint và tải các panel qua REST như 7F. Luồng xem camera mở endpoint riêng cho đúng cặp đề/lượt. Đóng viewer hoặc từ chối signaling không đóng subscription Dashboard. [Contract signaling và quyền truy cập](webrtc-live-contract.md)

## 7D.5B · Tích hợp tab Camera trực tiếp đa luồng

- **Mở rộng tương thích ngược trên REST Dashboard:**
  - `GET /teacher/proctoring/dashboard/summary` bổ sung `liveCameraEnabled` (boolean), `webcamMode` (`OFF`/`OPTIONAL`/`REQUIRED`) và `readyCameraCount` (số sinh viên `IN_PROGRESS`, `CONNECTED`, một phiên hoạt động có trạng thái camera gần nhất `CAMERA_READY`).
  - `GET /teacher/proctoring/dashboard/participants` bổ sung tham số lọc tùy chọn `camera` (`""` | `READY` | `AI_ALERT` | `ISSUE`) và giá trị `sort=ai` (ưu tiên `faceEventCount DESC, latestFaceAt DESC`). Endpoint `events` tiếp tục từ chối `camera` và `sort=ai` với HTTP `400`.
- **Điều phối Real-time theo tab đang mở:** Khi ở tab mặc định `Tổng quan & Lượt thi`, client giữ nguyên đúng 3 truy vấn REST (`summary`, `participants`, `events`) mà không phát sinh truy vấn nền cho tab camera. Khi giảng viên mở tab `Camera trực tiếp`, các hint WebSocket làm mới `summary` và lưới camera qua đối chiếu DOM theo khóa tại chỗ (`cameraCards`), bảo toàn các phần tử `<video>` WebRTC đang phát hợp lệ, bộ lọc, focus và vị trí cuộn; đồng thời giải phóng ngay các luồng không còn thuộc trang hiện tại, đã kết thúc lượt, mất kết nối hoặc khi rời tab / đổi đề / hết quyền.

7D.5C xác nhận Dashboard tiếp tục nhận cập nhật trong khi bốn video giải mã. Bộ kiểm tra giữ nguyên các phần tử video và focus bộ lọc khi có autosave, heartbeat, sự kiện AI và Evidence. Hai tab cùng tài khoản tranh năm lượt xem và nhận tối đa bốn video ở tầng server. [Biên bản 7D.5C](webrtc-live-contract.md)
