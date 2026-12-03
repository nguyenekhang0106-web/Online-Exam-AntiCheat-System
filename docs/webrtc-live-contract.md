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

## Hotfix Production ngày 03/12/2026

Bản trước đặt trạng thái “Đang xem” ngay khi nhận `ontrack`. Trong phép tái hiện giữ lại ICE candidate, signaling vẫn có offer/answer và `ontrack` nhưng RTP bằng 0, số frame giải mã bằng 0, kích thước video 0 × 0. Tomcat Production trước hotfix gửi danh sách ICE rỗng cho hai phía. Sự cố thực tế trước deploy chưa có mẫu `getStats()` để xác định từng chặng.

Viewer hiện chỉ báo “Đang xem trực tiếp” sau khi ICE kết nối, frame giải mã và frame trình duyệt hiển thị. Phiên chưa có hình hết hạn sau khoảng 20 giây. Viewer hiển thị lỗi theo giai đoạn và có nút **Thử kết nối lại**. Khi mất đường truyền, phiên đóng để giải phóng peer, video và slot. Log chẩn đoán trong phiên giới hạn ở trạng thái, loại candidate, codec, bộ đếm và RTT.

### Coturn trên EC2 Production

- Cấu hình hiện tại dùng UDP/TCP 3478, relay UDP 49160–49175 và tạo credential REST 30 phút khi ghép đúng phiên đã phân quyền. ICE vẫn cho phép kết nối trực tiếp. Caddy tiếp tục phục vụ HTTPS/WSS trên 443. TURN TLS chưa bật.
- Coturn yêu cầu xác thực và giới hạn 8 allocation mỗi username, 16 allocation tổng, 80.000 byte/s mỗi phiên TURN và 640.000 byte/s toàn server. Dải cấm peer gồm mạng riêng, CGNAT, loopback, link-local, metadata EC2 và IPv6. Probe credential sai bị từ chối 401 và nhận 0 relay candidate.
- Renderer `scripts/aws/render-coturn.py` lấy public/private IPv4 từ IMDSv2 khi service khởi động. DNS công khai do timer DuckDNS hiện có cập nhật. Drop-in và installer nằm trong `scripts/aws/coturn-dropin.conf` và `scripts/aws/install-coturn.sh`. Khóa nằm trong tệp môi trường Production của Tomcat, quyền 0600, và trong cấu hình Coturn ở `/run`, quyền 0640.
- Khi cần phục hồi WAR, dùng `scripts/rollback-aws.ps1` theo runbook với backup dưới đây. Nếu public IP đổi, kiểm tra DNS và ánh xạ của Coturn trước khi thử lại. WAR rollback và cấu hình dịch vụ Coturn có vòng đời riêng.
- Bốn video relay liên tục ở trần 240 kbit/s mỗi video tương đương khoảng 0,43 GB/giờ tải video chiều ra, trước overhead và lưu lượng nền. Chi phí biên phụ thuộc bậc truyền dữ liệu áp dụng cho tài khoản AWS.

### Nghiệm thu WAR

- SHA-256 `87c5fbcbc1d6283a0b4c1b100f56f9abc1a6267619f5129ca342d5cb4ce0204f`. Backup `20261203T011042Z-655ddf469bcc4fd8a5c51f357b9820e0` đã kiểm manifest. Lúc đổi WAR có 0 lượt đang thi. Readiness đạt, Admission Gate đã mở lại, HTTPS 200 và tài nguyên khớp WAR. WSS đã nâng cấp thành công và từ chối đúng kết nối không đăng nhập.
- Edge trên môi trường cô lập qua HTTPS/WSS đạt 1, 2 và 4 video đồng thời, khoảng 8 FPS mỗi luồng trong cửa sổ 60 giây. Kiểm tra lượt xem thứ năm, phóng lớn, mất kết nối, thử lại, dọn clone và JPEG AI đạt. Xem `target/live-camera-hotfix-20261203/integration5.log`.
- Chrome dùng mã Student/Teacher được tải từ Production và signaling fixture. Hai peer ép relay qua Coturn Production, video VP8 320 × 240, 0 track audio. TURN UDP có `framesDecoded` 5 → 28, frame hiển thị 4 → 28 và gói nhận 24 → 47. TURN TCP có `framesDecoded` 5 → 29, frame hiển thị 5 → 29 và gói nhận 28 → 52. Mỗi phép đo kéo dài khoảng ba giây, không ghi nhận gói mất. Trong cùng khoảng đó bộ phát WAV TOEIC tiến khoảng ba giây.
- Exam 17 và 18 đều `PUBLISHED`, mỗi đề 100 câu. Exam 17 có `webcam=REQUIRED/live=1` và Exam 18 có `webcam=OFF/live=0`. **USER TEST PENDING** cho camera vật lý và lượt thi có phân quyền thật qua hai Wi-Fi riêng hoặc Wi-Fi với 4G/5G, gồm Safari iPhone và Chrome Android.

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

