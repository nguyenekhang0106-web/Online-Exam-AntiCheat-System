# Trải nghiệm làm bài V16

## Chính sách đề

- TEACHER chọn hiển thị tất cả, 1/5/10/20 câu mỗi trang hoặc số tùy chỉnh 1–100. Chế độ giữ nhóm nghe dời cả nhóm sang trang tiếp theo nếu nhóm vừa một trang. Nhóm lớn hơn một trang vẫn được chia. Bộ đếm trang dự kiến dùng số câu trong đề hoặc số câu rút. Khi bật giữ nhóm, số hiển thị là mức tối thiểu.
- Chính sách nghe gồm số lượt 0 (không giới hạn), 1/2/3 hoặc tùy chỉnh 1–100, cùng quyền tạm dừng, tua và đổi tốc độ. Thiết lập chỉ sửa khi DRAFT và được lưu trong nhánh `experience` của `exams.policy_snapshot_json`. Đề không có nhánh này dùng tất cả câu trên một trang, không giới hạn nghe và giữ trình phát gốc.
- Trang chuẩn bị hiển thị các chính sách trước khi bắt đầu. Trang làm bài giữ form trong DOM và chuyển trang tại chỗ. Thứ tự đề và đáp án lấy từ snapshot đã cấp. Khi reload hoặc mở lại cùng lượt trên trình duyệt đó, trang khôi phục vị trí đã lưu nếu trình duyệt cho phép lưu trữ. Dữ liệu vị trí dự phòng hết hiệu lực ở deadline của lượt.
- Nhóm Listening dùng lại marker đã có. Audio nằm cạnh câu hỏi, riêng nhóm trải qua nhiều trang dùng một trình phát ở đầu trang. Cùng một phần tử audio phục vụ mọi trang có câu thuộc nhóm. Chuyển trang không tạo lượt phát hoặc gọi play. Trình phát hiện hành tiếp tục bảo đảm một audio đang phát trên mỗi trang thi.

## Cấp quyền phát

- Với chính sách có bất kỳ giới hạn nào, `POST /student/attempts` với `action=audio-play` kiểm tra CSRF, phiên và vai trò STUDENT, chủ lượt, deadline, phân công hiệu lực, client lease khi policy yêu cầu và audio hiện hành trong snapshot câu hỏi. Khi cấp lượt hoặc cập nhật trạng thái, service khóa hàng attempt trong transaction. Định danh nhóm là SHA-256 của storage key. Tệp giống nhau được tham chiếu ở nhiều câu chia sẻ bộ đếm trong cùng attempt.
- Máy chủ ghi một hàng cho mỗi quyền phát mới. Retry dùng cùng UUID, kể cả retry sau khi mất response. Tiếp tục phát trên cùng trang dùng token đã cấp. Kết thúc audio đóng grant. Phát lại sau khi đóng cần grant mới. Hết số lượt thì từ chối grant mới, audio đang phát vẫn tiếp tục.
- Trang gửi checkpoint tối đa khoảng mỗi năm giây phát tiến về phía trước. Sau reload hoặc đổi phiên hợp lệ, sinh viên chủ động nhấn tiếp tục. Grant cho phép một lần khôi phục trong 15 phút kể từ checkpoint gần nhất. Khôi phục đổi token và tiếp tục tại vị trí đã xác nhận. Retry cùng UUID khôi phục trả token đã cấp. Có thể kết thúc một grant đang treo. Khi audio hoặc mạng lỗi, giao diện hỗ trợ tải lại trong cùng grant và không tạo sự kiện gian lận. Grant đã cấp từ lúc mở phiên phát được tính dù thiết bị chưa kịp phát khung âm thanh đầu tiên.
- `GET /student/attempts?action=media` kiểm lại session, quyền cửa sổ, media và token của grant. Endpoint cũ sẽ trả 403 cho audio có chính sách kiểm soát nếu thiếu quyền phát. Ảnh và audio không giới hạn theo chính sách cũ tiếp tục dùng luồng cũ. Range và buffering không làm tăng lượt nghe.
- Server tiếp tục phục vụ LOCAL hoặc chuyển hướng HTTP 307 sang S3 ký ngắn hạn theo giới hạn sẵn có, không đổi quyền IAM. Presigned URL vẫn dùng được đến khi hết hạn, kể cả khi grant vừa đóng. Browser có thể giữ dữ liệu đã tải. Quyền tua, tạm dừng và tốc độ được áp dụng trên trình phát của ứng dụng, trong phạm vi API do trình duyệt hỗ trợ.

