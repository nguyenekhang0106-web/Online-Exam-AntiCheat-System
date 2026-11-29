# Webcam trong lượt thi · 7D.1

Giảng viên mở chi tiết đề nháp, chọn **Webcam cho đề này** và nhấn **Lưu cấu hình webcam**. Chọn **Tắt** để trang chuẩn bị và trang làm bài bỏ hẳn module. **Sinh viên có thể bật** cho phép bắt đầu ngay. **Bắt buộc kiểm tra trước khi bắt đầu** mở nút cấp lượt sau khi trình duyệt nhận được khung hình từ camera.

## Chính sách và tương thích

Servlet dùng cùng POST, CSRF, stamp, kiểm tra chủ sở hữu, khóa đề DRAFT và audit như các chỉnh sửa đề khác. UX.1 đọc lại vùng cấu hình và tóm tắt. Cấu hình riêng từng đề dùng đối tượng `webcam` trong `exams.policy_snapshot_json`, gồm `version=1` và `mode=OFF|OPTIONAL|REQUIRED`. Khi công bố, DAO giữ đối tượng này trong snapshot cùng chính sách chấm và giám sát. Snapshot thiếu mode mặc định OFF, kể cả khi mẫu cũ từng lưu `require_camera=1`. Cột BOOLEAN của mẫu V4 chỉ biểu diễn hai giá trị, trong khi cấu hình theo đề cần ba chế độ.

## Camera trên thiết bị của sinh viên

Trang chuẩn bị giải thích mục đích trước khi sinh viên bấm bật. Module yêu cầu video và tắt audio, chờ khung hình đầu tiên, kiểm tra kích thước hình và trạng thái track trước khi xác nhận sẵn sàng. Thông báo phân biệt quyền bị từ chối, thiếu thiết bị, camera bận và trình duyệt thiếu hỗ trợ. Sinh viên có thể thử lại. Xác nhận gửi lên server là khai báo của trình duyệt. Server kiểm tra khai báo trước khi cấp lượt theo chính sách REQUIRED; nó không có khả năng xác thực độc lập thiết bị hoặc người ngồi trước camera.

Trang làm bài hiển thị preview trong luồng bố cục. Đề bắt buộc có thể khởi động lại preview khi quyền camera đã được cấp. Đề tùy chọn chờ sinh viên bấm bật. Track kết thúc hoặc bị mute sẽ dừng stream và cung cấp nút thử lại. Nộp bài, hết giờ, kết thúc liên lạc do lượt đã đóng và rời trang giải phóng tài nguyên. Không gửi hình ảnh, âm thanh, bằng chứng hay tín hiệu xử phạt. Việc cấp quyền thuộc về từng origin của trình duyệt. Dùng localhost/loopback khi phát triển và HTTPS khi triển khai.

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
