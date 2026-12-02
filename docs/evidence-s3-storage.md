# Proctoring Evidence trên S3

Ứng dụng nhận JPEG từ luồng AI hiện có. Máy chủ xác thực phiên, lượt thi, quyền cửa sổ, policy, sự kiện và hạn mức trước khi nhận ảnh. Sau khi đóng JDBC, máy chủ làm sạch ảnh, tính SHA-256 và ghi vào nơi lưu trữ riêng. Một transaction ngắn kiểm tra lại điều kiện và công bố metadata. Việc xử lý ảnh sau cảnh báo buộc nộp vẫn sử dụng đúng sự kiện kích hoạt từ request đã nhận. Điểm và trạng thái nộp bài đã commit trước bước lưu JPEG.

Tên file cũ tiếp tục chỉ đến ổ đĩa LOCAL. Tên mới khi viết lên S3 có dạng `evidence/dev/<event-id>-<uuid>.jpg` hoặc `evidence/prod/<event-id>-<uuid>.jpg`. MySQL lưu khóa và metadata hiện có. Endpoint xem ảnh kiểm tra quyền sở hữu, phiên, lượt, sự kiện và hạn dùng, đóng JDBC, tải JPEG tối đa 200 KiB về server rồi đối chiếu kích thước và SHA-256 trước khi trả ảnh với `private, no-store`. Bucket private và URL S3 chỉ dùng nội bộ.

Một S3 client riêng dùng suốt vòng đời Tomcat và tái sử dụng AWS SDK, cấu hình bucket/region hiện có cùng `DefaultCredentialsProvider`. Có tối đa một lần thử lại, 1,6 giây cho một lần thử và 4 giây cho một thao tác. PUT dùng SSE-S3 và SHA-256. [AWS SDK Java credentials](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-chain.html) · [Timeouts](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/timeouts.html) · [S3 checksums](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/s3-checksums.html)

Scheduler giữ hạn lưu 7 ngày. DELETE được thực hiện ngoài JDBC sau khi kiểm tra khóa ảnh, hạn dùng, prefix và tham chiếu còn hiệu lực. Lỗi xóa để lại metadata chưa xóa để thử lại. Thư mục riêng `pending-s3-dev` hoặc `pending-s3-prod` trong root lưu marker trước PUT. Sau rollback hoặc mất phản hồi commit, service đối soát tham chiếu bằng DB trước khi xóa object. Với PUT chưa xác nhận, scheduler chờ marker ít nhất một giờ rồi thử lại. Máy chạy ứng dụng và migration cần cùng thư mục riêng bền vững trên filesystem của máy chủ. Nếu mất thư mục journal, quản trị viên phải đối soát object mồ côi bằng công cụ vận hành riêng. Ứng dụng dùng các quyền theo object, không cần ListBucket.

## Cấu hình

| Biến | Giá trị |
|---|---|
| `EVIDENCE_STORAGE` | `LOCAL` mặc định. `S3` ghi JPEG mới vào bucket. |
| `EVIDENCE_S3_ENV` | `dev` hoặc `prod`. Khi chuyển về LOCAL nhưng DB đã có khóa S3, giữ biến này để tiếp tục đọc và dọn ảnh S3 của môi trường. |
| `ONLINE_EXAM_EVIDENCE_DIR` | Đường dẫn tuyệt đối riêng tư, ngoài webroot, có quyền đọc/ghi cho Tomcat. Khi bỏ trống dùng `<catalina.base>/private/online-exam-evidence`. |
| `AWS_REGION` và `AWS_S3_BUCKET` | Cấu hình dùng chung với media câu hỏi, ví dụ `ap-southeast-1` và `dut-online-exam-media`. |

`scripts/run-local.ps1` nhận ba biến Evidence từ môi trường tiến trình hoặc `.env`, qua cả Ctrl+Shift+B. Thư mục DEV hiện tại là `D:\Online-Exam-AntiCheat-System\.local\tomcat-vscode\private\online-exam-evidence`.

