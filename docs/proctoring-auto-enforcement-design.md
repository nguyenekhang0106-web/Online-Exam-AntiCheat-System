# 7E.4A · Thiết kế kết thúc lượt thi theo tổng cảnh báo

**Trạng thái:** chờ duyệt thiết kế và V11. Bản đối chiếu ngày 23/11/2026 trên `feature/exam-proctoring`, HEAD `5d7894d`, gồm cả phần review 7E.3 trong working tree. Các đoạn SQL dưới đây là đặc tả để rà soát.

## 1. Hành vi và phạm vi áp dụng

Giảng viên phụ trách đề cấu hình trên DRAFT. Đề xuất dùng đối tượng JSON `enforcement` gồm `version: 1`, `enabled`, `warning_limit` và `penalty_points`. ExamService xác thực khi sửa và khi công bố. ExamDao hiện dựng lại toàn bộ policy_snapshot_json trong UPDATE công bố; phải lấy phần cấu hình draft đã kiểm tra và đưa vào JSON mới trong cùng transaction publish. Các cờ focus/fullscreen và giới hạn từng loại vẫn lấy từ chính sách 7E.1. Có thể dùng chính JSON trên exams cho phần draft vì quyền sửa bị giới hạn theo trạng thái. Không cần đổi bảng mẫu proctoring_policies. Quyết định thực thi dùng snapshot bất biến của đề đã publish, không đọc mẫu hiện hành hoặc tham số cấu hình từ browser.

* Snapshot không có phiên bản mới tiếp tục cơ chế V10 (tối đa một cảnh báo mỗi quy tắc, giữ mốc ONLINE_EXAM_WARNINGS_FROM_UTC). Không tự nâng cấp đề công bố, kể cả lượt mới trên đề cũ. Lượt đã bắt đầu không đổi chính sách.
* Với đề mới có phiên bản 1, mỗi sự kiện đủ điều kiện sau giới hạn riêng tạo một cảnh báo. Đề xuất áp dụng cách đếm này cả khi tắt buộc kết thúc; khi tắt chỉ nhắc nhở. Ngưỡng tổng, điểm trừ để NULL khi tắt. Tạo đề mới mặc định tắt. Snapshot phiên bản lạ/hỏng phải báo lỗi cấu hình khi cấp lượt, không suy đoán hình phạt cho lượt có sẵn.
* Bật xử lý đòi hỏi ít nhất một quy tắc được bật với giới hạn nguyên không âm, ngưỡng tổng là số nguyên dương trong miền INT và mức trừ là số điểm tuyệt đối, tối đa hai chữ số thập phân, từ 0 đến điểm tối đa thực nhận. Từ chối vượt miền, phần lẻ ngưỡng và dữ liệu mơ hồ. Kiểm tra lại sau sửa tập câu và tại publish dưới khóa đề. FIXED dùng tổng điểm các câu đã chọn; RANDOM dùng số cần rút nhân trọng số đồng nhất của nguồn hợp lệ. Ví dụ 40/50 thì kiểm tra trên 40 câu. Đề thiếu câu hoặc chưa xác định được thang điểm chưa thể công bố.

| Sự kiện mới theo thứ tự server nhận | Số lần hợp lệ của loại | Tổng cảnh báo với ngưỡng tổng 3 |
|---|---:|---|
| TAB_HIDDEN lần 1 và 2 | 1, 2 | 0 |
| TAB_HIDDEN lần 3 | 3 > 2 | 1 |
| FULLSCREEN_EXIT lần 1 | 1 | 1 |
| FULLSCREEN_EXIT lần 2 | 2 > 1 | 2 |
| TAB_HIDDEN lần 4 | 4 > 2 | 3, kết thúc trong transaction này |

## 2. Dữ liệu hiện tại và SQL dự thảo V11

