# My Profile & Account UI

Các route `/admin/profile`, `/teacher/profile` và `/student/profile` dùng vai trò theo route và tài khoản từ `AuthenticationFilter`. Sidebar và nút Tài khoản trên topbar dẫn đến hồ sơ của vai trò hiện tại. Mã người dùng, vai trò, email đăng nhập và dữ liệu học vụ chỉ đọc. Ứng dụng tra tài khoản đăng nhập theo email. Đổi tên hiển thị không đổi định danh đăng nhập.

## Lưu hồ sơ và ảnh đại diện

- Người dùng tự cập nhật họ tên, số điện thoại và URL ảnh đại diện hoặc gỡ ảnh đã lưu. POST yêu cầu CSRF, chỉ nhận các trường theo thao tác và lấy ID tài khoản từ phiên. Nếu `updated_at` đã thay đổi, yêu cầu dùng phiên bản cũ nhận HTTP 409 và cần tải lại trước khi lưu.
- Avatar tùy chọn nhận URL HTTPS được kiểm tra cú pháp. Trình duyệt tải ảnh trực tiếp với `no-referrer`. Server kiểm tra và lưu chuỗi URL. Trang hồ sơ giới hạn nguồn script theo CSP và dùng chữ viết tắt khi thiếu ảnh, ảnh lỗi hoặc URL đã lưu không còn hợp lệ.
- Sau khi lưu bằng AJAX, trang tải lại vùng hồ sơ và cập nhật tên/ảnh trên sidebar. Các trang xác thực tiếp theo đọc hồ sơ mới qua `AuthenticationService`. Các phiên hợp lệ khác thấy thông tin mới ở request tiếp theo.

## Đổi mật khẩu

- Yêu cầu mật khẩu hiện tại, mật khẩu mới khác mật khẩu hiện tại, dài 12–1024 ký tự và nhập lại khớp. Có giới hạn số lần thử sai theo tài khoản trong JVM.
- Cập nhật hash, thu hồi các phiên khác và ghi audit trong cùng giao dịch. Phiên thực hiện đổi mật khẩu tiếp tục hoạt động. Lần truy cập route bảo vệ bằng phiên đã thu hồi chuyển về đăng nhập. Đăng nhập lại dùng email cũ và mật khẩu mới.

## Chạy nghiệm thu

Đặt `JAVA_HOME` cho JDK 21 trở lên. Từ gốc repo, build WAR và chạy `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-profile.ps1`. Runner dùng MySQL scratch ở `127.0.0.1:13367`, Tomcat scratch ở `127.0.0.1:18089`, Edge headless với hồ sơ riêng và máy chủ ảnh HTTPS loopback. Runner đọc V1–V11 để khởi tạo schema scratch, xác minh datadir, tạo tài khoản JDBC chỉ có quyền trên schema đó và khởi động lại Tomcat trên cùng schema để kiểm tra persistence. Ảnh chụp được lưu tại `target/screenshots-profile`.
