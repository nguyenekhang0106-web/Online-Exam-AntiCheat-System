# My Profile & Account UI

Các route `/admin/profile`, `/teacher/profile` và `/student/profile` dùng vai trò theo route và tài khoản từ `AuthenticationFilter`. Sidebar và nút Tài khoản trên topbar dẫn đến hồ sơ của vai trò hiện tại. Mã người dùng, vai trò, email đăng nhập và dữ liệu học vụ chỉ đọc. Ứng dụng tra tài khoản đăng nhập theo email. Đổi tên hiển thị không đổi định danh đăng nhập.

## Lưu hồ sơ và ảnh đại diện

- Người dùng tự cập nhật họ tên, số điện thoại và URL ảnh đại diện hoặc gỡ ảnh đã lưu. POST yêu cầu CSRF, chỉ nhận các trường theo thao tác và lấy ID tài khoản từ phiên. Nếu `updated_at` đã thay đổi, yêu cầu dùng phiên bản cũ nhận HTTP 409 và cần tải lại trước khi lưu.
- Avatar tùy chọn nhận URL HTTPS dài tối đa 500 ký tự sau chuẩn hóa. Ô nhập giữ nguyên chuỗi đã dán để có thể báo lỗi vượt giới hạn. Server kiểm tra cú pháp, còn trình duyệt tải ảnh trực tiếp với `no-referrer`. Thông báo lưu thành công chỉ xác nhận URL đã được ghi. Xem trước xác nhận ảnh tải được. Nếu URL tạm hết hạn hoặc máy chủ ảnh từ chối, giao diện dùng chữ viết tắt. CSP giữ nguyên.
- Sau khi lưu bằng AJAX, trang cập nhật tên/ảnh tại hồ sơ, sidebar và nút tài khoản trên topbar. Các trang xác thực tiếp theo đọc hồ sơ mới qua `AuthenticationService`. Các phiên hợp lệ khác thấy thông tin mới ở request tiếp theo.

## Tải ảnh từ thiết bị

- Cả ba vai trò dùng `POST /{role}/profile/avatar` với CSRF và phiên bản hồ sơ. Server xác định chủ sở hữu từ phiên. JPG/PNG được kiểm tra nội dung, giới hạn 5 MiB và 20 megapixel trước khi giải mã có lấy mẫu. Ảnh được xoay theo EXIF, cắt giữa và mã hóa lại JPEG 512 × 512 (tối đa 512 KiB) mà không sao chép metadata. JDK của dự án chưa có bộ giải mã WebP.
- V15 đã có `users.avatar_url`. Ảnh tải lên dùng tham chiếu nội bộ `avatar:avatars/{dev|prod}/{userId}/{uuid}.jpg`. Trình duyệt đọc ảnh từ ứng dụng qua GET cùng origin, kiểm tra phiên, vai trò, người dùng và phiên bản ảnh đang được dùng. Phản hồi có `private, no-store`. Ảnh lỗi chuyển về chữ viết tắt.
- Storage được gọi ngoài transaction. Sau PUT, server kiểm tra lại phiên và khóa bản ghi người dùng trước khi thay tham chiếu. Chỉ xóa ảnh cũ của người dùng sau commit. Nếu lỗi khi xác nhận commit, server đọc lại bản ghi từ DB ghi trước khi dọn ảnh mới. Khi chưa thể đối soát, server log key trong thông báo `Avatar cleanup needs reconciliation`. Khi dọn thủ công, xác minh DB không còn tham chiếu đúng key đó và chỉ xóa object thuộc prefix avatar của đúng môi trường và tài khoản.
- `AVATAR_STORAGE=OFF` ẩn tải ảnh. Để thử với storage local, đặt `AVATAR_STORAGE=LOCAL` và `AVATAR_STORAGE_ENV=dev`. Để dùng AWS, đặt `AVATAR_STORAGE=S3` cùng `AVATAR_STORAGE_ENV=dev` hoặc `prod`, dùng `AWS_REGION` và `AWS_S3_BUCKET` hiện có. AWS SDK dùng chuỗi credentials mặc định, gồm IAM Role trên EC2. Bucket private, PUT dùng SSE-S3 và ghi có điều kiện theo key UUID.
- Trước khi bật trên EC2, cấp cho `OnlineExamEC2Role` đúng `s3:PutObject`, `s3:GetObject`, `s3:DeleteObject` tại `arn:aws:s3:::dut-online-exam-media/avatars/prod/*`. DEV chỉ cần các quyền tương ứng tại `avatars/dev/*` nếu dùng S3. Giữ quyền questions/evidence hiện có. Nghiệm thu PUT/GET/DELETE trên ảnh thử trước khi deploy. Nếu rollback về WAR đời cũ, tham chiếu ảnh vẫn nằm trong DB và UI cũ sẽ dùng chữ viết tắt cho các ảnh đã tải.