Trong repository hiện có V1–V10. V8 thêm chế độ rút câu, V9 thêm phân công công khai và lớp hành chính, V10 thêm warning, notification tương ứng và lease hiển thị. V6 giữ sự kiện và review của con người. exam_questions là nguồn đề; attempt_questions, attempt_option_orders cố định phần thi từng lượt; attempt_answers.awarded_points giữ điểm từng câu. V5 có total_score, max_score, percentage, passed, graded_at, submitted_at và submit_reason. Hiện total_score nhận tổng điểm gốc; chưa có đồng thời ba giá trị gốc, phạt, cuối hoặc FK tới warning kích hoạt. grade_adjustments lưu điều chỉnh bởi người chấm. notifications quản lý người nhận, còn audit_logs ghi tác nhân và hành động.

Đề xuất mở rộng hai bảng, không thêm bảng điểm hay bộ đếm tổng. Trình tự logic dưới đây lược các tên index/FK cần đối chiếu bằng SHOW CREATE TABLE trên bản sao. Mỗi dòng warning có tối đa một notification như V10; một event tạo 0 hoặc 1 warning trên mọi phiên bản.

```sql
-- Phần cảnh báo. <old_pair_index> là tên index UNIQUE thực tế của V10.
ALTER TABLE proctoring_warnings
  ADD UNIQUE KEY uq_warning_event (source_event_id),
  ADD UNIQUE KEY uq_warning_attempt (id, attempt_id),
  ADD INDEX ix_warning_rule (attempt_id, rule_code),
  ADD CONSTRAINT fk_warning_event_attempt FOREIGN KEY (source_event_id, attempt_id)
    REFERENCES proctoring_events (id, attempt_id);
-- Chỉ sau khi kiểm tra index thay thế cho FK attempt_id:
ALTER TABLE proctoring_warnings DROP INDEX <old_pair_index>;

-- Phần kết quả. Tổng cuối tiếp tục nằm ở total_score.
ALTER TABLE exam_attempts
  DROP CHECK ck_exam_attempts_6,
  ADD CHECK (status IN ('IN_PROGRESS','SUBMITTED','AUTO_SUBMITTED',
                        'FORCED_SUBMITTED','CANCELLED','INVALIDATED')),
  ADD raw_score DECIMAL(9,2) NULL,
  ADD penalty_score DECIMAL(9,2) NULL,
  ADD trigger_warning_id BIGINT NULL,
  ADD CONSTRAINT fk_attempt_trigger_warning FOREIGN KEY (trigger_warning_id,id)
    REFERENCES proctoring_warnings (id,attempt_id),
  ADD CHECK (status <> 'FORCED_SUBMITTED' OR (
    submit_reason IS NOT NULL AND submit_reason='PROCTORING_THRESHOLD'
    AND submitted_at IS NOT NULL AND graded_at IS NOT NULL
    AND trigger_warning_id IS NOT NULL AND raw_score IS NOT NULL
    AND penalty_score IS NOT NULL AND total_score IS NOT NULL
    AND max_score IS NOT NULL AND percentage IS NOT NULL AND passed IS NOT NULL
    AND raw_score BETWEEN 0 AND max_score AND penalty_score BETWEEN 0 AND max_score
    AND total_score=GREATEST(0,raw_score-penalty_score)));
```

V11 cần thử FK hai chiều trên InnoDB 9.6. Lượt được tạo trước với trigger_warning_id NULL, warning được insert tiếp, sau đó mới cập nhật kết quả lượt. Dùng RESTRICT, không cascade. Không cần ordinal lưu thêm ở bản tối thiểu: dưới khóa lượt COUNT(*) sau khi insert là số thực tế; lịch sử dùng ROW_NUMBER theo id trong lượt. Các lần tạo trong cùng lượt phải tuần tự qua khóa này. Với dữ liệu V10, ID chỉ biểu diễn thứ tự ghi nhận lịch sử. Claim, ack, đọc thông báo, retry hoặc quyết định review không làm tăng COUNT. Không xóa warning để điều chỉnh kết quả.

**Chuyển đổi:** chụp bản sao và kiểm số hàng, ID, liên kết notification, claim_token/claim_until/displayed_at, điểm và snapshot cũ. Kiểm GROUP BY source_event_id HAVING COUNT(*)>1, sự kiện khác lượt/khác mã, FK thiếu, index V6 (id,attempt_id) và tên index V10. Bất thường thì dừng trước DDL; không tự sửa lịch sử. Giữ nguyên notification/claim/ack, không phát lại hoặc sinh bù từ event cũ. Hàng cũ giữ raw_score và penalty_score NULL; hiển thị điểm lịch sử đã lưu, không suy diễn điểm gốc nếu có điều chỉnh. Lượt chấm mới thường/timeout ghi raw_score=total_score, penalty_score=0. Điểm gốc và penalty khi kết thúc là dữ liệu kiểm toán bất biến.