## Migration và triển khai

[V16__add_attempt_audio_plays.sql](../database/migrations/V16__add_attempt_audio_plays.sql) chỉ tạo bảng InnoDB `attempt_audio_plays`. Bảng có FK theo attempt, khóa duy nhất cho mỗi request cùng audio và index đọc grant gần nhất. Migration không backfill, không sửa bảng hiện tại và không sửa dữ liệu đề TOEIC 17/18.

Bản WAR nghiệm thu cuối nằm tại `target/v16-acceptance-war/online-exam.war`. SHA-256 `56A7C937553527A77541E80B422881B95F8AB39AD37F4487878399E44218C4BB`. SQL V16 đã duyệt có SHA-256 `B9597583A7EBC882380787926BF603497B14D67DFEEF81B130248CEEC1554590`.

1. Đối chiếu schema hiện tại, artifact và manifest. Kiểm thử nâng cấp có dữ liệu và tương thích của WAR V15 trên MySQL cô lập.
2. Dùng chế độ `-MigrateV16` của [runbook AWS](AWS-DEPLOYMENT.md#nâng-cấp-v15-lên-v16). Công cụ xác minh footprint V16 và phân biệt WAR yêu cầu V16 với WAR V15 có thể chạy trên schema bổ sung. Vận hành qua SSM với profile `online-exam-ops`.
3. Trong cửa sổ triển khai, dùng chung deployment lock. Đóng Admission Gate, chờ các giao dịch tạo lượt đã vào xử lý và dừng nếu còn bất kỳ lượt `IN_PROGRESS` nào. Backup trước DDL, chạy riêng SQL V16 vào schema Production đã xác nhận rồi kiểm tra bảng, FK và index.
4. Chuyển WAR qua quy trình readiness của runbook và mở gate sau khi kiểm tra. Nếu WAR mới thất bại, phục hồi WAR cũ bằng backup đã xác minh và giữ bảng V16. Không dùng rollback để tự động xóa bảng hay ghi đè dữ liệu.
5. Nếu đã có đề công bố với chính sách V16, vẫn phải bảo toàn luồng kiểm soát media trong lúc rollback. Giữ gate đóng đến khi có WAR tương thích hoặc biện pháp vận hành được duyệt cho các đề đó. WAR cũ không thực thi cấp phát lượt nghe V16.

## Bằng chứng kiểm thử

### Kết quả trước nghiệm thu cuối

- Fixture MySQL 9.6, Tomcat 10.1 và Edge headless dùng cổng riêng. `target/v16-release-check.log` ghi ca tạo/sửa/công bố, phân trang, khôi phục, lượt nghe, kiểm quyền và ký S3 offline. Ảnh Edge 390/768/1280 px nằm trong `target/v16-screenshots/`. Một ca chấm điểm đã đối chiếu trong DB fixture trả 1,00/23,00 ở lượt có một đáp án đúng và 0,00/23,00 ở lượt mới không trả lời.
- `target/v16-fullscreen.log` và `target/v16-guarded-live.log` ghi hồi quy trên bản V16 trước điều chỉnh cuối về vị trí trình phát và lưu số trang. Đã kiểm Fullscreen, Warning Popup, buộc nộp, deadline, Webcam AI, Evidence JPEG LOCAL và video live qua HTTPS/WSS với client lease. Ca mở rộng 7D.5B chưa đạt thứ tự ưu tiên ô AI trong `target/v16-webcam-regression-final.log`.
- Ký S3 trong fixture sử dụng khóa giả, chỉ kiểm phản hồi 307 và TTL. Chưa tải object từ AWS, kiểm tra thiết bị di động vật lý hoặc chạy nghiệm thu Production trong đợt này.

### Nghiệm thu trên WAR cuối

- Log lỗi AI ban đầu xuất phát từ camera giả của runner. Canvas chỉ có hình chữ nhật chuyển động, nên MediaPipe tạo thêm `NO_FACE` cho các sinh viên được dự kiến là bình thường. Dữ liệu thực tế và thứ tự theo số sự kiện/thời điểm gần nhất được lưu ở `target/v16-ai-original-fixture.log`. Runner dùng cùng ảnh fixture có một khuôn mặt và chờ Worker xác nhận `NORMAL` trước khi đối chiếu JSON, thứ tự thẻ và các bộ lọc. Quy tắc sắp xếp của ứng dụng giữ nguyên.
- `target/v16-acceptance-mysql8.log` ghi kết quả nâng cấp bản sao V15 có dữ liệu trên MySQL 8.0.46. WAR Production V15 SHA-256 `4B0CEBD9534793BDDAB92243FA57A977CE258A07FC8071782094270248B55FD8` đã chạy luồng đăng nhập, bắt đầu thi, autosave và nộp bài trên bản sao V16. Rehearsal của công cụ AWS kiểm cả tự phục hồi WAR V15, giữ schema V16 sau lỗi readiness và giữ gate đóng sau lỗi DDL.
- `target/v16-acceptance-fullscreen.log` ghi ba lần thoát fullscreen, popup, thử lại, giữ camera/AI, lưu đáp án và buộc nộp. `target/v16-acceptance-monitor-final.log` ghi ca chuyển trang/nhóm nghe trong fullscreen với Focus Mode hoạt động. Đối chiếu DB fixture ghi 0 sự kiện giám sát giả cho ca này.
- `target/v16-acceptance-priority.log` ghi thứ tự MC003 rồi MC005, lọc AI_ALERT và Camera READY, bốn luồng WebRTC giải mã được qua HTTPS/WSS và luồng thứ năm bị từ chối. Edge xác minh video-only, tiếp tục autosave, heartbeat, ghi JPEG Evidence, kết thúc và giải phóng kết nối. Ca sử dụng camera tổng hợp và Evidence LOCAL.
- `target/v16-acceptance-s3-final.log` xác minh Audio S3 private với file WAV riêng 288.044 byte. IAM Role của EC2 ghi/đọc fixture. WAR cô lập trả HTTP 307 và ký URL để tải Range 206 với SHA-256 trùng fixture. URL cũ trả 403 khi hết hạn, URL mới dùng cùng quyền phát, khôi phục phát và truy cập lại không tiêu hao thêm lượt. Hai sinh viên và hai lượt thi có bộ đếm riêng. Media endpoint cũ từ chối audio có giới hạn khi thiếu quyền phát. Không phát chồng Audio trong ca LOCAL trên cùng WAR.

### Production · 04/12/2026 (UTC+7)

- Triển khai qua SSM bằng profile `online-exam-ops`. Sau khi xác nhận 0 lượt `IN_PROGRESS`, công cụ tạo backup V15 `20261203T173044Z-5fcebedf41d24ad9b14cdd14daff9f8f` và áp dụng SQL V16 dưới deployment lock và Admission Gate. Manifest SHA-256 và dump gzip đã được kiểm tra lại sau deploy. Xem `target/v16-acceptance-prod-backup.log`.
- Readiness xác nhận WAR và các asset V16 qua HTTPS. Admission Gate đã mở, HTTPS 200, Tomcat, Caddy, MySQL và Coturn active. Tài khoản ứng dụng có quyền DML đúng schema, DDL dùng MySQL root qua socket. Hai đề TOEIC 17 và 18 vẫn `PUBLISHED`, mỗi đề 100 câu, SHA-256 của cả hai policy snapshot khớp trước và sau. Xem `target/v16-acceptance-prod-after.log` và `target/v16-acceptance-prod-data-after.log`.
- Edge đăng nhập TEACHER và xác minh cấu hình phân trang, nhóm câu và Audio trên form đề DRAFT mà không lưu dữ liệu thử lên Production. Các ca STUDENT dùng fixture cô lập. Nghiệm thu với camera vật lý, mạng thật và phiên STUDENT trên Production ghi `USER TEST PENDING`.
- Dry-run rollback từ Production V16 tới WAR V15 trong backup trên đã đạt khi đối chiếu manifest, schema, policy đã công bố và Admission Gate. Xem `target/v16-acceptance-prod-rollback-plan.log`.