Trên EC2, đặt `EVIDENCE_STORAGE=S3`, `EVIDENCE_S3_ENV=prod`, `AWS_REGION=ap-southeast-1`, `AWS_S3_BUCKET=dut-online-exam-media` và root bền vững do Tomcat sở hữu, ví dụ `/var/lib/online-exam/evidence`. Chạy với instance profile của `OnlineExamEC2Role`. Gỡ credential môi trường, JVM và cấu hình profile AWS của tài khoản chạy Tomcat để chuỗi SDK lấy role từ EC2. Xác minh quyền Put/Get/Delete bằng file mẫu thuộc `evidence/prod/` từ EC2 trước khi bật. Nếu bucket bật versioning, rà chính sách dọn phiên bản cũ vì DeleteObject qua API hiện tại xóa phiên bản hiện hành theo ngữ nghĩa của bucket. WAR hiện tại cũng cần các cột V15 của lượt thi. Nếu production vẫn ở V14 theo bàn giao, xác nhận và xử lý nâng cấp V15 riêng trước khi khởi động WAR.

### Quyền DEV

Kiểm tra với cấu hình local trả HTTP 403 cho PutObject ở `evidence/dev/`. Mẫu policy tối thiểu để quản trị viên bổ sung quyền DEV là:

```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Action": ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"],
    "Resource": "arn:aws:s3:::dut-online-exam-media/evidence/dev/*"
  }]
}
```

## Chuyển JPEG LOCAL đã có

1. Đối chiếu đúng database được chọn và sao lưu trước lần apply. Chép bản nguồn JPEG từ máy cũ vào root riêng của Tomcat ở môi trường đích bằng kênh quản trị. Dùng cùng root cho ứng dụng và công cụ. Chọn thời điểm bảo trì để chạy một tiến trình apply.
2. Giải nén WAR vào thư mục riêng để có `WEB-INF/classes` và `WEB-INF/lib`. Nạp cấu hình DB của môi trường vào tiến trình. Với apply, nạp region và bucket, dùng role của EC2 ở production. Dry-run chỉ đọc MySQL và filesystem. Kết quả phân biệt READY, MISSING, CHECKSUM_OR_SIZE_MISMATCH, EXPIRED, DELETED và lỗi metadata.
3. Sau khi đối chiếu báo cáo, chạy `--apply` cho database đã chọn. Tool dùng key ổn định từ tên file cũ, xác minh bytes từ S3 rồi đổi storage_key bằng cập nhật có điều kiện. Chạy lại sẽ bỏ qua hàng đã đổi key và dùng lại key xác định khi cần thử lại. File nguồn đã chuyển vẫn được giữ để đối soát. Dùng chính sách lưu giữ nội bộ riêng cho bản nguồn sau khi xác nhận xong.

```sh
java -cp '/opt/online-exam/war/WEB-INF/classes:/opt/online-exam/war/WEB-INF/lib/*' \
  vn.edu.onlineexam.service.EvidenceMigration --dry-run prod online_exam_prod /var/lib/online-exam/evidence

java -cp '/opt/online-exam/war/WEB-INF/classes:/opt/online-exam/war/WEB-INF/lib/*' \
  vn.edu.onlineexam.service.EvidenceMigration --apply prod online_exam_prod /var/lib/online-exam/evidence
```

Windows dùng dấu `;` phân cách classpath và đường dẫn tuyệt đối. Dry-run DEV tại thời điểm kiểm tra thấy **11 READY**, đủ file, SHA-256 và kích thước khớp, tất cả còn hạn. Kiểm tra lại ở ngày chuyển thực tế.

## Tệp triển khai

