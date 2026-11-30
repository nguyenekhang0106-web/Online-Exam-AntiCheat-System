# WebRTC 7D.5A · Camera theo yêu cầu

## Chính sách và quyền

Chủ đề có thể bật xem trực tiếp trong cấu hình webcam của đề DRAFT. Khi lưu, camera OFF buộc live về 0. Snapshot được công bố cùng đề. Giá trị thiếu hoặc khác 1 được hiểu là tắt. Trường `$.webcam.live` nằm trong JSON hiện có. Trang chuẩn bị và trang làm bài thông báo khả năng xem trực tiếp trước khi bật camera. Ảnh JPEG theo quy tắc AI tiếp tục chịu chính sách `$.webcam.photo` riêng.

Dashboard hiển thị nút **Xem camera** cho lượt đang thi của đề đã bật. Mỗi trang hiển thị một sinh viên. Giới hạn server là bốn lượt đã ghép cho cùng tài khoản giảng viên trên toàn bộ các tab, một người xem mỗi lượt. Không tự bắt đầu xem khi chọn đề hoặc mở Dashboard.

## Signaling

Jakarta WebSocket `/ws/live/{role}/{exam}/{attempt}` dùng cùng danh sách Origin chính xác với Dashboard. Student đăng ký với STUDENT và exam=0, sau khi preview đã có hình. Teacher yêu cầu với TEACHER, ID đề đang chọn và ID lượt. Server lấy danh tính từ HTTP session và kiểm tra login session, vai trò hiện tại, trạng thái tài khoản, policy, deadline, lượt đang thi. Với sinh viên, cả chủ lượt và attempt_session đang mở phải khớp. Với giảng viên, cả ID đề trên đường dẫn và người sở hữu đề phải khớp.

Socket được cố định vào một lượt. Registry ghép hai socket đã được xác thực. Client không được chọn người nhận trong frame. CONFIG chứa danh sách ICE server cho phiên. START cho phép viewer tạo offer recvonly. OFFER và ANSWER mang chuỗi SDP JSON, ICE mang một đối tượng candidate JSON. Chỉ chấp nhận một media section video. SDP và ICE được giới hạn kích thước, số frame và hướng của offer/answer. Server kiểm tra lại hai đầu trước khi chuyển signaling. Video dùng DTLS-SRTP qua ICE; WebSocket chỉ mang thông điệp điều khiển. Ứng dụng không có bộ ghi video, đầu thu audio hay kho lưu SDP.

Trang sinh viên chỉ tạo RTCPeerConnection sau offer. Nó clone video track đang dùng cho preview, ưu tiên 320×240, 8 FPS, trần 10 FPS và 240.000 bit/s. Indicator xuất hiện trước khi gửi answer. Khi dừng, ứng dụng đóng peer và clone, giữ track gốc cho preview, AI và Evidence. Đóng socket ở một phía giải phóng cả cặp và slot. Student tự đăng ký lại khi preview còn hoạt động; giảng viên phải bấm xem lại. Đổi đề, rời trang hoặc mất camera kết thúc lượt xem.

PING mỗi 5 giây xác thực lại quyền qua MySQL. Client ngừng chia sẻ nếu quá 15 giây thiếu PONG. Socket có idle timeout 18 giây. Với cặp đang ghép, server cũng chạy vòng kiểm tra riêng mỗi 5 giây để đóng cả hai phía khi phiên hoặc quyền đổi, lượt hết hạn hoặc một phía im lặng quá 18 giây. Peer mất ICE liên tục 8 giây hoặc thương lượng quá 20 giây cũng đóng. Timer phía client phụ thuộc lịch thực thi trình duyệt. Timeout và kiểm tra quyền của signaling độc lập với heartbeat nộp bài.

## Triển khai

Dùng HTTPS/WSS và Origin của trang thi trong `ONLINE_EXAM_WS_ORIGINS`. TLS có thể kết thúc tại Tomcat hoặc reverse proxy có hỗ trợ WebSocket upgrade. Cấu hình tùy chọn `ONLINE_EXAM_RTC_ICE_SERVERS` là JSON array theo cú pháp RTCIceServer. Mặc định là danh sách rỗng, phù hợp thử nghiệm cùng máy/LAN. Có thể đặt URL STUN hoặc TURN/TURNS cùng username và credential của dịch vụ relay qua cấu hình runtime. Chỉ cấp thông tin được phép đưa tới client, với hạn dùng và hạn mức của TURN phù hợp. Không đặt khóa quản trị hoặc shared secret dùng để ký thông tin xác thực vào danh sách này.

Registry và giới hạn bốn luồng có phạm vi một JVM. Kiến trúc này dành cho một Tomcat; phân phối nhiều node cần cơ chế điều phối chung trước khi triển khai. Tốc độ khung hình, kích thước và bitrate thực tế phụ thuộc thương lượng, thiết bị và mạng. Số liệu nghiệm thu dùng camera giả trên loopback; không đại diện cho WAN, camera vật lý hoặc máy sinh viên.

## Kiểm tra trên môi trường cô lập

Sau khi đóng gói WAR bằng Maven Wrapper offline, đặt JAVA_HOME trỏ tới JDK 21+ trong PowerShell riêng. Chạy từ gốc repository:

```powershell
$env:WEBCAM_UI_ONLY='1'
$env:LIVE_CAMERA_TEST='1'
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1 -ExamUiOnly
```

