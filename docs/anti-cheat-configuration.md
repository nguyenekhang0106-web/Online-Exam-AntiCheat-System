# Audit 7E.5
| Chức năng | Chuỗi hiện có từ giao diện đến dữ liệu và Dashboard | Khoảng trống trước khi sửa |
|---|---|---|
| TAB_HIDDEN | browser-proctoring → servlet events → ProctoringService → proctoring_events. Snapshot focus bật mới thu. Vượt max_tab_switches sinh warning. | Form chỉnh giới hạn chỉ xuất hiện khi đã có mẫu. |
| WINDOW_BLUR | Cùng cờ focus, debounce khi trang còn hiển thị. Chỉ ghi event. | Chưa phân biệt với cảnh báo ẩn trang trên giao diện. |
| FULLSCREEN_EXIT | Detector fullscreen theo snapshot. Vượt max_fullscreen_exits sinh warning. | Thiếu mô tả ngưỡng. |
| COPY_ATTEMPT / PASTE_ATTEMPT | Detector trong vùng bài thi. Copy độc lập, paste theo cờ detect_paste. Event chỉ để xem xét. | Thiếu tóm tắt chính sách. |
| Timeout / kết nối lại / nhiều phiên | Heartbeat POST → AttemptContactService → attempt_sessions và proctoring_events. Dashboard đếm phiên đăng nhập còn hiệu lực. Hai tab cùng profile dùng chung session. | Thiếu thông tin chỉ đọc ở cấu hình. |
| Warning V10 / V11 | ProctoringWarningDao lưu warning và notification; V10 giới hạn theo rule, V11 lặp sau ngưỡng. Claim/ACK hiện thông báo. | Thiếu tổng số đã ghi trên trang làm bài. |
| Buộc nộp / điểm trừ | Service khóa lượt, grade và audit trong transaction. Điểm cuối có sàn 0. | Có thể chọn bật trên form dù mẫu hiện tại thiếu quy tắc. |
| Review | ViolationReview, DAO, service, servlet, review-detail.jsp. | JSON null bị unquote thành chữ null. |
| Dashboard | REST summary/participants/events và WebSocket sau commit; JSP và JS 7F.3C. | Cần đối chiếu trên môi trường cô lập. |

## Kiểm tra trên online_exam_dev

Kiểm tra chỉ đọc ngày 28–29/11. MySQL 9.6.0 có ba cột raw_score, penalty_score và trigger_warning_id của V11. Đề 3 có hai COPY_ATTEMPT, policy_id SQL NULL và cờ focus JSON null. Đề 4 và 5 cũng công bố không có mẫu. Đề 6 có ba TAB_HIDDEN, một WINDOW_BLUR, một HEARTBEAT_TIMEOUT và một CONNECTION_RESTORED. Không có căn cứ kết luận extension gây lỗi. Để sinh CONCURRENT_SESSION_DETECTED cần hai phiên đăng nhập độc lập cùng gửi heartbeat cho cùng lượt trong cửa sổ 90 giây. Chưa tái hiện lịch sử thao tác hoặc Console của chính trình duyệt người dùng.

WAR tại .local/tomcat-vscode/webapps trùng SHA-256 với target/online-exam.war trước build 7E.5. run-local.ps1 build và copy WAR khi khởi động. File trên đĩa không chứng minh tab đang mở đã tải JavaScript của WAR mới.

## Cấu hình và sử dụng