Diễn tập trước trên bản sao V10 có dữ liệu. DDL MySQL tự commit; chặn writer, kiểm từng bước và đối chiếu lại trước mở traffic. Kiểm tra lại phiên bản kế tiếp ở thời điểm chuẩn bị migration. Chỉ bật cấu hình phiên bản mới sau khi mọi instance đọc được trạng thái mới. Nếu quay lại phiên bản cũ trước khi phát sinh warning lặp, đối chiếu bản sao rồi mới phục hồi; sau khi có dữ liệu mới phải tắt phát hành đề mới và sửa tiến, khôi phục index V10 sẽ xung đột và downgrade có thể ẩn kết quả. Không chạy lại seed.

## 3. Transaction, kết thúc lượt và điểm

1. ProctoringService.receive tiếp tục là điểm vào. AuthenticationFilter kiểm tra phiên, CSRF; Service kiểm lại người dùng hoạt động, vai trò STUDENT và sở hữu lượt, code được hỗ trợ. Chỉ server được yêu cầu kết thúc do ngưỡng. Mọi writer dùng cùng hàng attempt FOR UPDATE và thứ tự khóa nhất quán với start, save, submit, expiry, review; đọc giờ UTC của DB sau khi lấy khóa. Khi deadlock, rollback toàn bộ rồi retry giới hạn bằng cùng khóa sự kiện.
2. Kiểm idempotency (attempt_id,client_event_id) và payload trước kiểm trạng thái. Retry giống hệt sau terminal trả trạng thái đã chốt, khác payload báo conflict. Event mới sau terminal bị từ chối. Trong hạn mới được nhận event để xử lý. Khi đã tới deadline dưới khóa, ưu tiên TIMEOUT và đường chấm hết giờ; không ghi warning gây phạt ở ranh giới này.
3. Insert event với nguồn do route server gán. Đếm đúng mã và nguồn BROWSER dưới khóa, trong cùng connection READ COMMITTED. Chỉ TAB_HIDDEN và FULLSCREEN_EXIT được bật với giới hạn hợp lệ. Nếu count > giới hạn, tra source_event_id, ghi notification + warning; snapshot legacy vẫn kiểm cặp attempt/rule dưới khóa. Với bản mới không dùng điều kiện “đã có warning cùng rule”. Không tái đánh giá để ghi khi mở lịch sử.
4. Đếm warning của lượt ngay sau insert. Khi enabled và count >= warning_limit, trước commit phải hoàn tất chấm. Trạng thái IN_PROGRESS nhìn thấy cùng count đã vượt ngưỡng từ transaction trước là sai invariant: ghi nhận sự cố, chặn xử lý tự động ngoài quy trình phục hồi; không phạt tiếp theo số cộng dồn thiếu nhất quán.
5. Tách thao tác chung từ AttemptService.finish/AttemptDao.grade thành hàm nhận Connection hiện tại và nguyên nhân STUDENT_SUBMIT, TIMEOUT hoặc PROCTORING_THRESHOLD. Không gọi submit mở transaction lồng. Giữ cách chấm ALL_OR_NOTHING trên câu và lựa chọn đã cố định, câu trống được 0 theo quy tắc hiện tại. Cộng điểm bằng BigDecimal; final=max(0,raw−penalty), percentage=100×final/max làm tròn HALF_UP hai chữ số; passed so với ngưỡng đỗ như hiện tại. 25/40 trừ 5 → 20/40, 50%; 3/40 trừ 5 → 0/40, mức phạt cấu hình vẫn ghi 5. Không phân bổ điểm trừ vào từng câu.
6. UPDATE attempt WHERE status='IN_PROGRESS', bắt buộc ảnh hưởng đúng một hàng. Ghi raw, penalty, total cuối, max, percentage, passed, trạng thái FORCED_SUBMITTED, reason, ID warning kích hoạt và hai timestamp chung. Audit ATTEMPT_FORCED_SUBMIT do hệ thống (actor NULL), target attempt, detail chứa phiên bản và bản sao cấu hình hiệu lực, ID warning/event, tổng warning, điểm trước/sau. Snapshot đề và FK là đường truy vết. Lỗi chấm, ghi điểm, notification hay audit rollback cả event mới, warning, điểm từng câu và trạng thái. Chỉ phản hồi sau commit. Không lập worker chấm sau.

