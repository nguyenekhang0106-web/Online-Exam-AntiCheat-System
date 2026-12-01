# Audit 7E.5

[Ma trận đối chiếu cảnh báo trước 7G.1](anti-cheat-warning-audit.md) gồm popup chính thức, nhắc nhở AI và sự cố kỹ thuật.

Hai quy tắc chính thức dùng cùng bộ đếm và cùng ngưỡng kết thúc. Máy chủ gộp cặp chuyển tab/thoát fullscreen chồng lấn trong cửa sổ tương quan theo contract. Copy/cut trong vùng câu hỏi và paste khi bật chỉ được ghi để giảng viên xem xét.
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


## Focus Mode và cảnh báo trong trang thi

Trang chuẩn bị mở cửa sổ có tên theo đề bằng thao tác người dùng. Cửa sổ chứa khung cùng nguồn để cập nhật trang chuẩn bị, bài thi, xác nhận và lịch sử. Nếu trình duyệt chặn popup, cùng luồng mở ngay trong tab hiện tại. Trang chính báo trạng thái và đưa focus về cửa sổ đang mở. Khi đóng hoặc tải lại cửa sổ, trang chuẩn bị đọc lượt còn mở từ server. POST bắt đầu dùng guard của trang và kiểm tra lượt hiện có trong transaction.

Với đề theo dõi toàn màn hình, nút bắt đầu hoặc tiếp tục gọi Fullscreen API trên phần tử khung từ thao tác click. Khung giữ nguyên qua POST/303 và GET bài thi. Trình duyệt quyết định cho phép, giao diện đưa hướng dẫn ở đầu bài khi bị từ chối. Detector chỉ xét việc chuyển từ toàn màn hình đã quan sát được sang trạng thái thường trong trang bài thi còn hoạt động. Chuyển tiếp khi đóng/tải lại được loại khi pagehide xảy ra trước lượt gửi trì hoãn; trong lúc xin quyền camera, detector không suy diễn vi phạm từ chuyển focus hoặc fullscreen. Popup khôi phục toàn màn hình giải thích tín hiệu đang được kiểm tra.

Sau tín hiệu thoát fullscreen, popup chờ server xử lý và kiểm tra cảnh báo. Nếu lượt còn hoạt động, nút **Xác nhận và trở lại toàn màn hình** gọi API đồng bộ trong thao tác click, rồi mới gửi ACK sau khi phần tử thi thực sự vào fullscreen. Nếu trình duyệt từ chối, popup giữ nguyên và hiện nút thử lại. Nếu sinh viên đã quay lại fullscreen thì chỉ gửi ACK. Cảnh báo khác dùng xác nhận bình thường. Trạng thái buộc nộp đóng popup và chuyển sang kết quả của lượt.

Warning chính thức vẫn theo claim/ACK và số đếm của server. Response claim bổ sung ID cảnh báo, mã quy tắc và điểm trừ nếu enforcement bật. ID dùng gộp retry vào cùng dialog; claim hợp lệ tiếp theo có thể thêm nội dung vào dialog đang mở. Dialog có focus, hỗ trợ giảm chuyển động và ACK sau khi render. Tín hiệu AI và trạng thái kết nối giữ kênh riêng. Forced submission kết thúc dialog và tải trang terminal theo chính sách công bố điểm.

Lựa chọn chưa được server xác nhận ở cửa sổ thi có thể được lưu tạm bằng localStorage theo đường dẫn, ID lượt, ID câu và revision. Chỉ giữ ID phương án, có mốc hết hạn theo thời gian còn lại của bài. Khôi phục yêu cầu sinh viên kiểm tra và bấm Lưu, kể cả khi server đã có revision mới. Đáp án đã xác nhận vẫn do server giữ. Trình duyệt chặn hoặc xóa bộ nhớ cục bộ có thể làm mất phần chưa gửi; khi đó giao diện vẫn cho thử lưu trong trang hiện tại.