## 7D.5B · Multi-Camera Dashboard (30/11/2026)

### Giao diện, bộ lọc và vòng đời luồng

- **Tab Camera trực tiếp (`proctoring/dashboard.jsp`, `proctoring-dashboard.css`, `proctoring-dashboard.js`, `live-camera.js`):** Bổ sung thanh chuyển tab (`Tổng quan & Lượt thi` mặc định và `Camera trực tiếp` kèm huy hiệu `X/4`) bên trong Dashboard giảng viên, giữ nguyên hoàn toàn các bảng và luồng REST/WebSocket hiện có ở tab tổng quan. Nút `Xem camera` trong bảng lượt thi chuyển thẳng sang tab `Camera trực tiếp` và mở luồng sinh viên được chọn theo yêu cầu.
- **Lưới thẻ sinh viên responsive & bộ đếm:** Hiển thị tên sinh viên, MSSV, trạng thái lượt thi, trạng thái camera (`webcamState`), trạng thái kết nối (`connectionStatus`) và số bất thường AI (`faceEventCount` + thời điểm UTC / mã sự kiện). Phần đầu hiển thị **Camera sẵn sàng** (`summary.readyCameraCount`) và **Đang xem trực tiếp** (`0..4 / 4`) cùng nút `Dừng tất cả`.
- **Tìm kiếm, lọc, ưu tiên AI & phân trang (`DashboardServlet`, `DashboardQuery`, `DashboardDao`, `participants-camera.sql`):** Hỗ trợ `q` (tên/MSSV), `status`, `connection`, `camera` (`READY`, `AI_ALERT`, `ISSUE`), `sort=ai` (`faceEventCount DESC, latestFaceAt DESC`, mặc định trên tab Camera trực tiếp) và phân trang (`pageSize` 8/12/24). Các truy vấn mặc định khi không lọc/sắp xếp theo camera tiếp tục chạy nguyên vẹn `participants.sql`.
- **6 trạng thái hiển thị rõ ràng:** `Chưa xem`, `Đang kết nối`, `Đang xem`, `Mất kết nối`, `Camera không khả dụng` và `Lỗi`. `LiveCameraSocket` giữ nguyên giao thức signaling (`CONFIG`, `START`, `OFFER`, `ANSWER`, `ICE`, `PING`/`PONG`) và chính sách quyền/quota 7D.5A, chỉ bổ sung mã lý do đóng phiên (`CAMERA_UNAVAILABLE`, `QUOTA_EXCEEDED`, `STREAM_BUSY`, `UNAUTHORIZED`) trên `CloseReason` để client phân biệt chính xác trạng thái.
- **Phóng lớn không tạo peer mới (`#camera-spotlight`):** Gắn trực tiếp `MediaStream` đang hoạt động của thẻ (`spotlightVideo.srcObject = session.stream`), tạo **0** `RTCPeerConnection` và **0** WebSocket mới; đóng khung phóng lớn giữ nguyên luồng trên thẻ.
- **Giải phóng tài nguyên & Partial DOM Update không gián đoạn:** Tối đa 4 luồng đồng thời theo yêu cầu giảng viên (không tự mở khi phát hiện AI, không thu âm, không ghi hình, giữ nguyên thông báo quan sát phía sinh viên). Tự động đóng và giải phóng `RTCPeerConnection` + WebSocket khi bấm `Dừng xem` / `Dừng tất cả`, đổi trang phân trang, đổi đề thi, rời tab `Camera trực tiếp`, lượt thi kết thúc/mất kết nối, hết phiên/mất quyền (`stopRealtime`) hoặc `pagehide`. Cập nhật Real-time đối chiếu thẻ theo khóa tại chỗ (`cameraCards`), bảo toàn phần tử `<video>` đang phát, ô lọc đang focus và vị trí cuộn.

### Nghiệm thu 7D.5B (WAR `CB87DF94F389B9655CE43C14385D39ADD2C13412837C0B45809A9EF91CA39104`)