| Tranh chấp | Kết quả cần bảo đảm |
|---|---|
| Hai event khác nhau gần ngưỡng, hai tab | Writer lấy khóa, kiểm tra và commit trước quyết định thứ tự; writer sau đọc lại terminal. Cùng event chỉ có một warning. |
| Autosave cạnh tranh | Save lấy khóa và commit trước thì đáp án đó được chấm. Nếu kết thúc commit trước, save mới bị chặn; JS bị tắt hoặc gửi HTTP trực tiếp cũng vậy. |
| Submit tay, expiry worker, event | Chỉ một kết quả terminal. Nộp trước hạn thắng thì SUBMITTED; tại/sau deadline thì AUTO_SUBMITTED; event hợp lệ đạt ngưỡng trước hạn thắng thì FORCED_SUBMITTED. Request sau trả trạng thái bền vững. Thời điểm client bấm không quyết định. |
| Mạng mất sau commit, browser retry | Client có thể chưa thấy warning cuối. GET trạng thái/heartbeat khi nối lại dẫn sang trang kết thúc; claim/ack không phải điều kiện chấm. Mất phản hồi trước commit được xử lý qua idempotency. |

## 4. Dữ liệu browser, công bằng và review

Chỉ hai tín hiệu BROWSER nói trên là đầu vào chính sách, có thể phát sinh ngoài ý muốn. WINDOW_BLUR hay COPY/PASTE chỉ lưu theo quy tắc hiện có. HEARTBEAT_TIMEOUT là DERIVED, concurrent session và thu hồi phiên là SERVER. CONNECTION_LOST/RESTORED chỉ mô tả liên lạc. Không suy ra thêm tab exit từ blur, timeout hay mất heartbeat. Session revoked làm mất quyền gửi; không tự biến thành terminal bị phạt. Một client tắt detector có thể không gửi tín hiệu; backend chỉ bảo đảm chặn ghi sau terminal.

**Đề xuất cần duyệt về event đến muộn.** Browser 7B có hàng đợi khi offline. Tránh phạt một loạt khi mạng vừa trở lại: đề xuất chỉ đếm event trực tuyến kèm lease ngắn do server cấp theo lượt và phiên; xác minh còn hạn bằng giờ DB lúc nhận. Event tồn hàng đợi do mất mạng hoặc thiếu lease hợp lệ chỉ lưu lịch sử, ghi thuộc tính eligibility và lý do do server quyết định trong detail_json. Không gắn lease mới cho event tồn, không log token. Khi đếm dùng cùng predicate eligibility, không COUNT mọi event BROWSER như V10. Retry event đã commit vẫn idempotent. Lease không xác minh sự thật vật lý của thao tác. Cần chốt TTL, dung sai mạng, cách tái cấp qua heartbeat và ngữ nghĩa khi nhiều tab báo dấu hiệu tương tự với các ID khác nhau; unique source chống retry, không chứng minh hai event khác ID là hai hành vi vật lý khác nhau. Trước khi duyệt, không bật phạt thật trên mô hình hàng đợi này.

