# Webcam trong lượt thi · 7D.1

Giảng viên mở chi tiết đề nháp, chọn **Webcam cho đề này** và nhấn **Lưu cấu hình webcam**. Chọn **Tắt** để trang chuẩn bị và trang làm bài bỏ hẳn module. **Sinh viên có thể bật** cho phép bắt đầu ngay. **Bắt buộc kiểm tra trước khi bắt đầu** mở nút cấp lượt sau khi trình duyệt nhận được khung hình từ camera.

## Chính sách và tương thích

Servlet dùng cùng POST, CSRF, stamp, kiểm tra chủ sở hữu, khóa đề DRAFT và audit như các chỉnh sửa đề khác. UX.1 đọc lại vùng cấu hình và tóm tắt. Cấu hình riêng từng đề dùng đối tượng `webcam` trong `exams.policy_snapshot_json`, gồm `version=1` và `mode=OFF|OPTIONAL|REQUIRED`. Khi công bố, DAO giữ đối tượng này trong snapshot cùng chính sách chấm và giám sát. Snapshot thiếu mode mặc định OFF, kể cả khi mẫu cũ từng lưu `require_camera=1`. Cột BOOLEAN của mẫu V4 chỉ biểu diễn hai giá trị, trong khi cấu hình theo đề cần ba chế độ.

## Camera trên thiết bị của sinh viên

Trang chuẩn bị báo **Đang vào phòng thi** khi kiểm tra khung và gửi yêu cầu. Nếu khung đã cũ nhưng camera vẫn có thể phát, cú nhấn thử phát stream hiện tại và chờ một khung dùng được trong thời gian giới hạn. Fullscreen được yêu cầu trong thao tác người dùng, luồng gửi bài không chờ Promise của Fullscreen. Khi không xác nhận được phản hồi POST, trang tra cứu lượt đang mở của đúng sinh viên và đề bằng GET. Thử lại vẫn dùng điều kiện chống tạo lượt trùng hiện có. Console `[exam-start]` ghi bước bấm, kiểm tra, HTTP và điều hướng, không ghi nội dung request, thông tin phiên hoặc mã lượt.

Trang chuẩn bị giải thích mục đích trước khi sinh viên bấm bật. Module yêu cầu video và tắt audio, chờ khung hình đầu tiên, kiểm tra kích thước hình và trạng thái track trước khi xác nhận sẵn sàng. Thông báo phân biệt quyền bị từ chối, thiếu thiết bị, camera bận và trình duyệt thiếu hỗ trợ. Sinh viên có thể thử lại. Xác nhận gửi lên server là khai báo của trình duyệt. Server kiểm tra khai báo trước khi cấp lượt theo chính sách REQUIRED; nó không có khả năng xác thực độc lập thiết bị hoặc người ngồi trước camera.

Đề bắt buộc có thể khởi động lại preview khi quyền camera đã được cấp. Đề tùy chọn chờ sinh viên bấm bật. Nộp bài, hết giờ, kết thúc liên lạc do lượt đã đóng và rời trang giải phóng tài nguyên. Việc cấp quyền thuộc về từng origin của trình duyệt. Dùng localhost/loopback khi phát triển và HTTPS khi triển khai.

### Tương thích preview và AI trên điện thoại

