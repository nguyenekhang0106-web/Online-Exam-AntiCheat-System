# TOEIC Listening · Bộ luyện tập dùng chung

Hai đề dự kiến tham chiếu cùng 100 phiên bản câu hỏi. Nội dung nguyên bản, không chứa câu hỏi ETS. Cấu trúc tham chiếu gồm 6 câu ảnh, 25 câu hỏi đáp, 13 nhóm hội thoại và 10 nhóm bài nói. Giọng tổng hợp local bằng Kokoro-82M theo Apache-2.0. Sáu ảnh Part 1 được tạo riêng bằng ImageGen và đối chiếu với các câu mô tả. Transcript và khóa đáp án nằm trong gói riêng dưới `target/toeic-private-content`. Bộ import không gửi transcript lên ứng dụng. [ETS Listening & Reading](https://www.ets.org/toeic/about/listening-reading.html) · [IIG Việt Nam](https://toeic.iigvietnam.com/vi/bai-thi/toeic) · [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M)

Mỗi nhóm Part 3/4 dùng một WAV ở câu đầu. Ba câu liên tiếp có cùng marker đầu dòng `[[LISTENING:32-34]]` tương ứng vị trí hiển thị. Trang thi chỉ hiện nhãn nhóm và liên kết quay lại player khi đủ ba câu đúng thứ tự, cùng marker và chỉ câu đầu có audio. Khi mở một audio khác, player cũ dừng và giữ vị trí phát. Khi máy chủ xác nhận lượt thi đã kết thúc hoặc liên hệ đã mất hiệu lực, player dừng và bỏ yêu cầu phát lại sau làm mới URL.

## Cấu hình dự kiến

| Tính năng | Full Anti-Cheat | No Webcam |
|---|---|---|
| PUBLIC, 45 phút, tối đa hai lượt | Bật | Bật |
| Câu hỏi và thứ tự phương án | Cố định | Cố định |
| Focus Mode, theo dõi chuyển tab và cửa sổ, fullscreen | Bật, cảnh báo từ lần vi phạm hợp lệ đầu | Giống đề 1 |
| Mất focus riêng và sao chép/cắt/dán | Cảnh báo chính thức | Giống đề 1 |
| Phím tắt theo danh sách hiện có | Cảnh báo chính thức | Giống đề 1 |
| Tải lại trang | Cảnh báo chính thức từ lần 2 | Giống đề 1 |
| Đồng thời nhiều tab và nhiều phiên | Cảnh báo chính thức, giữ cơ chế khóa quyền ghi | Giống đề 1 |
| Cộng cảnh báo và buộc nộp theo máy chủ | Đạt 8 cảnh báo thì buộc nộp, trừ 2 điểm trên thang 100 khi buộc nộp | Giống đề 1 |
| Webcam | Bắt buộc | Tắt |
| AI khuôn mặt | Không có mặt 5 giây, nhiều mặt 3 giây, cảnh báo chính thức | Tắt |
| Evidence JPEG và Live Camera | Bật theo sự kiện và quyền của giảng viên | Tắt |
| Mất mạng, lỗi quyền, lỗi thiết bị hoặc lỗi AI | Trạng thái kỹ thuật | Trạng thái kỹ thuật cho các phần còn dùng |
| Kết quả | Hiển thị điểm luyện tập, giữ kín đáp án | Giống đề 1 |

Giảng viên tạo một ngân hàng riêng. `node scripts/import-toeic-listening.mjs <manifest>` kiểm đủ 100 câu, 54 đoạn nghe, giới hạn media và SHA-256 trong chế độ dry-run mặc định. Chế độ `draft` và `publish` đi qua các endpoint TEACHER hiện có, dùng CSRF, session và checkpoint riêng cho từng môi trường. Import câu hỏi dùng biên nhận `saveKey`. Khi không rõ kết quả thao tác tạo ngân hàng hoặc tạo đề, giữ checkpoint để tra cứu trước khi thử lại. Chỉ mở lịch PUBLIC trên Production sau khi kiểm thử DEV đạt.

## Bằng chứng trước khi công bố

- Gói riêng có 100 câu, 54 WAV, 6 PNG, 119.051.088 byte và 36 phút 00,75 giây audio. Giữ file đáp án/transcript ngoài WAR, kho mã và thư mục phục vụ web.
- WAR `target/toeic-listening-war/online-exam.war` có SHA-256 `D3071F84C835DB77F53260790DA612F0F9D219FFED3C9DE9A2F07C5986EC64D1`. Đối chiếu WAR Production chỉ thấy thay đổi ở JSP trang thi, JavaScript media/điều hướng và lớp nhận diện nhóm nghe. Preflight SSM đạt và lúc kiểm tra không có lượt thi đang chạy.
- Edge xác nhận audio cũ dừng khi phát audio mới. WebKit giả lập iPhone 13 phát được giọng tổng hợp và dừng audio khi mất quyền làm bài. Runner media xác nhận giải mã ảnh/audio, tua bằng byte range, kiểm quyền media trong lượt và từ chối sau khi kết thúc. Lần đầu MySQL 8.0.46 dừng ở đăng nhập fixture HTTP 503. Lần chạy lại bằng MySQL mặc định của runner đã qua các ca media.
- Qua SSM, `online_exam_prod` xác nhận `DEV_TEACHER` và `DEV_STUDENT` ACTIVE với đúng `roles.role_code`.
- Runner `target/toeic-full-attempts.log` đạt trên MySQL/Tomcat cô lập. Import và publish qua HTTP rồi chạy lại không tạo trùng. Cả hai đề dùng chung 100 phiên bản, 60 attachment và có hai phân công PUBLIC riêng. Snapshot khớp sau khi loại trừ trường webcam và định danh mẫu. Giấy thi có 54 player cùng 46 liên kết về nhóm nghe. Kiểm thử xác nhận lưu đáp án, nộp và chấm hai lượt riêng trên mỗi đề, đồng thời từ chối lượt thứ ba. Exam ID 2 và 3 chỉ thuộc fixture.

## Production · 03/12/2026 (UTC+7)

- ADMIN tạo môn `TOEIC_LISTENING` (ID 5, ACTIVE) qua ứng dụng. TEACHER sở hữu ngân hàng riêng (ID 8) và cả hai đề, đồng thời tạo hai phân công PUBLIC qua ứng dụng.
- [Full Anti-Cheat · Exam ID 17](https://dut-online-exam.duckdns.org/online-exam/student/attempts?action=start&exam=17) và [No Webcam · Exam ID 18](https://dut-online-exam.duckdns.org/online-exam/student/attempts?action=start&exam=18) đã `PUBLISHED`. MySQL xác nhận lịch PUBLIC đang `OPEN`, 45 phút, tối đa hai lượt/đề, thứ tự cố định, ghi chú riêng và thời điểm đóng lịch khoảng 01:02 ngày 02/01/2027 (UTC+7).
- Xác nhận 100 phiên bản dùng chung đúng vị trí, 60 khóa S3 riêng biệt (54 WAV, 6 PNG), tổng 119.051.088 byte. Một mẫu WAV và một mẫu PNG tải lại qua EC2 IAM Role khớp dung lượng và SHA-256 trong MySQL. Policy snapshot đã công bố khớp bảng cấu hình ở trên.
- Deploy qua SSM đạt, không có lượt thi đang hoạt động tại các bước kiểm tra. Backup trước deploy `/var/backups/online-exam/20261202T180122Z-418facdd035f42ec8cc73418a4a8fffd`. WAR đã ghim SHA-256, HTTPS 200, asset khớp, Tomcat/Caddy/MySQL active và Admission Gate đã mở lại. Log local trong `target/toeic-production-{deploy,status,verify-published,media}.log`.
- `USER TEST PENDING`: thi thử bằng STUDENT trên Production, bao gồm phát audio/ảnh trong lượt thi, webcam vật lý, Live Camera và Evidence.