## Đổi mật khẩu

- Yêu cầu mật khẩu hiện tại, mật khẩu mới khác mật khẩu hiện tại, dài 12–1024 ký tự và nhập lại khớp. Có giới hạn số lần thử sai theo tài khoản trong JVM.
- Cập nhật hash, thu hồi các phiên khác và ghi audit trong cùng giao dịch. Phiên thực hiện đổi mật khẩu tiếp tục hoạt động. Lần truy cập route bảo vệ bằng phiên đã thu hồi chuyển về đăng nhập. Đăng nhập lại dùng email cũ và mật khẩu mới.

## Chạy nghiệm thu

Đặt `JAVA_HOME` cho JDK 21 trở lên. Từ gốc repo, build WAR và chạy `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-profile.ps1`. Runner dùng MySQL scratch ở `127.0.0.1:13367`, Tomcat scratch ở `127.0.0.1:18089`, Edge headless với hồ sơ riêng và máy chủ ảnh HTTPS loopback. Runner đọc V1–V11 để khởi tạo schema scratch, xác minh datadir, tạo tài khoản JDBC chỉ có quyền trên schema đó và khởi động lại Tomcat trên cùng schema để kiểm tra persistence. Ảnh chụp được lưu tại `target/screenshots-profile`.

Ngày 03/12/2026, bản avatar đã PASS build, regression Profile/Account Lifecycle và Edge 390/1280 px với MySQL V15 cô lập và backend avatar LOCAL. Nhật ký ở `target/avatar-final-check.log`, `target/avatar-image-test.log` và `target/avatar-profile-regression.log`.

Cùng ngày, sau khi được cấp policy `OnlineExamAvatarProdPolicy`, EC2 dùng `OnlineExamEC2Role` qua IMDSv2 để PUT, GET và DELETE hai JPEG thử dưới `avatars/prod/_validation/`. Hai bản tải về khớp SHA-256, đều dùng SSE-S3 và trả 403 khi đọc không xác thực. Role chỉ có quyền đối tượng theo prefix nên kiểm tra cấu hình Block Public Access cấp bucket qua API bị từ chối. Hai đối tượng kiểm thử đã được xóa và kiểm tra không còn đọc được.

Deploy Production qua SSM hoàn tất lúc 20:16:24 (UTC+7), WAR SHA-256 `4B0CEBD9534793BDDAB92243FA57A977CE258A07FC8071782094270248B55FD8`. Backup trước deploy ở `/var/backups/online-exam/20261203T131616Z-f51e067b129543e8a469aca6c6ad20d3/` có manifest đã xác minh. HTTPS 200, V15 và Admission Gate mở. Edge trên tài khoản TEACHER nghiệm thu xác nhận upload, thay ảnh, reload, đồng bộ ảnh và gỡ fixture về trạng thái ban đầu. Hai đề TOEIC 17 và 18 vẫn PUBLISHED.