ReviewService 7E.3 tiếp tục chỉ thêm quyết định trên event thuộc đề phụ trách. FALSE_POSITIVE không sửa raw, warning, deadline hoặc điểm cuối. Đề xuất bước sau: người có thẩm quyền xác minh lại chuỗi cảnh báo, ghi quyết định điều chỉnh có lý do, liên kết review, người duyệt, điểm cũ/mới và thời điểm; transaction kiểm tra sửa đồng thời, audit và tính lại kết quả được chọn theo điểm hiệu lực. V5 bắt buộc grade_adjustments.attempt_question_id NOT NULL. Điều chỉnh phạt ở cấp lượt cần thiết kế bản ghi điều chỉnh riêng trong bước sau; gán vào một câu bất kỳ sẽ làm sai lịch sử chấm. Giữ bản ghi kết thúc gốc để kiểm toán; không mở lại lượt cũ. Nếu được duyệt thi lại, cấp quyền cho lượt mới theo quy trình riêng. Chưa thiết kế quyền reviewer độc lập hoặc triển khai phúc khảo ở 4A.

## 5. Rà soát trạng thái, giao diện và phạm vi file 4B

| Vị trí hiện tại | Thay đổi cần thực hiện và xác minh |
|---|---|
| AttemptDao.grade (dòng 155 tại HEAD) | Thay boolean timedOut bằng nguyên nhân rõ ràng tại nơi dùng chung; ghi kết quả một lần và giữ điểm từng câu. |
| AttemptDao.history (171, 173) | Cả biểu thức eligible lẫn ORDER BY của ROW_NUMBER phải nhận ba trạng thái đã chấm kèm graded_at. FIRST giữ attempt_no nhỏ nhất; LATEST lớn nhất; HIGHEST so total_score cuối, hòa thì attempt_no nhỏ. Không dùng điểm để đổi nghĩa FIRST/LATEST. Giữ chính sách IMMEDIATE/AFTER_CLOSE/MANUAL và phạm vi sở hữu. |
| AttemptService.submit (116) | Retry an toàn cho cả ba trạng thái hoàn tất. start/resume, paper, save, expiry/AttemptExpiry chỉ thao tác lượt đang mở. Lượt forced dùng một lượt; giữ cơ chế chặn khi có CANCELLED/INVALIDATED chưa chốt hoặc nhiều phân công hợp lệ. |
| app-shell-start.jspf (12, 32), VerifyAttempts.java | Thêm badge/nhãn cho FORCED_SUBMITTED, kiểm cả hai trạng thái cũ. Đây cùng hai class trên là các vị trí so khớp literal SUBMITTED/AUTO_SUBMITTED tìm được trong source runtime; VerifyAttempts là fixture. |
| AttemptSessionDao, AttemptContactService, ProctoringEventDao, ProctoringService, ExamDao | Rà mọi nhánh IN_PROGRESS. Heartbeat chỉ cấp lease cho lượt còn mở, ngừng detector khi terminal; không revoke toàn bộ login. Dashboard/lịch sử, review, thống kê và quyền đóng đề cần nhận diện đã hoàn tất. Không nới điều kiện ghi chỉ để hiển thị. |
| ExamServlet, ExamService, ExamDao, exam/detail.jsp | Trang teacher/exams cho sửa ba trường trên DRAFT, mô tả cách đếm và ví dụ. Hiển thị chính sách cố định sau publish. Chỉ chủ đề hợp lệ, POST có CSRF, audit thay đổi cấu hình. |
| AttemptServlet, AttemptHeartbeatServlet, ProctoringEventServlet, attempt/start.jsp, take.jsp, confirm.jsp, history.jsp, attempt*.js, browser-proctoring.js | Hiển thị quy tắc, giới hạn từng hành vi, ngưỡng tổng và điểm trừ trước khi bắt đầu. Trong bài hiển thị tổng từ server, ví dụ 2/3, độc lập việc đã claim banner. Bổ sung phản hồi terminal có cấu trúc bên cạnh 201/204 hiện có; save/submit/heartbeat/reload cũng nhận biết terminal. Dừng retry save, chỉ rõ đáp án lưu thành công mới được chấm; trang kết thúc nói rõ lý do, điểm chỉ hiện khi quyền công bố cho phép. |
| ProctoringWarningDao/Servlet, ViolationReviewDao, ReviewService, warnings.jsp, reviews.jsp, review-detail.jsp | Lịch sử theo lượt/ordinal, nguồn và ngưỡng; phân trang cảnh báo lặp. Giáo viên thấy raw, penalty, final, review và warning kích hoạt của đề phụ trách. Claim/ack vẫn có lease, lịch sử luôn đọc lại được kể cả warning cuối. |
| Bean/DTO | ExamAttempt bổ sung rawScore, penaltyScore, triggerWarningId. Exam dùng JSON hiện có; ProctoringPolicy chỉ cần đổi nếu duyệt cấu hình dùng chung theo template. Dùng DTO policy/kết quả cho tầng Service/View; cảnh báo đang ánh xạ qua DAO. Không cần thêm trường vào Bean câu hỏi, lựa chọn hay review. |

