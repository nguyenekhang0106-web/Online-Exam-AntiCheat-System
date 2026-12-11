<p align="center">
  <img src="src/main/webapp/assets/img/dut-logo.jpg" alt="Logo Trường Đại học Bách khoa – Đại học Đà Nẵng" width="72">
</p>

<h1 align="center">DUT Online Exam</h1>

<p align="center"><strong>Cổng thi và đánh giá trực tuyến có giám sát</strong></p>
<p align="center">Java 21 · Jakarta Servlet &amp; JSP · MySQL · MediaPipe · WebRTC</p>

![Trang chủ DUT Online Exam với lối vào quản trị học vụ, ngân hàng câu hỏi và phòng thi](docs/readme-assets/home.webp)

## Tổng quan

DUT Online Exam hỗ trợ tổ chức thi trắc nghiệm từ khâu soạn đề, phân công và làm bài đến chấm điểm, công bố kết quả và xem xét cảnh báo. Hệ thống có ba vai trò với phạm vi thao tác riêng.

| Vai trò | Chức năng |
| --- | --- |
| **Sinh viên** | Xem lịch thi, đọc quy định, làm bài có hình ảnh và âm thanh, lưu đáp án tự động, nộp bài và xem kết quả theo chính sách của đề. |
| **Giảng viên** | Quản lý ngân hàng và phiên bản câu hỏi, tạo đề, cấu hình phân trang và chính sách nghe, phân công thi, theo dõi cảnh báo và xem bằng chứng theo quyền. |
| **Quản trị viên** | Quản lý tài khoản, vai trò, môn học, lớp và ghi danh. Xét duyệt yêu cầu đăng ký sinh viên. |

## Giao diện

### Làm bài và nhận cảnh báo

Thanh đầu trang hiển thị thời gian còn lại, tình trạng kết nối và số cảnh báo. Bộ điều hướng cho biết câu đã trả lời, đang lưu hoặc lưu lỗi. Đề có thể chia trang và giới hạn số lần phát cho từng đoạn hoặc nhóm câu nghe.

![Trang làm bài TOEIC Listening với đồng hồ, điều hướng, câu hỏi có hình ảnh và audio](docs/readme-assets/exam-desktop.webp)

<details>
<summary>Xem điều hướng câu hỏi và popup cảnh báo</summary>

**Điều hướng câu hỏi.** Trạng thái lưu và tiến độ hiển thị dưới danh sách câu.

<img src="docs/readme-assets/exam-mobile.webp" alt="Chi tiết bộ điều hướng câu hỏi và chú thích trạng thái lưu đáp án" width="320">

**Cảnh báo trong lượt thi.** Popup cho biết hành vi được ghi nhận, số cảnh báo và hậu quả theo policy của đề.

![Popup cảnh báo rời cửa sổ thi, hiển thị ngưỡng và yêu cầu xác nhận](docs/readme-assets/warning.webp)

</details>

### Giám sát dành cho giảng viên

Dashboard cập nhật tình trạng lượt thi, kết nối, cảnh báo và webcam. Khi chính sách cho phép, giảng viên có thể mở Live Camera theo yêu cầu và xem ảnh bằng chứng của sự kiện được lưu.

![Dashboard giám sát với thống kê lượt thi, cảnh báo, kết nối và tab Camera trực tiếp](docs/readme-assets/teacher-dashboard.webp)

<details>
<summary>Xem bảng điều khiển quản trị</summary>

![Dashboard quản trị với lối vào quản lý tài khoản, yêu cầu đăng ký, đề thi và học vụ](docs/readme-assets/admin-dashboard.webp)

</details>

*Ảnh giao diện trích từ Báo cáo 24N12 – Nhóm 19. Khung webcam trong ảnh phòng thi đã được che.*

## Kiến trúc hệ thống

Ứng dụng đóng gói thành một WAR chạy trên Tomcat. Servlet tiếp nhận yêu cầu, Service xử lý nghiệp vụ và transaction, DAO truy cập MySQL qua JDBC. JSP dựng giao diện, còn JavaScript xử lý tương tác trong phòng thi và giám sát phía trình duyệt.

[![Sơ đồ kiến trúc logic từ trình duyệt qua Filter, Servlet, Service, DAO đến MySQL và S3](docs/readme-assets/architecture.webp)](docs/readme-assets/architecture.webp)