- **Live WebRTC đa luồng (`target/verify-7d5b-live.log`, `scripts/verify-multicamera-7d5b.mjs`, exit 0):** PASS 5 sinh viên mở camera giả + WSS chờ trên Edge headless (`https://127.0.0.1:18445`); PASS **4 luồng video WebRTC thật giải mã đồng thời** (`0` audio track, cả 4 sinh viên hiện thông báo quan sát, sinh viên thứ 5 không hiện); PASS **từ chối luồng thứ 5** (`4/4` khóa nút UI, gọi trực tiếp trả `Lỗi`, giữ nguyên `4` peer, dừng 1 luồng giải phóng slot cho sinh viên thứ 5 xem thành công); PASS phóng lớn dùng chung `MediaStream` (`0` peer/socket tăng thêm); PASS ngắt luồng hiện `Mất kết nối` + `Xem lại` khôi phục thành công; PASS Partial DOM Update khi sinh viên đang xem thực hiện autosave, heartbeat, sự kiện AI `NO_FACE` và upload ảnh bằng chứng JPEG (giữ nguyên 4 thẻ `<video>` đang chạy và focus bộ lọc); PASS giải phóng luồng khi chuyển trang, rời tab Camera, đổi đề sang đề tắt live (`Camera không khả dụng`); PASS responsive `390 px` và `1280 px` (`0` tràn ngang). Ảnh chụp lưu tại `target/screenshots-7d5b/multicamera-grid-1280.png`, `multicamera-spotlight-1280.png` và `multicamera-grid-390.png`.
- **Hồi quy (`target/verify-7d5b-webcam-reg.log`, `target/verify-7d5b-full-reg.log`, exit 0):** PASS MediaPipe AI + Evidence JPEG + khởi động lại Tomcat, cùng toàn bộ hồi quy 7A–7E.5, UX.1, Real-time Dashboard 7F.1–7F.3C, logout/reload Tomcat và 10/10 bố cục Edge 390/1280 px.
- **NOT RUN / Giới hạn:** Camera vật lý thật, mạng WAN/NAT và TURN production thực tế, triển khai nhiều JVM/SFU (ngoài phạm vi 7D.5B). Giai đoạn 7D.4 giữ nguyên trạng thái `PARTIAL`.

## Nghiệm thu thực tế sau 7D.5C

1. Cấu hình HTTPS/WSS và Origin thực tế qua biến môi trường của Tomcat. Dùng tài khoản thử và thông báo cho người tham gia trước khi bật camera. Kiểm tra trên hai thiết bị có camera thật và hai mạng khác NAT.
2. Kiểm tra trước với danh sách ICE mặc định, sau đó cấp cấu hình STUN/TURN bằng biến runtime. Nếu cần chứng minh relay, dùng một phiên thử chỉ cho phép relay và xác nhận selected candidate pair có candidate type relay qua WebRTC stats. Thử UDP và đường TCP/TLS theo cấu hình triển khai. Xác minh credential test có thời hạn và không xuất hiện trong log nghiệm thu.
3. Giữ 1, 2 và 4 video liên tục trên mạng thực. Lưu thời gian đến khung hình đầu tiên, FPS, bitrate, packet loss, CPU và RAM. Đối chiếu baseline và sau khi đóng. Thử ngắt mạng, đổi NAT, gián đoạn thiết bị, logout, thu hồi phiên/quyền, deadline và buộc nộp khi đang xem. Kiểm tra video kết thúc, chỉ báo, track và slot trước khi kết nối lại.
4. Kiểm tra quyền riêng tư bằng đề OFF/ON, chỉ báo và video-only. Quan sát preview và AI tiếp tục chạy sau khi giảng viên dừng xem. Khi chính trình duyệt sinh viên đóng camera hoặc kết thúc bài, kiểm tra camera được giải phóng. Xác nhận Evidence chỉ có JPEG theo chính sách đã công bố.

## 7D.5C · Đo live WebRTC trên loopback

WAR SHA-256 `30093B69D211CF8EA750C6C645FBA590DAC183E600C6E8CB31C8066B8FB926DC`. Maven Wrapper offline PASS. Runner dùng 5 sinh viên có preview và MediaPipe trong các Edge context cô lập. Chạy lần lượt 1, 2, 4 luồng thật qua HTTPS/WSS. Mỗi mức giữ 60 giây sau khi video đã được giải mã. Các luồng dùng ICE host trên loopback với danh sách STUN/TURN rỗng.

| Số video | Cửa sổ | FPS mỗi luồng | Payload RTP Kbps mỗi luồng | RTP mất / nhận | CPU Edge (% một lõi) | RAM private Edge đầu → cuối (MiB) |
|---:|---:|---:|---:|---:|---:|---:|
| 0 trước thử | 10,0 s | — | — | — | 193 | 1606 → 1442 |
| 1 | 60,0 s | 8,00 | 89 | 0 / 911 | 175 | 1518 → 1086 |
| 2 | 60,0 s | 8,00 | 88–89 | 0 / 1835 | 162 | 1132 → 1116 |
| 4 | 60,2 s | 7,62 | 82–83 | 0 / 3408 | 149 | 1200 → 1342 |

