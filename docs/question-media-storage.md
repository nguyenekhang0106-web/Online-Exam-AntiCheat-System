# Lưu ảnh và âm thanh câu hỏi

Giảng viên tải PNG/JPEG tối đa 5 MiB và MP3/WAV tối đa 20 MiB. Multipart tối đa 30 MiB, gồm các trường form và overhead. Giao diện ghi MB và dùng 1 MB = 1.048.576 byte. Tệp quá dung lượng được chặn trên form và trả HTTP 413 nếu gửi trực tiếp. Backend kiểm tra định dạng từ nội dung và lưu tên, MIME, kích thước, SHA-256 cùng khóa tham chiếu trong `question_attachments`. V3 đã có các cột cần thiết. V4/V5 vẫn gắn đề và lượt thi vào phiên bản câu hỏi, nên không cần V13.

| Chế độ ghi | Khóa trong MySQL | Nơi lưu nội dung |
|---|---|---|
| `LOCAL` (mặc định) | `question-media/<UUID>` | `CATALINA_BASE/private/question-media` |
| `S3` | `question-media/s3/questions/<UUID>` | Object riêng tư `questions/<UUID>` trong bucket cấu hình, SSE-S3 |

Chế độ chọn nơi ghi mới. Backend đọc theo namespace của khóa, nên chế độ LOCAL vẫn đọc được object S3 nếu giữ cấu hình và quyền truy cập bucket. Khi đổi máy Tomcat cần mang theo thư mục file LOCAL. Giữ cùng bucket S3 nếu còn các khóa S3 trong database. Sửa nháp tạo phiên bản mới, chỉ tái sử dụng khóa của phần đính kèm không thay thế. Các phiên bản cũ, đề đã công bố và lịch sử lưu nguyên khóa của chúng.

## Quyền và vòng đời

- Luồng ghi kiểm tra CSRF, phiên, vai trò, chủ sở hữu và stamp trước khi upload. Upload thực hiện ngoài JDBC. Một giao dịch mới kiểm tra lại toàn bộ điều kiện rồi ghi question version, tùy chọn, metadata và audit.
- Nếu việc lưu thất bại, backend kiểm tra lại khóa trên DB chính trước khi dọn object do request tạo. Nếu không xác định được kết quả commit hoặc xóa thất bại, giữ object và ghi khóa cần đối soát. Không quét hoặc tự dọn object dựa trên tuổi. Với crash hoặc timeout có kết quả không chắc chắn, đối chiếu khóa trong log/kiểm kê vận hành với **mọi** dòng `question_attachments` trên DB chính. Chỉ xóa khóa chưa từng được tham chiếu, sau khi xác nhận request đã kết thúc. IAM ứng dụng không cần `ListBucket`.
- Endpoint media vẫn kiểm tra quyền ở từng lần yêu cầu. Giảng viên chỉ lấy media của phiên bản hiện hành thuộc ngân hàng mình sở hữu. Sinh viên chỉ lấy tệp thuộc phiên bản đã giao trong lượt hợp lệ và còn hạn. Lượt kết thúc giữ tham chiếu lịch sử nhưng không cấp URL mới.
- Với S3, endpoint trả HTTP 307 không cache đến Presigned GET URL. Thời hạn tối đa 120 giây, cắt ngắn theo deadline lượt thi nếu áp dụng. Trình duyệt tải trực tiếp từ S3 và có thể gửi Range. Giao diện giữ URL nội bộ để xin chữ ký mới khi cần, gồm thử lại lỗi tải và làm mới audio khi phát/tua sau một khoảng chờ. Presigned URL là bearer trong thời hạn còn lại, nên URL đã cấp có thể vẫn dùng được một lúc sau khi thu hồi phiên. Server không lưu URL ký vào DB hoặc ghi nó vào log.
- S3 lỗi trả lỗi có thể thử lại và không ghi xuống LOCAL. Các trang media hiện chỉ áp CSP giới hạn frame khi thi. Không cần thêm quyền CSP để tải ảnh/audio hiện tại. Nếu thêm CSP tại proxy, cấp riêng origin S3 của bucket cho `img-src` và `media-src` trên các trang có câu hỏi.
- Tomcat spool multipart ra đĩa. Backend sao chép tệp hợp lệ sang file tạm riêng bằng bộ đệm 64 KiB để tính SHA-256, kiểm tra định dạng và ghi LOCAL/S3 ngoài JDBC. File tạm được dọn khi request kết thúc. Tải theo Range từ LOCAL cũng dùng bộ đệm cố định. Thư mục tạm cần đủ chỗ cho multipart và bản sao đang xử lý.
- Giao diện hiển thị trạng thái tải lên và chờ tối đa 120 giây cho POST có tệp. S3 PUT trên 5 MiB có ngân sách 45 giây/lần thử và 60 giây tổng cộng. Nếu trình duyệt mất phản hồi, luồng đối chiếu chỉ gửi GET. URL đọc S3 vẫn có TTL tối đa 120 giây.

## Xác nhận kết quả lưu câu hỏi

Form tạo và sửa câu hỏi có `saveKey` riêng. Audit tạo/sửa lưu mã này trong `detail_json` cùng transaction với phiên bản và metadata. Trong bước ghi sau khi upload, server khóa tác giả rồi kiểm tra lại mã. Request cùng mã đã commit trả kết quả cũ. Request tới sau có thể đã upload tệp riêng và chỉ dọn những tệp mới chưa được tham chiếu.

Partial POST thành công trả HTTP 204, không có body. Khi tạo câu hỏi, `X-CRUD-Location` chỉ trang chi tiết, nơi hiển thị “Đã lưu thay đổi.” Sau timeout, lỗi mạng hoặc mất xác nhận commit, trình duyệt chỉ dùng `GET /teacher/questions/save-result?saveKey=…` để đối chiếu. Endpoint kiểm tra phiên, vai trò, chủ ngân hàng và người thực hiện lần lưu. HTTP 204 kèm `X-CRUD-Location` xác nhận đã commit. HTTP 404 cho biết chưa tìm thấy kết quả lúc kiểm tra. Trình duyệt vẫn giữ form và cho phép kiểm tra lại khi hết số lần tự kiểm tra. Validation và rollback đã xác định trả lỗi trên form.

## Local và EC2

- Local đặt `QUESTION_MEDIA_STORAGE=S3`, `AWS_REGION=ap-southeast-1`, `AWS_S3_BUCKET=dut-online-exam-media`. Task Ctrl+Shift+B gọi `scripts/run-local.ps1`, nạp các biến AWS từ `.env` riêng và ưu tiên các biến đã có trong tiến trình. Giữ kín `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` và `AWS_SESSION_TOKEN` nếu dùng thông tin xác thực tạm thời.
- EC2 gắn IAM Role qua instance profile, giới hạn `s3:PutObject`, `s3:GetObject` và `s3:DeleteObject` vào `arn:aws:s3:::dut-online-exam-media/questions/*`. Bỏ các key tĩnh khỏi môi trường của Tomcat. AWS SDK 2.x dùng `DefaultCredentialsProvider` để nhận và làm mới thông tin xác thực của role. Giữ bucket private, Block Public Access và SSE-S3. [AWS SDK default credentials chain](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-chain.html) · [AWS presigned URLs](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/examples-s3-presign.html)
- Nghiệm thu AWS thật chỉ dùng DB scratch và `questions/_validation/<UUID>/`. Runner truy xuất các khóa fixture đã tạo, kiểm tra prefix rồi xóa từng khóa. Không cần đổi IAM hoặc public bucket.
