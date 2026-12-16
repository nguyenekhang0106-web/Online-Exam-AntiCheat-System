# V17 · Làm bài tuần tự và xem lại bài thi

## Thiết lập đề

Giảng viên chọn các tùy chọn khi tạo hoặc sửa bản nháp. `FREE` giữ cách làm bài V16. `SEQUENTIAL` bắt buộc một câu mỗi trang. Cấu hình nằm trong `policy_snapshot_json.experience`. Đề cũ thiếu trường mới mặc định làm bài tự do, tắt review và lời giải. Thời điểm hiển thị điểm độc lập với thời điểm công bố đáp án.

Khi thi tuần tự, sinh viên chọn đáp án rồi nhấn chuyển câu. Nếu bỏ trống, cần xác nhận trước khi chuyển. Máy chủ khóa dòng lượt thi, kiểm tra chủ sở hữu, phiên, hạn thi, vị trí hiện tại và phiên bản câu trả lời. Lưu và tăng `exam_attempts.current_position` trong cùng transaction. Yêu cầu cũ không thể chuyển thêm lần nữa. Khi mất phản hồi, trình duyệt đọc lại vị trí từ máy chủ. Câu cuối dùng luồng nộp hiện có.

Chỉ câu hiện tại được gửi về trang thi tuần tự. Đoạn nghe dùng chung tiếp tục phát khi chuyển trong nhóm. Khi sang nhóm khác, trình phát cũ dừng. V16 vẫn quản lý số lần theo lượt thi và nhóm. Quy tắc tạm dừng, tua và tốc độ áp dụng trên trình phát của trang. URL ký giới hạn thời gian truy cập, không thể ngăn tuyệt đối việc ghi lại âm thanh tại máy người nghe.

## Xem lại và công bố đáp án

Sinh viên mở **Lượt thi & Kết quả → Xem lại bài thi** cho lượt của mình đã kết thúc, đã chấm và được phép xem. Câu và phương án theo đúng phiên bản, thứ tự đã thi. Trước công bố chỉ có bài làm, lựa chọn, trạng thái bỏ trống và điểm tổng nếu được phép. Máy chủ loại các trường chấm chi tiết khỏi truy vấn lựa chọn. Audio review yêu cầu quyền xem đáp án và không dùng bộ đếm khi thi. Phản hồi review có `no-store`.

| Chế độ | Khi nào được xét mở đáp án |
| --- | --- |
| `NEVER` | Luôn giữ kín |
| `AFTER_SUBMIT` | Khi đã nộp và chấm |
| `AFTER_ATTEMPTS_EXHAUSTED` | Đã dùng hết số lượt theo các phân công áp dụng |
| `AFTER_CLOSE` | Đề đã đóng hoặc không còn lịch hiện tại hay tương lai áp dụng |
| `AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE` | Hết lượt hoặc hết lịch |
| `MANUAL` | Giảng viên quản lý xác nhận công bố trong chi tiết đề |

Mọi chế độ đều phải qua kiểm tra lượt đang thi và đề khác dùng chung phiên bản câu hỏi. Nếu sinh viên còn quyền làm một đề liên quan, hệ thống hoãn đáp án và giải thích lý do. Khi đủ điều kiện, sinh viên có thể lọc đúng, sai và chưa trả lời. Quyền xem lời giải còn phụ thuộc tùy chọn riêng của giảng viên.

Mỗi đề chỉ ghi một lần công bố thủ công trong `exam_answer_publications`, kèm người thao tác, thời điểm và nhật ký. Quyền được tính lại khi mở bài. Cấp thêm lượt hoặc mở lịch mới có thể làm thay đổi quyền xem tiếp theo. Sinh viên có thể đã ghi nhớ đáp án từng xem. Khi cần giữ bí mật cho lần thi sau, dùng bộ câu hỏi khác.

### Xem lại từng câu từ V17.3

Liên kết xem lại mở ở cấp trên cùng của cửa sổ, kể cả khi lịch sử đang ở trong khung thi. Trang chỉ đọc hiển thị từng câu theo thứ tự đã làm. Chọn số câu hoặc dùng **Câu trước** và **Câu tiếp theo** trong danh sách đã lọc. Trên điện thoại, mở **Danh sách câu hỏi** để chuyển trực tiếp đến câu cần xem.

Thời gian làm bài được tính từ lúc bắt đầu đến lúc nộp, tối đa đến hạn của lượt. Số cảnh báo lấy từ các cảnh báo chính thức. Khi đáp án được công bố, tỷ lệ chính xác bằng số câu đúng chia cho số câu đã trả lời. Câu bỏ trống được thống kê riêng. Điểm từng câu chỉ hiện khi cả điểm và đáp án đều được phép xem. Giờ đóng lịch hiển thị khi đáp án còn khóa không bảo đảm thời điểm mở đáp án nếu còn đề dùng chung.

Trong phần nghe, mỗi nhóm ba câu dùng chung một trình phát khi đã đủ quyền. Đổi câu trong nhóm giữ vị trí phát. Đổi đoạn hoặc rời trang giải phóng trình phát. Trang chỉ hiển thị phần giải thích được phép truy xuất từ dữ liệu của đề hoặc phiên bản câu hỏi.

## Đề luyện nghe số 23

Đề PUBLIC mở 22:46 ngày 15/12 đến 22:46 ngày 29/12/2026 (UTC+7). Đề sử dụng lại 100 phiên bản theo đúng thứ tự và trọng số của đề 17 và 18. 54 WAV và 6 PNG dùng chung. 100 lời giải tiếng Việt riêng nằm trong `exam_question_explanations` theo dòng câu hỏi của đề. Không đưa khóa đáp án hoặc nội dung lời giải vào tài nguyên tĩnh.

Đề có 45 phút, hai lượt, lấy điểm cao nhất, không đảo câu hay phương án. Mỗi nhóm nghe một lần ở tốc độ 1×, không tua, không dừng. Tắt webcam, AI khuôn mặt, ảnh bằng chứng và Live Camera. Các quy tắc trình duyệt và phiên được bật. Cảnh báo tải lại từ lần thứ hai, buộc nộp ở cảnh báo thứ sáu, không trừ thêm điểm. Xem điểm và bài làm sau nộp. Đáp án áp dụng `AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE` cùng kiểm tra đề dùng chung.

## Kiểm thử cô lập

Chạy từ thư mục gốc với JDK 21+, Tomcat 10.1, Edge, Playwright trong `target/mobile-camera-playwright`, MySQL 8.0.46 giải nén trong `target/mysql-8.0.46-winx64` và WAR V16 đã xác minh tại `target/v16-acceptance-war/online-exam.war`. Runner tạo dữ liệu riêng, dùng loopback 13718 và 18718.

```powershell
.\mvnw.cmd "-Donlineexam.buildDirectory=target/v17-war" clean package
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-v17.ps1
```

Tham khảo [runbook nâng cấp và giới hạn rollback](AWS-DEPLOYMENT.md#nâng-cấp-v16-lên-v17). Không chạy fixture trên dữ liệu hoặc phiên thi thật.