Runner tạo MySQL riêng ở 127.0.0.1:13367, Tomcat HTTP ở 18085 và connector TLS test ở 18445. Hai tiến trình Edge headless dùng hai profile, hai cookie riêng và camera giả. Chỉ các profile test bỏ kiểm tra chứng thư tự ký. Chạy lại với LIVE_CAMERA_TEST=0 để kiểm tra webcam, Evidence và restart. Không dùng tài khoản thật.

| Phần | File thay đổi chính |
|---|---|
| Cấu hình DRAFT và snapshot | ExamServlet.java, ExamService.java, ExamDao.java, exam/detail.jsp |
| Thông báo và nguồn track | AttemptDao.java, AttemptService.java, attempt/webcam.jspf, live-camera.js |
| Signaling, quota và kiểm tra định kỳ | LiveCameraSocket.java, LiveCameraLifecycle.java |
| Viewer và quyền hiển thị | DashboardDao.java, proctoring/dashboard.jsp, proctoring-dashboard.js |
| Fixture và hồi quy | VerifyAttempts.java, VerifyDashboardSocket.java, verify-attempt-browser.mjs, verify-enforcement.ps1, smoke-test.ps1 |

## Nghiệm thu loopback ngày 30/11/2026

WAR cuối có SHA-256 `1C321579F42A65C44F2D168EA59CDEDAC17F98C608DB70FA54DE8D4CE8D5E9A3`. Maven Wrapper offline package PASS. Hai profile Edge riêng đã mở Dashboard và trang làm bài qua HTTPS của Tomcat. Sinh viên dùng camera giả. Khi kiểm tra ảnh bằng chứng, runner đưa khung một mặt rồi khung trống vào preview cho AI thật, trong khi clone của track camera ban đầu vẫn gửi tới viewer.

| Phép đo tại trình duyệt sinh viên | Preview + AI, chưa xem | Preview + AI, đang xem |
|---|---:|---:|
| Cửa sổ đo CDP | 1298 ms | 1373 ms |
| Thời gian renderer chạy tác vụ | 38 ms | 59 ms |
| JS heap, làm tròn đến MiB | 1 | 1 |
| Số lần AI trả kết quả trong phép thử¹ | 6 | 6 |
| Payload RTP đo trong cửa sổ ngắn | 0 Kbps | 73 Kbps |
| Autosave một lần | 298 ms | 102 ms |
| Heartbeat một lần | 86 ms | 51 ms |

¹ Đếm từ trước cửa sổ lấy mẫu đến khi kết thúc thao tác lưu và heartbeat. Thời gian tác vụ chỉ đo renderer, không bao gồm toàn bộ CPU của Edge hoặc GPU. Heap này không đại diện cho RSS. Giữ nguyên preview và worker cho cả hai mẫu. Bitrate đặt trần 240 Kbps; ở cảnh giả ít chuyển động, sender báo 320×240, 8 FPS. Không suy ra cải thiện autosave hoặc mức tải máy từ một cặp mẫu.

| Nghiệm thu | Kết quả và bằng chứng |
|---|---|
| HTTPS/WSS và video thật | PASS hai lần xem. Từ thao tác xem đến khi quan sát video đã giải mã là 4213 ms và 2407 ms. Receiver có video và 0 audio track. |
| Theo yêu cầu, stop và reconnect | PASS trước yêu cầu có 0 peer; chỉ báo sinh viên xuất hiện, tắt khi dừng. Preview còn hoạt động. Lần xem thứ hai dùng cùng một lần gọi getUserMedia trên trang thi. Rời trang làm bài đóng viewer. |
| Chính sách và quyền | PASS mặc định OFF, cập nhật DRAFT, công bố snapshot, kiểm tra thông báo và endpoint OFF. Kiểm tra từ chối sai vai trò, chéo đề, signaling không hợp lệ, đổi chủ đề và thu hồi phiên đang xem. |
| Quota và thời hạn | PASS bốn cặp signaling cùng một giảng viên; cặp thứ năm bị từ chối, slot dùng lại sau stop. Cặp im lặng bị đóng cả hai phía. Sau submit, bài đã chấm và signaling bị từ chối. |
| AI, Evidence và chức năng thi | PASS worker tiếp tục trả kết quả khi live, MySQL có JPEG của đúng lượt. Autosave và heartbeat thành công ở cả hai chế độ. Suite webcam riêng PASS Evidence rollback, quota, cleanup, deadline, buộc nộp, logout, liên kết Dashboard/Review và đọc lại sau restart. Suite webcam riêng chạy trên bản trước khi thêm watchdog; ca live tích hợp chạy trên WAR cuối. |
| Môi trường triển khai ngoài loopback | NOT RUN camera vật lý, qua NAT/WAN, TURN relay thực, nhiều JVM và bốn video đồng thời. Quota đã đo ở tầng signaling; video thật đã đo giữa hai browser. |

Log cục bộ: `target/7d5a-build.log`, `target/7d5a-final-live.log`, `target/7d5a-webcam-regression.log`. Trong quá trình kiểm tra, endpoint ban đầu từ chối cả URL hợp lệ vì Tomcat đưa path parameter vào parameter map. Kiểm tra query string trực tiếp đã khắc phục lỗi này và giữ nguyên kiểm tra ID đề/lượt, Origin và session.

**Hồi quy trên WAR cuối — PASS**, exit 0, `target/7d5a-dashboard-regression.log`. Dashboard kiểm tra WebSocket native, Origin, hai tab, logout thụ động, reload Tomcat, resync và giữ chi tiết/bộ lọc. Các luồng vào thi, save/retry, deadline, chấm điểm và rollback đạt. Trạng thái cuối và điểm giữ được sau restart. Cả 10 phép kiểm tra bố cục Edge ở 390/1280 px đạt.