- `EvidenceService.java`, `EvidenceDao.java`, `EvidenceServlet.java` giữ phân quyền, công bố metadata, tích hợp vòng đời và retention.
- `EvidenceS3.java`, `EvidenceFiles.java` triển khai transport S3, checksum và journal bền vững.
- `EvidenceMigration.java` kiểm tra và chuyển ảnh cũ theo từng bản ghi.
- `.env.example` và `scripts/run-local.ps1` nối cấu hình.
- `scripts/VerifyEvidenceStorage.java` và `scripts/verify-evidence-s3.ps1` kiểm thử từ bản sao MySQL đã áp dụng V15 và S3 qua HTTP loopback.

## Nghiệm thu 02/12/2026

| Hạng mục | Kết quả |
|---|---|
| Maven Wrapper clean package | PASS · `target/evidence-s3-build.log` |
| LOCAL và S3 bằng SDK qua HTTP loopback | PASS · PUT/GET và SHA-256, quyền đọc và phạm vi lượt, trùng lặp/quota, lỗi PUT/DELETE, rollback, mất phản hồi commit, cleanup, migration dry-run/apply/rerun, ảnh nguồn giữ sau cleanup và điểm phạt/buộc nộp giữ sau lỗi S3. Log `target/evidence-s3-verify.log` |
| Database DEV, chỉ đọc | PASS · 11 ảnh READY, 0 blocked. Log `target/evidence-s3-dev-dry-run.log` |
| AWS thật từ máy local | BLOCKED cho Evidence DEV, PutObject HTTP 403. PASS cho Put/Get PNG và WAV qua URL ký sẵn của media câu hỏi. Dọn đúng hai object media mẫu mới. Log `target/evidence-s3-aws.log` |
| Evidence production bằng EC2 IAM Role, migration production, camera vật lý và Edge trên WAR S3 | NOT RUN |

Tổng thể PARTIAL do quyền thực tế cho Evidence chưa được xác nhận. WAR `target/evidence-s3-war/online-exam.war`, SHA-256 `19742B0522E0F340A9377BF8E23C123FF9E441A22557D2EB439B046791E4E15E`. Bản build chưa được triển khai.

### Nghiệm thu lại sau khi cấp quyền DEV

- AWS thật PASS cho PUT/GET/SHA-256/DELETE với JPEG thử riêng trong `evidence/dev/`. PNG và WAV câu hỏi PASS khi upload và đọc qua URL ký sẵn. Các object được xóa đều do lần thử tạo. Log `target/evidence-s3-aws-retest.log`.
- Edge có giao diện PASS trên WAR cuối, với camera giả lập và MySQL cô lập đã có schema V15. AI tạo một cảnh báo `NO_FACE` và buộc nộp. Điểm gốc 2, trừ 1, còn 1. SHA-256 của object trùng metadata, hạn dùng 7 ngày, giảng viên mở được JPEG từ Dashboard và sinh viên nhận HTTP 403 ở endpoint giảng viên. Đã dọn object Edge riêng. Log `target/evidence-s3-edge-real.log`. Lần thử đầu dừng fixture trước khi chờ metadata; object của lần đó được đối soát và dọn riêng theo marker.
- DEV `online_exam_dev` đã có V15. Tomcat 18080 chạy `EVIDENCE_STORAGE=S3` và `EVIDENCE_S3_ENV=dev`, 418/418 tệp khớp WAR cuối. Dry-run lại 11 ảnh cũ đều READY. Log `target/evidence-s3-dev-v15-check.log`, `target/evidence-s3-retest-dev-verification.log` và `target/evidence-s3-dev-dry-run-retest.log`.
- DDL V15 và DDL ngược PASS trên bảng mẫu MySQL 8.0.46. Bản sao schema đầy đủ trên MySQL 9.6 giữ số bản ghi khi xuống rồi lên V15. Log `target/evidence-v15-mysql8046.log` và `target/evidence-v15-ddl-rehearsal.log`.
- WAR cuối `target/evidence-s3-final-war/online-exam.war`, SHA-256 `059E6A7F3BB05DA502DB81E2E56E774A7BC45CC53ACCC167D8AD3B64051E549E`. [Runbook V15, backup, rollback và chuyển ảnh production](evidence-s3-production-runbook.md).