Trang thi dùng một camera video-only. Track nguồn cho Live Camera, trạng thái preview và chuỗi khung cho AI được theo dõi riêng. Preview phát inline, tắt tiếng và dùng tiến độ callback compositor, số khung giải mã hoặc đồng hồ phát kèm kiểm tra canvas. Đề bắt buộc cần hai mẫu hợp lệ trước khi bật nút bắt đầu. Khoảng thiếu khung ngắn và preview ngoài viewport giữ trạng thái đã xác minh. Khi preview nằm trong viewport và thiếu khung liên tục 8 giây, nút bắt đầu bị khóa và ứng dụng thử phục hồi tối đa hai lần mỗi đợt. Track kết thúc làm mất readiness ngay. Track tạm mute có khoảng chờ 2 giây, nhưng cú nhấn bắt đầu vẫn kiểm tra track đang live, enabled, không mute và khung hợp lệ trong vòng 8 giây trước khi gửi. Cú nhấn gọi `play()` ngay khi cần phục hồi. Khi autoplay bị chặn hoặc track kết thúc, sinh viên có thể dùng nút phát lại hoặc thử webcam. Console `[exam-camera]` ghi trạng thái phát, kích thước và tuổi khung tại các lần đổi trạng thái, không ghi ảnh, danh tính, cookie hoặc token.

AI chỉ lấy mẫu từ khung hình mới có kích thước và nội dung dùng được. Khung gần như đen, mất khung hoặc chuyển nền ngắt chuỗi phát hiện. Khung vẫn có thời gian phát mới nhưng chứa cùng cảnh tĩnh nằm ngoài khả năng phát hiện của cơ chế này. Bình thường MediaPipe dùng CPU delegate trong Worker ở tối đa 4 FPS. Nếu thiếu Worker, OffscreenCanvas, ImageBitmap hoặc đường xử lý trong Worker lỗi, trình duyệt thử một lần cùng model và CPU delegate với canvas DOM ở tối đa 2 FPS. SDK vẫn cần WebAssembly và hỗ trợ WebGL cho đường nhập hình. Nếu cả hai đường thất bại, giao diện hiển thị AI không khả dụng và gửi trạng thái kỹ thuật theo cơ chế hiện hành.

Ở chế độ bố cục gọn, preview nằm giữa header và vùng câu hỏi, có khoảng đệm safe-area và cuộn cùng nội dung. Desktop tiếp tục dùng panel nổi kéo được. Thu gọn không dừng track, AI hay phiên Live Camera. Cấu hình giám sát, điều kiện lưu Evidence và cách xử lý cảnh báo tiếp tục theo snapshot của đề.

## Điểm tích hợp dành cho 7D.2