Header trang thi ghim sát đỉnh vùng cuộn chính toàn khung hình (`100dvh`), giữ đồng hồ hiện có, số cảnh báo từ máy chủ, tiến độ câu đã chọn và đã lưu, trạng thái kết nối, fullscreen và popover thông tin giám sát thu gọn. Đồng hồ chuyển màu khi còn 5 phút và 1 phút. Trên desktop, bố cục hai cột gồm sidebar điều hướng câu hỏi rộng 228–256 px bên trái (kèm thanh tiến độ phần trăm, lưới 5 cột đồng nhất có giới hạn chiều cao cuộn cho đề 100 câu và chú thích màu) cùng vùng câu hỏi chính chiếm toàn bộ diện tích còn lại; trên màn hình hẹp, bộ điều hướng ghim ngay dưới header và mở/đóng theo nhu cầu. Lưới câu hỏi phân biệt câu đang xem độc lập với trạng thái chưa trả lời, đã lưu, đang chờ đồng bộ và lưu lỗi; chân mỗi thẻ câu hỏi thu gọn trạng thái autosave và giữ nút lưu thủ công để thử lại khi cần. Tín hiệu chuyển tab vẫn được ghi nhận và áp dụng policy. Thông báo chính thức và buộc nộp tiếp tục dùng luồng cũ.

JSP của bài thi và cửa sổ thi tham chiếu CSS/JS bằng đường dẫn theo context và revision tính từ nội dung asset trong WAR. Module webcam chuyển cùng revision tới Face Monitor và Worker. Khi asset đổi, Edge tải URL mới kể cả khi cache còn tệp ở URL cũ. CSP và quyền của iframe giữ nguyên.

### Hiển thị giờ Việt Nam và nhận cảnh báo khi trở lại bài thi

Dashboard, lịch thi và phân công, lịch sử bài thi, cảnh báo, sự kiện và review hiển thị giờ Việt Nam (UTC+7). Giờ server nhận và giờ trình duyệt báo đều được chuyển từ UTC tại ranh giới trình bày. Ô thời điểm phân công và bộ lọc sự kiện có trường timeZone=VN để server chuyển ngược về UTC. Yêu cầu HTTP cũ thiếu trường này tiếp tục dùng quy ước UTC; dữ liệu, snapshot, deadline và timestamp trên WebSocket giữ UTC.

Trang thi hỏi claim ngay khi quay lại focus, hiển thị trở lại, nối mạng hoặc khi server đã nhận tín hiệu chuyển tab/thoát fullscreen. Các lần kiểm tra đồng thời được gộp và vẫn dùng lease/ACK. Review ghi rõ sự kiện nào liên kết với warning chính thức. Bản ghi INFO, số lần quan sát và dòng đánh giá vượt giới hạn là các thông tin độc lập với việc claim đã phát warning. Lượt theo policy cũ ngoài mốc kích hoạt được giải thích tại dòng trạng thái của sinh viên.

Mốc kích hoạt legacy chỉ kiểm soát việc tạo warning mới. Warning chính thức đã lưu và còn chờ hiển thị vẫn có thể được claim trong lượt còn hiệu lực, kể cả khi mốc cấu hình đã đổi. Warning đã ACK tiếp tục có trong lịch sử.

### Xác nhận cảnh báo và gợi ý bộ lọc đề

Trang thi giữ modal đến khi sinh viên bấm xác nhận. Fullscreen restore và phím Escape không xác nhận cảnh báo. Client gửi ACK từ nút xác nhận, giữ modal khi ACK gặp lỗi mạng, và hợp nhất các lần giao lại theo ID. Forced submission và hết lượt vẫn ưu tiên đóng trang thi. Các cảnh báo đã được phiên bản cũ ACK không phát lại.

Danh sách đề gợi ý tên như trước. Bộ lọc Ngân hàng và Chủ đề trong nội dung đề nháp dùng datalist lấy từ nguồn câu hỏi được phép dùng của đề, kể cả khi bộ lọc hiện tại không khớp. Mẫu seed mang tên Chính sách thử nghiệm hiển thị thành Chính sách giảng viên, còn đề không chọn mẫu hiển thị Không áp dụng mẫu. ID, nội dung chính sách và snapshot không đổi.