Thời gian từ thao tác xem tới khung đầu với bốn lần mở là 3278, 1183, 372 và 383 ms. CPU/RAM cộng gộp các tiến trình Edge của fixture trên cùng máy, gồm sinh viên, giảng viên và tiến trình phụ. Thứ tự tăng tải và chênh lệch cửa sổ baseline khiến kết quả tài nguyên không dùng được để suy ra chi phí biên mỗi video. Số đo RTP đến từ receiver, chỉ gồm video và không đại diện cho WAN. Cả bốn worker trên các lượt đang phát trả 197–200 kết quả trong cửa sổ bốn luồng.

Log cục bộ ở `target/7d5c-build.log` và `target/7d5c-live.log`. Runner dùng biến `LIVE_CAMERA_VALIDATION=1` cùng chế độ scratch HTTPS/WSS mô tả ở trên. Lần chạy đầu cho thấy cảnh báo AI sinh thêm làm sai giả định thứ tự dữ liệu seed. Phép thử 7D.5C cho phép dữ liệu AI phát sinh, kiểm tra kết quả worker và giữ bộ kiểm tra số đếm chính xác của 7D.5B khi chạy riêng.

Sau khi đóng video, mẫu 10,1 giây ghi 144% một lõi và RAM private 1363 → 1317 MiB. Browser xác nhận mọi peer và socket viewer đã đóng, tất cả track clone đã ended, và mỗi sinh viên còn đúng một socket standby cùng preview gốc. Mở lại dùng lại slot. Khoảng lấy mẫu ngắn không đủ để kết luận về RAM trong một ca thi kéo dài.

| Hạng mục | Kết quả 7D.5C |
|---|---|
| Video 1/2/4, HTTPS/WSS, quyền riêng tư | PASS. Đủ 60 giây mỗi mức. Không tự mở peer trước thao tác xem, chỉ báo đúng bốn sinh viên, receiver có 0 audio track. Kiểm tra mã nguồn đường live không thấy cơ chế ghi video. |
| Quota và đồng thời | PASS. Server trả QUOTA_EXCEEDED ở tab thứ hai khi đã đủ bốn. Năm lệnh bắt đầu đồng thời trên hai tab cùng tài khoản cho đúng bốn video; slot dùng lại được. |
| RBAC, IDOR, phạm vi đề và tín hiệu | PASS các ca policy OFF, sai role, lệch ID đề/lượt, frame sai vai trò và quyền sở hữu thay đổi. Fixture thu hồi phiên DB làm cặp signaling đóng. HTTP logout của một giảng viên ở phiên riêng cũng kết thúc video đang phát. |
| Vòng đời media | PASS dừng xem, camera stop qua nút ứng dụng, socket WSS bị ngắt rồi xem lại, reload trình duyệt, logout, đổi đề/trang, đổi ownership, deadline, submit và forced submission. Deadline/forced dùng fixture MySQL cô lập; kiểm tra đã chấm sau khi kết thúc. Nộp khi bốn video hoạt động dừng đúng video của sinh viên đã nộp, ba video còn tiếp tục. |
| AI, Evidence, autosave, heartbeat và Dashboard | PASS khi bốn video đang phát. MediaPipe trả kết quả, Evidence JPEG đọc được qua REST, video được giữ qua cập nhật Dashboard. Hồi quy Dashboard/lượt thi UX, restart và 10/10 bố cục PASS, exit 0 trong target/7d5c-regression.log. |
| Mất đường media độc lập, camera vật lý, WAN/NAT và TURN | NOT RUN. Runner ngắt signaling WSS để kiểm chứng cleanup và reconnect. Máy không có TURN server hoạt động, tất cả candidate được chọn là host. Làm theo checklist triển khai thực tế ở trên. |

Runner có chế độ LIVE_CAMERA_LIFECYCLE_RETRY=1 để chạy lại phần vòng đời trên cùng WAR, bỏ các cửa sổ lấy mẫu dài đã thu đủ. Bản chạy lại xác nhận các ca camera stop, reload, logout, thu hồi quyền, deadline và forced submission trong target/7d5c-lifecycle.log. Lần đó ca signaling im lặng chạy sau cùng thất bại vì phiên liên lạc của fixture đã quá hạn; runner bổ sung heartbeat trước ca này. Các thay đổi 7D.5C nằm ở runner và tài liệu.

Lượt xác nhận cuối trên cùng WAR (target/7d5c-final.log) exit 0, gồm các ca vòng đời media, từ chối signaling, cặp im lặng đóng cả hai đầu và từ chối kết nối sau nộp bài.