1. Mở **Đề & Phân công thi** bằng tài khoản giảng viên. Tạo một đề nháp mới, chọn mẫu có sẵn của mình hoặc để **Không áp dụng mẫu**.
2. Tại **Tạo hoặc tùy chỉnh mẫu giám sát**, nhập tên, bật theo dõi ẩn trang và toàn màn hình, đặt giới hạn 2 và 1. Bật ghi nhận dán nếu cần. Lưu và áp dụng. Mẫu xuất hiện trong danh sách khi soạn đề tiếp theo. Cách sửa được hỗ trợ là lưu một bản mới. Hợp đồng CRUD cấp giảng viên quyền tạo/đọc mẫu, chưa cấp quyền cập nhật trực tiếp mẫu dùng chung.
3. Thêm câu hỏi với tổng điểm ít nhất 2. Bật tự động kết thúc, chọn tổng 3 cảnh báo, điểm trừ 2 rồi lưu. Ví dụ chuyển tab lần 3 và 4 tạo cảnh báo thứ nhất và thứ hai; lần chuyển tab thứ 5 hoặc lần thoát toàn màn hình thứ 2 có thể tạo cảnh báo thứ ba. WINDOW_BLUR, COPY_ATTEMPT, PASTE_ATTEMPT, gián đoạn và nhiều phiên chỉ để xem xét.
4. Đọc tóm tắt rồi công bố, phân công sinh viên. Snapshot lưu tại thời điểm công bố. Đề cũ đã công bố cần giữ chính sách cũ. Đề nháp đã có lịch hoặc lượt thi cũng bị khóa.
5. Sinh viên đọc quy định trước khi bắt đầu; trong lượt, số cảnh báo do server trả kèm claim hiện hữu, kể cả khi notification đã ACK. Sau reload hoặc có mạng trở lại, lần claim thành công cập nhật số chính thức. Mở Dashboard bằng phiên giảng viên riêng để theo dõi.
6. Để kiểm tra nhiều phiên, đăng nhập cùng sinh viên trong hai browser profile và mở cùng lượt. Kiểm tra số phiên trên Dashboard. Việc trình duyệt hoặc extension thay đổi tín hiệu focus/visibility là giới hạn của detector phía trình duyệt.

## Đối chiếu schema và mã nguồn

Database development có một mẫu tại thời điểm đọc. Đã thấy sáu constraint của V11: uq_warning_event, uq_warning_attempt, fk_warning_event_attempt, fk_attempt_trigger_warning, ck_attempt_forced_score và ck_attempt_status_v11. Không áp dụng migration trên development.

Các bảng và Bean hiện hữu gồm ProctoringPolicy, Exam, ExamAttempt, AttemptSession, ProctoringEvent, ProctoringWarning, Notification và ViolationReview. Quy định hiệu lực dùng JSON của đề. Detector dùng cùng cấu trúc event và DAO, mỗi mã không cần một bảng hoặc Bean riêng. AUTO_SUBMIT và điểm trừ dùng exam_attempts; dashboard là phép chiếu REST của dữ liệu đã commit.

| Phần thay đổi | Kết quả so với trước |
|---|---|
| ExamDao, ExamService, ExamServlet, exam/detail.jsp | Tạo mẫu từ đề nháp chưa có policy_id. Xem cờ, giới hạn và mức trừ ngay trên chi tiết. Đề đã công bố lấy giá trị cố định từ JSON. Service kiểm tra cả khi bỏ/đổi mẫu trong lúc enforcement đang bật. |
| ProctoringEventDao, proctoring/events.jsp | JSON_VALUE trả SQL NULL cho tên mẫu JSON null. Lịch sử ghi “Không áp dụng mẫu”; chi tiết review bỏ dòng tên mẫu thiếu. |
| AttemptService | Giải thích thu thập hành vi và phiên thi cho cả đề có và không có quy tắc cảnh báo. |
| ProctoringService, ProctoringWarningServlet, attempt/take.jsp, attempt-warnings.js | Claim giữ quyền và khóa lượt, kèm tổng warning MySQL và ngưỡng khi bật enforcement. Trang hiển thị số chính thức sau claim, kể cả khi không có banner mới. |
| VerifyAttempts.java, verify-attempt-browser.mjs | Kịch bản Edge thao tác form thật, tạo/chọn quy định, công bố, phân công, làm bài, reload và kiểm điểm trong MySQL. |