- **Cảnh báo theo policy** — Trình duyệt ghi nhận tín hiệu như mất focus, thoát toàn màn hình hoặc thay đổi số khuôn mặt. Máy chủ quyết định cảnh báo, điểm phạt và điều kiện buộc nộp.
- **AI và ảnh bằng chứng** — MediaPipe xử lý khung hình trên thiết bị. Hệ thống có thể lưu JPEG cho sự kiện đủ điều kiện nếu policy cho phép.
- **Camera trực tiếp** — WebSocket cập nhật Dashboard và trao đổi signaling. WebRTC truyền video giữa trình duyệt, qua Coturn khi cần relay.
- **Lưu trữ** — MySQL lưu dữ liệu nghiệp vụ và tham chiếu media. Media câu hỏi và Evidence hỗ trợ lưu vào Amazon S3 private.

<details>
<summary>Xem sơ đồ MediaPipe và WebRTC</summary>

**MediaPipe** — Từ khung hình hợp lệ đến trạng thái khuôn mặt và sự kiện đủ điều kiện.

[![Luồng MediaPipe kiểm tra frame, nhận diện số mặt và gửi sự kiện khi đủ ngưỡng](docs/readme-assets/face-detection.webp)](docs/readme-assets/face-detection.webp)

**WebRTC** — Kiểm quyền ở máy chủ, trao đổi SDP/ICE qua WSS và truyền video qua peer connection.

[![Sơ đồ tuần tự signaling WebRTC giữa giảng viên, sinh viên, Jakarta WebSocket và Coturn](docs/readme-assets/webrtc-signaling.webp)](docs/readme-assets/webrtc-signaling.webp)

</details>

## Chạy trên máy local

**Yêu cầu** — JDK 21 trở lên, Tomcat 10.1, MySQL 8.0.46 trở lên và PowerShell trên Windows. Repo có sẵn Maven Wrapper.

1. Tạo schema MySQL trống với `utf8mb4`. Áp dụng các file trong [`database/migrations/`](database/migrations) theo thứ tự số **V1 đến V16**.
2. Sao chép [`.env.example`](.env.example) thành `.env` ở thư mục gốc. Điền `DB_URL`, `DB_USER` và `DB_PASSWORD` cho schema local. Giữ `.env` ngoài Git.
3. Nếu cần tài khoản demo, build rồi chạy helper bên dưới trong terminal tương tác. Import `.local/development-accounts.sql` trước `database/seed/development_data.sql` vào schema local.

   ```powershell
   .\mvnw.cmd clean package
   java -cp target/classes scripts/SeedAccounts.java
   ```

4. Mở repo trong VS Code và nhấn **Ctrl+Shift+B**, hoặc chạy lệnh dưới đây. Nếu Tomcat nằm ngoài đường dẫn cài mặc định, đặt `CATALINA_HOME` trước khi khởi động.

   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/run-local.ps1
   ```

   Khi Tomcat sẵn sàng, mở `http://127.0.0.1:18080/online-exam/`. Dùng `Ctrl+C` trong terminal để dừng.

## Cấu trúc mã nguồn

| Đường dẫn | Nội dung |
| --- | --- |
| `src/main/java/vn/edu/onlineexam/` | Servlet, Service, DAO, bộ lọc xác thực, WebSocket và mô hình dữ liệu |
| `src/main/webapp/` | JSP, CSS, JavaScript, MediaPipe và tài nguyên giao diện |
| `database/` | Migration V1–V16, dữ liệu demo và ERD |
| `scripts/` | Chạy local, kiểm thử và công cụ vận hành AWS |
| `docs/` | Hợp đồng tính năng, kết quả kiểm thử và hướng dẫn triển khai |

## Tài liệu kỹ thuật

- [ERD và quan hệ dữ liệu](database/erd/online_exam_erd.md)
- [Phân trang và chính sách phát Audio V16](docs/exam-experience-v16.md)
- [Chính sách giám sát và cảnh báo](docs/anti-cheat-configuration.md)
- [WebSocket Dashboard](docs/dashboard-websocket-contract.md) và [WebRTC Live Camera](docs/webrtc-live-contract.md)
- [Lưu trữ media câu hỏi](docs/question-media-storage.md) và [ảnh bằng chứng](docs/evidence-s3-storage.md)
- [Runbook AWS và Admission Gate](docs/AWS-DEPLOYMENT.md)
- [Tiến độ và bằng chứng kiểm thử](docs/implementation-progress.md)