Module `assets/js/webcam.js` gắn vào `[data-webcam]`, phát sự kiện DOM cục bộ `webcam:ready` và `webcam:interrupted`. Consumer tương lai có thể đọc phần tử video sau sự kiện sẵn sàng. Đề xuất MediaPipe Face Detector cho Web, chạy VIDEO trên thiết bị và chỉ sử dụng số lượng detection. Hai quy tắc dự kiến là 0 khuôn mặt và hơn 1 khuôn mặt. Mỗi quy tắc cần cờ bật và ngưỡng thời gian liên tục riêng trong snapshot sau khi được duyệt. Khoảng camera gián đoạn phải ngắt bộ đếm. Rời khung hình được phản ánh bằng tình trạng 0 khuôn mặt. Chưa có mô hình, suy luận, cấu hình ngưỡng hay nhận dạng danh tính trong 7D.1. [Tài liệu MediaPipe Face Detector](https://developers.google.com/edge/mediapipe/solutions/vision/face_detector?tab=Web)

## Chạy lại trên Windows

Từ thư mục dự án với JDK và môi trường kiểm thử local đã cấu hình:

```powershell
.\mvnw.cmd clean package
$env:WEBCAM_UI_ONLY = '1'
try {
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1 -ExamUiOnly
} finally {
    Remove-Item Env:WEBCAM_UI_ONLY
}
```

Bộ thử dùng MySQL cô lập và Edge headless có thiết bị video giả lập. Kiểm tra vật lý riêng bằng cách đóng các ứng dụng đang chiếm camera, bật webcam ở trang chuẩn bị, bắt đầu lượt, rút thiết bị rồi nối lại và nộp bài. Kiểm tra đèn camera đã tắt sau khi rời trang.
## 7D.2 · Phát hiện số lượng khuôn mặt

Giảng viên mở **Chi tiết đề → Webcam cho đề này**, chọn chế độ camera, bật từng quy tắc và lưu. Hai quy tắc mặc định tắt. Ngưỡng mặc định là 5 giây cho không có khuôn mặt và 3 giây cho nhiều khuôn mặt. Server nhận số nguyên từ 1 đến 120 giây. Chỉ giảng viên sở hữu đề nháp được lưu qua transaction UX.1 có CSRF, stamp và audit. Snapshot webcam phiên bản 2 chứa mode, hai cờ và hai ngưỡng. Đề đã công bố dùng snapshot. Snapshot cũ thiếu quy tắc tiếp tục chạy theo 7D.1.

Trang làm bài chỉ khởi động AI sau khi nhận khung hình camera và có ít nhất một quy tắc bật. Worker chạy BlazeFace short-range float16 v1, CPU delegate, ngưỡng detection 0,5. Worker lấy WASM và model cùng origin, giữ tối đa một khung đang xử lý và chỉ trả số khuôn mặt cùng thời gian xử lý. Tần suất lấy mẫu tối đa 4 FPS. Khung có cùng thời gian phát bị bỏ qua. Khoảng hở quá 1 giây ngắt chuỗi quan sát; kết quả đến muộn hơn 1 giây bị bỏ. Không thể phân biệt một cảnh thật đứng yên với camera phát lại nội dung tĩnh có timestamp mới.

Module phát DOM event cục bộ `face:state` trên phần tử webcam với `detail.version=1` và `detail.state` là `NO_FACE`, `MULTIPLE_FACES` hoặc `NORMAL`. Mỗi trạng thái đã xác nhận chỉ phát một lần cho tới khi trạng thái khác được xác nhận hoặc chuỗi quan sát bị reset. Mất stream dừng worker. Thiếu WASM, model, WebGL hoặc hiệu năng không đủ đều là tình trạng kỹ thuật. Dữ liệu này không có endpoint, không vào lịch sử xử lý vi phạm, chấm điểm hoặc forced submission.

### Tài nguyên và dữ liệu thử

- SDK `@mediapipe/tasks-vision@0.10.22-rc.20250304`, bản CommonJS được đổi tên thành `vision_bundle.js` để Tomcat trả MIME JavaScript. Hai biến thể WASM và bản quyền Apache-2.0 nằm tại `assets/vendor/mediapipe/`. [Gói SDK đã cố định](https://registry.npmjs.org/@mediapipe/tasks-vision/-/tasks-vision-0.10.22-rc.20250304.tgz)
- Model Google BlazeFace short-range float16 v1, SHA-256 `b4578f35940bf5a1a655214a1cce5cab13eba73c1297cd78e1a04c2380b0152f`. Model card ghi Apache-2.0. [Model card](https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20%28Short%20Range%29.pdf)
- Ảnh NASA public domain trong `scripts/fixtures/astronaut.png` lấy từ scikit-image v0.24.0. Bộ thử cắt, ghép đôi, giảm sáng và che một phần ảnh trong bộ nhớ Edge. Ảnh nằm ngoài WAR. [Nguồn và quyền sử dụng](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.astronaut)

Chạy lại bằng lệnh kiểm thử webcam 7D.1 ở trên. Các biến thể của cùng một bức ảnh chỉ kiểm tra đường xử lý và không thể dùng để ước lượng độ chính xác trên sinh viên.

## 7D.3 · Sự kiện webcam của lượt thi

Trang làm bài gửi metadata qua hàng đợi browser-proctoring và POST student/proctoring/events. NO_FACE và MULTIPLE_FACES dùng thời gian bất thường liên tục trong snapshot 7D.2. NORMAL chỉ kết thúc chuỗi nhận diện cục bộ. CAMERA_READY cũng biểu thị khôi phục; CAMERA_OFF biểu thị chưa bật hoặc đã chủ động tắt; CAMERA_INTERRUPTED và AI_UNAVAILABLE là thông tin kỹ thuật. Giới hạn hàng đợi và chính sách bỏ sự kiện khi rời trang của 7A áp dụng cả cho webcam.

Hai tín hiệu AI đủ ngưỡng hiển thị popup nhắc nhở màu hổ phách với hướng điều chỉnh camera. Xác nhận nhắc nhở chỉ có tác dụng trên giao diện. Việc gửi sự kiện và lưu ảnh tuân theo cơ chế hiện có. Popup đỏ chính thức và kết thúc lượt thi có ưu tiên cao hơn. Xem [ma trận cảnh báo](anti-cheat-warning-audit.md).

Mỗi bản tin mới có UUID. Retry dùng lại UUID. Máy chủ kiểm tra phiên, chủ lượt, thời hạn, trạng thái và snapshot trước khi thêm bản ghi mới với source BROWSER, severity INFO. Server không thể xác minh số khuôn mặt hay thời gian quan sát từ một báo cáo client. Giảng viên dùng Violation Review và quyết định FALSE_POSITIVE để bác bỏ nghi vấn. Các mã webcam không tham gia tạo proctoring_warnings hoặc chấm điểm.

## 7D.3B · Lưu ảnh bằng chứng khi có tín hiệu AI

Tính năng lưu ảnh bằng chứng là **tùy chọn và mặc định tắt** (`$.webcam.photo = 0` trong `exams.policy_snapshot_json`). Chỉ giảng viên sở hữu đề ở trạng thái `DRAFT` mới được bật/tắt cùng cấu hình webcam (chỉ bật được khi `mode` khác `OFF` và có ít nhất một quy tắc `no_face` hoặc `many_faces`); giá trị được đóng băng khi công bố đề. Các snapshot cũ chưa có `$.webcam.photo` mặc định tắt.

Trang chuẩn bị (`attempt/start.jsp`) và trang làm bài (`attempt/take.jsp` qua `attempt/webcam.jspf`) thông báo rõ việc chụp ảnh JPEG, giới hạn và thời hạn lưu 7 ngày trước khi bật camera. Trình duyệt (`assets/js/browser-proctoring.js`) chụp một khung JPEG tối đa 640×480, chất lượng 0,75 khi `NO_FACE` hoặc `MULTIPLE_FACES` đạt ngưỡng liên tục. Khung hình được gửi cùng `POST /student/proctoring/events` qua `photoExpected=1` và `photoJpeg` mã hóa Base64 dành cho URL, kèm header `X-Exam-Evidence: 1`. Giới hạn 1 KiB giữ nguyên cho heartbeat và sự kiện thường. Request chứa ảnh chịu giới hạn riêng theo kích thước JPEG tối đa 200 KiB và phần mã hóa. Giá trị rỗng biểu thị lỗi chụp. Khi chính sự kiện này kích hoạt buộc nộp, máy chủ hoàn tất tiếp nhận ảnh từ cùng request nếu phiên, quyền cửa sổ, policy và hạn mức còn hợp lệ. Việc xử lý ảnh diễn ra sau khi sự kiện và kết quả chấm đã commit. Tệp lỗi không cản trở buộc nộp. Endpoint tải JPEG riêng vẫn phục vụ client cũ khi lượt thi đang hoạt động.

### Xác thực, hạn mức và lưu trữ phía server

- **Phân quyền, CSRF và khóa lượt:** `AuthenticationFilter` kiểm tra header `X-CSRF-Token` cho `/student/proctoring/evidence`. `EvidenceService.upload` xác minh phiên/vai trò `STUDENT` trên DB, khóa hàng lượt thi (`FOR UPDATE OF a FOR SHARE OF e`), kiểm tra trạng thái `IN_PROGRESS`, còn hạn, `photo=1`, chế độ camera và quy tắc tương ứng, đồng thời đối chiếu sự kiện `NO_FACE`/`MULTIPLE_FACES` (`source=BROWSER`) thuộc đúng lượt.
- **Kiểm tra nội dung và làm sạch ảnh:** từ chối sai `Content-Type` (`415`), quá `200 KiB` (`413`), không phải JPEG hợp lệ hoặc kích thước vượt `1280×1280` / `1280×720` pixel (`400`); server giải mã bằng `ImageIO`, vẽ lại sang `BufferedImage.TYPE_INT_RGB` để loại bỏ EXIF/metadata rồi mã hóa lại JPEG và kiểm tra lại giới hạn `200 KiB`.
- **Hạn mức và chống trùng:** khóa trên hàng `exam_attempts` tuần tự hóa các yêu cầu tải ảnh đồng thời của cùng lượt thi: tối đa **1 ảnh/sự kiện** (retry cùng `key` trả `204` idempotent), **1 ảnh/phút/lượt** và **30 ảnh/lượt** (tính cả ảnh đã hết hạn/đã xóa trong `proctoring_evidence`, vượt ngưỡng trả `429` kèm `Retry-After: 60`).
- **Lưu trữ ngoài webroot và an toàn rollback:** mặc định lưu tại `<catalina.base>/private/online-exam-evidence` (có thể cấu hình qua biến môi trường `ONLINE_EXAM_EVIDENCE_DIR`; `EvidenceServlet.init` từ chối mọi đường dẫn nằm trong webroot). Tên tệp sinh phía server dạng `<eventId>-<uuid>.jpg`, chặn path traversal và symlink (`NOFOLLOW_LINKS`). Metadata (`storage_key`, `size_bytes`, `sha256`, `captured_at`, `expires_at = captured_at + 7 ngày`) lưu vào bảng `proctoring_evidence` (schema V6). Sau kiểm tra quyền và hạn mức ban đầu, service trả connection trước khi giải mã, mã hóa lại và đồng bộ file riêng tư xuống đĩa. Transaction ghi kiểm tra lại quyền, trạng thái lượt, deadline, policy, event và quota dưới khóa trước khi công bố metadata. Nếu retry trùng hoặc ghi thất bại, service kiểm tra tham chiếu đã commit trước khi xóa file riêng của request. Khi DB hoặc filesystem chưa truy cập được, lượt dọn file mồ côi sẽ thử lại.
- **Đọc ảnh có kiểm soát:** `GET /teacher/proctoring/evidence` và `/admin/proctoring/evidence` chạy trên Read Pool, kiểm tra phiên/vai trò và quyền sở hữu đề (`ViolationReviewDao.attemptForReview`), từ chối ảnh đã hết hạn hoặc đã xóa (`404`), trả `Content-Type: image/jpeg`, `Content-Disposition: inline`, `Cache-Control: private, no-store` và `X-Content-Type-Options: nosniff`. Giảng viên có liên kết xem ảnh trong Dashboard và trang xem xét khi bản ghi ảnh còn hiệu lực.
- **Tự động xóa sau 7 ngày và retry lỗi xóa:** scheduler đọc bản ghi hết hạn, kiểm tra tham chiếu còn hiệu lực, xóa khỏi storage ngoài JDBC rồi cập nhật `deleted_at` có điều kiện. Hỗ trợ LOCAL và S3 trong [hợp đồng Evidence Storage](evidence-s3-storage.md).

*Đề xuất schema tương lai (chưa tạo migration):* cân nhắc bổ sung `UNIQUE (event_id)` trên `proctoring_evidence` ở mức DDL để bổ trợ lớp bảo vệ thứ hai bên cạnh khóa `exam_attempts FOR UPDATE` hiện tại.

Đợt sửa 02/12/2026 xác nhận DEV có hai sự kiện AI kích hoạt buộc nộp với trạng thái chờ ảnh nhưng chưa có bản ghi JPEG. Đã đối chiếu đủ 11 tệp của các bản ghi còn hạn. Nghiệm thu trên MySQL cô lập và Edge xác nhận AI kích hoạt buộc nộp, ảnh được lưu và giải mã từ liên kết Dashboard. Ảnh sai định dạng vẫn giữ nguyên kết quả cảnh báo và buộc nộp. Gửi lại cùng khóa không tạo thêm cảnh báo. Log `target/forced-evidence-final.log`.

Khi công bố metadata, upload khóa hàng sự kiện rồi xác nhận JPEG vẫn tồn tại. Nhánh dọn sau lỗi và bộ quét file mồ côi lấy cùng khóa trước khi kiểm tra tham chiếu và xóa. Nếu bộ quét đã xóa file tạm quá một giờ, upload thất bại và metadata không được tạo. Nếu upload đã bắt đầu công bố, bộ quét chờ transaction kết thúc trước khi quyết định. Giải mã, mã hóa và `FileChannel.force` vẫn chạy ngoài transaction.

## 7D.4 · Webcam Validation — PARTIAL

[Biên bản kiểm thử webcam](webcam-validation-7d4.md) ghi kết quả Edge với MediaPipe thật, tải JPEG đồng thời và giới hạn của mẫu thử. Dashboard vượt mục tiêu p95 khi 100 sinh viên cùng đề. Kiểm thử camera vật lý còn chờ thực hiện.

## 7D.5A · Xem camera theo yêu cầu

Sau khi công bố đề, quyền xem trực tiếp lấy từ snapshot webcam. Trang làm bài tái sử dụng video track của preview; khi có giảng viên hợp lệ yêu cầu xem, trình duyệt chỉ gửi clone của track này. Luồng AI và hạn mức ảnh 7D.3 tiếp tục độc lập. [Contract WebRTC](webrtc-live-contract.md)

## Preview nổi trên trang làm bài

Với đề OPTIONAL hoặc REQUIRED, cùng phần tử video và trạng thái hiển thị trong panel cố định: mặc định đặt ở góc dưới bên trái cùng cột với Question Navigator trên desktop và góc dưới bên phải dạng gọn trên màn hình hẹp. Kéo tiêu đề bằng chuột hoặc cảm ứng để đổi vị trí ngang và neo ở mép trên hoặc dưới. Panel không làm giảm chiều cao vùng cuộn chính `100dvh`; khoảng đệm tránh chồng lấp chỉ áp dụng cho danh sách câu hỏi khi panel giao nhau theo chiều ngang với cột câu hỏi, và giới hạn chiều cao `.q-nav` của sidebar khi panel nằm cùng cột trái. Warning Popup dùng lớp modal cao hơn. Thu gọn chỉ ẩn hình ảnh về mặt trình bày, vẫn giữ camera, AI và kết nối xem trực tiếp đang hoạt động. Trạng thái camera và tín hiệu AI hiển thị dạng chip gọn; tín hiệu nhận diện không phải cảnh báo chính thức. Đề REQUIRED giữ nút thử lại khi gặp sự cố và không hiện nút tắt camera trong lượt thi. Preflight giữ giao diện kiểm tra camera riêng. Đề OFF không render panel.

Camera, AI và chỉ báo giảng viên quan sát hiển thị trong panel webcam. [Contract trang thi và cảnh báo](anti-cheat-configuration.md#focus-mode-và-cảnh-báo-trong-trang-thi)

Preview phân biệt chờ trình duyệt cấp quyền với đã có quyền nhưng đang chờ khung hình. Một yêu cầu quyền đang chờ chỉ hiện hướng dẫn thêm. Sau khi có track, tối đa 10 giây để nhận khung hình đầu tiên. Chỉ báo sẵn sàng yêu cầu track còn sống và video có kích thước đã giải mã. Hết hạn chờ khung hình giải phóng track và trạng thái chờ quyền, rồi bật lại nút thử. Thu gọn và đổi vị trí giữ nguyên luồng camera.