## 6. Kịch bản nghiệm thu 4B

Chạy trên MySQL 9.6 cô lập đã kiểm tra schema và port, Tomcat 10.1 thật, hai phiên STUDENT và một TEACHER. Dùng barrier/khóa DB để ép từng thứ tự thay vì dựa vào sleep. Quan sát cả HTTP và SELECT sau commit bằng connection độc lập.

1. Diễn tập V10→V11 với warning đã ack, đang claim và lịch sử đã chấm. So ID, snapshot, điểm, thời gian, notification và số bản ghi trước/sau; bắt fixture sai FK/nguồn trước DDL. Kiểm tra lượt cũ đang thi và lượt mới trên đề cũ.
2. Kiểm biên giới hạn 0/1/2, tổng 1/3, penalty 0, vượt max, quá hai chữ số thập phân, thiếu quy tắc, sai quyền, CSRF và sửa đề đã publish. FIXED và RANDOM 40/50 có đúng thang điểm của 40 câu.
3. Chạy chuỗi trong bảng mục 1, kiểm đúng 3 warning, 3 notification, 3 event nguồn phân biệt và một lần forced. Replay đồng thời cùng UUID, gửi hai event khác nhau; xác minh trạng thái và số hàng. Khi tắt auto, lượt tiếp tục dù vượt ngưỡng. Reload lịch sử không thêm warning.
4. Kiểm từng nguồn, blur + hidden, timeout, mạng mất/phục hồi, event đến trễ, lease cũ, browser clock lệch, logout/revocation. Thử hai tab và reconnect sau khi warning cuối đã commit; không lấy việc xem banner làm điều kiện kết thúc.
5. Ép từng thứ tự của save–force, submit–force, timeout–force, submit–timeout. Kiểm answered revision, awarded_points, submitted_at, attempt.status, số audit và tổng điểm. Thử deadline đúng bằng giờ kiểm tra. Sau terminal gửi POST save trực tiếp, mở lại take/confirm, thử retry submit.
6. Chấm 25−5=20 và 3−5=0, câu trống, nhiều đáp án ALL_OR_NOTHING, pass tại biên làm tròn. Hai sinh viên, FIRST/LATEST/HIGHEST và hòa điểm, release MANUAL/AFTER_CLOSE, giới hạn số lượt, đề cấp theo V9, dữ liệu CANCELLED/INVALIDATED hiện hữu.
7. Tiêm lỗi ở insert warning, notification, giữa các lần ghi awarded_points, update terminal và audit; đối chiếu rollback toàn bộ. Retry thành công đúng một lần. Review bác bỏ nghi vấn không đổi điểm. Test ownership và student không thể tự chọn nguyên nhân/điểm phạt.
8. Chạy Maven, suite VerifyPolicyEvaluation, VerifyAttempts, smoke-test, Edge hai tab/profiles ở 390/1280 px. Kiểm cả UI cũ 7A–7E.3, autosave offline, form submit, lịch sử giáo viên/sinh viên và ẩn điểm/đáp án đúng theo release.

**Nghiệm thu 4A:** đã đối chiếu tĩnh source, schema, ràng buộc và ví dụ nghiệp vụ. Các test tự động và runtime cho V11/forced đều NOT RUN. Trước 4B cần duyệt V11, cách chuyển phiên bản, nguồn cấu hình draft, quy tắc khi tắt, cách nhận diện/loại event đến muộn và giới hạn của tín hiệu nhiều tab. Cần thống nhất quy trình giải quyết cảnh báo sai trước khi cho phép sử dụng thực tế. Phần điều chỉnh điểm sau review có thể tách thành giai đoạn riêng.
