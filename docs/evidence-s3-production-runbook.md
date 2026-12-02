# Production · V14 → V15 và Evidence S3

## Điều kiện trước khi mở dịch vụ

V15 thêm bốn giá trị ở cuối `proctoring_warnings.rule_code` và ba cột nullable vào `exam_attempts`. `client_owner_hash` và `client_owner_ref` là `CHAR(64)` với collation `ascii_bin`. `client_lease_until` là `DATETIME(3)`. WAR hiện tại đọc các cột này để xác định cửa sổ nào có quyền làm bài và ghi các mã cảnh báo mới. Evidence tiếp tục dùng bảng `proctoring_evidence` có sẵn.

Hai câu ALTER dùng cú pháp được MySQL 8.0.46 hỗ trợ. Việc thêm giá trị ENUM giữ nguyên thứ tự tám mã cũ và kích thước lưu trữ. MySQL có thể phải chờ metadata lock ngay cả với online DDL. Mỗi ALTER InnoDB là một thao tác atomic riêng và tự commit. Nếu chỉ một ALTER thành công, kiểm tra schema thực rồi thực hiện câu còn thiếu hoặc phục hồi backup. [MySQL 8.0 Online DDL](https://dev.mysql.com/doc/refman/8.0/en/innodb-online-ddl-operations.html) · [MySQL 8.0 Atomic DDL](https://dev.mysql.com/doc/refman/8.0/en/atomic-ddl.html)

Kiểm thử V15 trên MySQL **8.0.46** với hai bảng đại diện V14 đạt, bao gồm giữ ordinal của các giá trị ENUM cũ và DDL ngược khi chỉ có cảnh báo cũ. Trên bản sao schema đầy đủ MySQL 9.6, DDL ngược và áp dụng lại riêng V15 giữ số bản ghi của năm bảng đã đối chiếu. Log `target/evidence-v15-mysql8046.log` và `target/evidence-v15-ddl-rehearsal.log`.

Trước khi thao tác lên production, chạy chính file V15 trên **bản sao V14 của production đã phục hồi vào MySQL 8.0.46 cô lập**. Đối chiếu schema, số bản ghi và luồng khởi động của WAR với dữ liệu thực.

## Nâng cấp và backup

1. Xác nhận không có lượt thi đang hoạt động, dừng Tomcat hoặc giữ ứng dụng trong bảo trì để ngăn lượt mới và tác vụ ghi. Kiểm tra `SELECT DATABASE(), VERSION()`, số lượt đang thi, đúng ENUM V14 và ba cột lease chưa tồn tại. Ghi nhận số bản ghi lượt thi, đáp án, sự kiện, cảnh báo và Evidence trước khi chạy DDL.
2. Backup DB bằng tài khoản quản trị hợp lệ. Sao lưu WAR cũ, cấu hình dịch vụ và thư mục Evidence vào nơi riêng tư. Dùng MySQL login path đã thiết lập bằng cách nhập mật khẩu tương tác. Khi rehearse, phục hồi dump vào server cô lập và xác minh có đủ dữ liệu.

```bash
umask 077
backup="online_exam_prod-pre-v15-$(date -u +%Y%m%dT%H%M%SZ).sql"
mysqldump --login-path=prod-migration --single-transaction --quick \
  --no-tablespaces --set-gtid-purged=OFF online_exam_prod --result-file="$backup"
test -s "$backup" && grep -q '^-- Dump completed' "$backup" && sha256sum "$backup"
```

3. Sau khi backup thành công, dùng tài khoản được cấp DDL chạy file duy nhất sau trên schema `online_exam_prod`. Đối chiếu ba cột lease, đủ 12 giá trị ENUM và số bản ghi sau DDL trước khi khởi động WAR.

```bash
mysql --login-path=prod-migration online_exam_prod \
  < database/migrations/V15__extended_proctoring_and_client_lease.sql
```

## Rollback

- Trước khi mở lại dịch vụ, ưu tiên phục hồi backup V14 đã xác minh và WAR cũ. Nếu dịch vụ đã nhận ghi mới, giữ chế độ bảo trì, lưu thêm backup trạng thái hiện tại và xác định phương án bảo toàn các giao dịch phát sinh trước khi phục hồi.
- DDL ngược chỉ phù hợp khi máy chủ đã dừng, các lease đã hết hiệu lực và số hàng cảnh báo chứa bốn mã V15 bằng 0. Việc thu hẹp ENUM với dữ liệu mới có thể lỗi hoặc làm sai giá trị nếu SQL mode cho phép ép kiểu. Giữ V15 nếu cần bảo toàn các cảnh báo này, hoặc phục hồi bản sao trước nâng cấp theo quy trình bảo toàn ghi mới. Không dùng `ROLLBACK` SQL cho các câu ALTER đã chạy.
- Nếu chỉ cần tạm ngừng ghi Evidence lên S3, dùng WAR hỗ trợ S3 với `EVIDENCE_STORAGE=LOCAL` và giữ `EVIDENCE_S3_ENV=prod` để tiếp tục đọc ảnh S3 đã lưu. WAR trước tích hợp S3 cần metadata LOCAL tương ứng và các tệp nguồn.

## EC2 và chuyển 11 ảnh LOCAL

Cấu hình tiến trình Tomcat với `EVIDENCE_STORAGE=S3`, `EVIDENCE_S3_ENV=prod`, `AWS_REGION=ap-southeast-1`, `AWS_S3_BUCKET=dut-online-exam-media` và `ONLINE_EXAM_EVIDENCE_DIR=/var/lib/online-exam/evidence`. Thư mục phải bền vững, ngoài webroot và do tài khoản Tomcat quản lý. Dùng instance profile `OnlineExamEC2Role`. Kiểm tra tiến trình sử dụng role với IMDSv2 và thử Put/Get/Delete một JPEG riêng trong `evidence/prod/` từ EC2 trước khi vận hành. [AWS credential provider chain](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-chain.html)

1. Chép bản sao 11 ảnh LOCAL còn trong nguồn DEV vào thư mục riêng trên EC2. Giữ bản nguồn. 11 ảnh đạt dry-run DEV ngày 02/12/2026. Ảnh có thể hết hạn trước thời điểm chuyển.
2. Chạy dry-run đối với `online_exam_prod` từ EC2 với root thực tế. So sánh READY, EXPIRED, MISSING và checksum với báo cáo DEV. Đối soát mọi ảnh thiếu hoặc sai.
3. Trong thời gian bảo trì, chạy apply cho các ảnh còn hợp lệ. Công cụ dùng IAM Role, tải tới `evidence/prod/`, đọc lại bytes và so SHA-256/kích thước trước khi đổi `storage_key`. Công cụ giữ file nguồn và có thể chạy lại. Kiểm tra đường xem của giảng viên trên một ảnh sau chuyển.

```bash
CP='/opt/online-exam/war/WEB-INF/classes:/opt/online-exam/war/WEB-INF/lib/*'
java -cp "$CP" vn.edu.onlineexam.service.EvidenceMigration \
  --dry-run prod online_exam_prod /var/lib/online-exam/evidence
java -cp "$CP" vn.edu.onlineexam.service.EvidenceMigration \
  --apply prod online_exam_prod /var/lib/online-exam/evidence
```

[Chi tiết cấu hình và cơ chế lưu trữ](evidence-s3-storage.md)
