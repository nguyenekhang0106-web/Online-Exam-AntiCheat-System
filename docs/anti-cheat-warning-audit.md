# Rà soát cảnh báo Anti-Cheat trước 7G.1

## Policy theo từng quy tắc

Giảng viên lưu `OFF`, `REMIND` hoặc `OFFICIAL` cho mất focus, copy, cut, paste, không thấy mặt và nhiều mặt trong phần **Kết thúc lượt theo cảnh báo** của đề nháp. Snapshot `warning_modes` ưu tiên hơn các cờ detector cũ của sáu mã. Với AI, webcam vẫn phải bật và chuỗi khung hình phải đạt số giây đã lưu. Rời khung sử dụng `NO_FACE`. Đề đã công bố thiếu `warning_modes` tiếp tục dùng hành vi cũ.

`OFF` không gửi sự kiện từ UI và server từ chối. `REMIND` hiển thị popup hổ phách, giữ event và Evidence khi được bật. `OFFICIAL` phát hành cảnh báo từ sự kiện đầu tiên đủ điều kiện, dùng popup đỏ và bộ đếm chung. Chỉ áp dụng điểm trừ và buộc nộp nếu giảng viên bật tự động kết thúc và đạt ngưỡng tổng. Server tuần tự hóa theo lượt, giữ cùng ID khi retry, chống chồng lấn focus/ẩn tab/fullscreen và áp dụng khoảng cách tối thiểu giữa hai cảnh báo cùng mã mới (1 giây cho browser/clipboard, bằng ngưỡng liên tục cho AI). Báo lỗi kỹ thuật không phát hành cảnh báo.

V13 mở rộng enum mã cảnh báo bằng cách nối sáu mã sau các mã cũ. Kiểu dữ liệu của snapshot giữ nguyên. Evidence chỉ nhận ảnh trong lượt còn hoạt động, nên sự kiện AI trực tiếp kích hoạt buộc nộp có thể không có ảnh; sự kiện và cảnh báo vẫn được lưu.

Đã đối chiếu form đề DRAFT, policy snapshot khi công bố, V1–V12, browser monitor, Face Worker, heartbeat, luồng claim/ACK của V10–V11, Evidence và REST/WebSocket. Phân loại dựa trên cách xử lý thực tế. `severity=INFO` trên bản ghi browser là mức ghi log, còn cảnh báo chính thức được xác định bằng liên kết `proctoring_warnings.source_event_id`.

| Mã hoặc tình huống | Phát hiện, policy và ngưỡng | DB và Evidence | Sinh viên trước → sau | Cảnh báo chính thức, điểm, buộc nộp | Giảng viên và giới hạn tần suất |
|---|---|---|---|---|---|
| TAB_HIDDEN | `visibilitychange`, ẩn 350 ms, focus bật. Vượt `max_tab_switches`. | Event browser và warning khi đủ điều kiện. | Popup đỏ giữ nguyên. | Có. Policy V11 bật tự động mới áp dụng ngưỡng tổng và điểm trừ. | Event, số lần, warning và chi tiết review. Debounce theo mã 1,5 s. |
| WINDOW_BLUR | Mất focus khi trang vẫn hiển thị sau 350 ms, cùng cờ focus. | Event browser. | Không popup. | Không. | Event, review. Ẩn trang hủy timer blur đang chờ. Debounce 1,5 s. |
| FULLSCREEN_EXIT | Rời phần tử fullscreen sau khi đã vào, debounce 350 ms, bỏ qua lúc xin quyền camera. Vượt `max_fullscreen_exits`. | Event browser và warning khi đủ điều kiện. | Giữ popup và xác nhận trở lại fullscreen, có thử lại. | Có, cùng điều kiện V11 như chuyển tab. | Event, warning, review. Debounce 1,5 s. |
| COPY_ATTEMPT | Copy trong vùng câu hỏi, ghi độc lập với mẫu. | Event browser, không lưu clipboard. | Quy định hiển thị trong trang thi. | Không. | Event/review, debounce 1,5 s. |
| PASTE_ATTEMPT | Paste trong vùng câu hỏi, cần `detect_paste`. | Event browser, không lưu clipboard. | Ghi nhận thao tác, không chặn dán. | Không. | Event/review, debounce 1,5 s. |
| CUT_ATTEMPT | Sự kiện `cut` do trình duyệt phát trong vùng câu hỏi, tương tự copy. | Event browser. Không đọc clipboard. | Thông tin giám sát cùng copy. | Không. | Event/review, debounce 1,5 s. |
| NO_FACE, kể cả rời khung | MediaPipe 0 mặt liên tục đủ số giây snapshot, webcam bật và cờ no-face bật. | Event browser. JPEG nếu policy và quota cho phép. | Trạng thái webcam → thêm popup hổ phách hướng dẫn vào khung và kiểm tra ánh sáng. | Không. | Số tín hiệu AI, sự kiện và liên kết ảnh. Một lần mỗi trạng thái đã xác nhận đến khi chuyển trạng thái hoặc chuỗi reset. |
| MULTIPLE_FACES | MediaPipe trên 1 mặt liên tục đủ số giây snapshot, webcam bật và cờ many-face bật. | Event browser. Cùng quy tắc JPEG. | Trạng thái webcam → thêm popup hổ phách hướng dẫn chỉ để một người trong khung. | Không. | Như NO_FACE. |
| NORMAL | MediaPipe thấy một mặt. | Chỉ cục bộ. | Trạng thái webcam. Hủy nhắc nhở đang chờ nếu mặt đã trở lại. | Không. | Không gửi. |
| CAMERA_READY, CAMERA_OFF | Stream bắt đầu/khôi phục, chưa bật hoặc dừng theo nút hiện có và policy webcam. | Event browser, không ảnh. | Khung webcam. | Không. | Trạng thái camera, Review. |
| CAMERA_INTERRUPTED, quyền bị từ chối/thu hồi, track kết thúc, mất khung | Vòng đời getUserMedia, track/video và timeout khung theo webcam hiện có. JS không thể suy ra mọi nguyên nhân phần cứng từ tín hiệu track. | `CAMERA_INTERRUPTED` nếu bộ điều khiển phát sự kiện; thiếu quyền khi khởi tạo có thông báo cục bộ. | Lỗi và thử lại ở khung webcam. | Không. | Trạng thái kỹ thuật nếu có event; không suy đoán mã nguyên nhân. |
| AI_UNAVAILABLE | Worker/khả năng chạy/timeout lỗi khi có quy tắc AI. | Event browser, không ảnh. | Trạng thái kỹ thuật trong khung webcam; dọn nhắc nhở AI. | Không. | Trạng thái kỹ thuật, Review. |
| CONNECTION_LOST / CONNECTION_RESTORED; HEARTBEAT_TIMEOUT | Online/offline, hoặc máy chủ đo thời gian liên lạc. Timeout sau 90 giây. | Event browser và/hoặc đối soát phiên phía server. | Trạng thái liên lạc và thử lại. | Không. | Dashboard, Review. Có thể có cả bản ghi browser lẫn server khi khôi phục. |
| CONCURRENT_SESSION_DETECTED | Hai phiên đăng nhập khác nhau liên lạc trong cửa sổ 90 giây. | Event server. | Xử lý hiệu lực phiên theo cơ chế hiện tại. | Không. | Dashboard, Review. |
| SESSION_REVOKED / EXPIRED / ACCESS_CHANGED | Máy chủ đối soát phiên và quyền. | Event vòng đời phiên. | Kết thúc quyền thao tác và cleanup. | Không. | Mã kỹ thuật theo nguồn server. |
| Autosave lỗi, media lỗi | Phản hồi lưu/tải, phiên hoặc kết nối; media có cơ chế làm mới URL khi phù hợp. | Không ghi event gian lận. | Trạng thái lưu/tải và nút thử lại theo luồng hiện có. | Không. | Thông tin kỹ thuật của luồng tương ứng. |

Hàng đợi browser giữ khóa sự kiện khi thử gửi lại. DB chống ghi lại cùng khóa và giới hạn 30 sự kiện/phút/lượt. Evidence giữ giới hạn một ảnh/phút, 30 ảnh/lượt. Mất khung hoặc khoảng trống trên một giây đặt lại chuỗi detector; lần tải lại chỉ nhắc khi một chuỗi mới đủ ngưỡng. Popup AI dùng trạng thái cục bộ đã qua ngưỡng, xác nhận chỉ đóng thông báo và không xác nhận lưu server. Popup chính thức ưu tiên và giữ claim/ACK. Hết giờ, nộp và thu hồi phiên đóng nhắc nhở. Các detector fullscreen và visibility có giới hạn riêng theo snapshot; popup giữ hai quy tắc độc lập.

## Đồng nhất cảnh báo chính thức

Sự kiện chuyển tab và thoát fullscreen vẫn được lưu riêng để đối chiếu giới hạn trong snapshot. Trong cùng lượt, nếu hai tín hiệu khác mã xảy ra cách nhau tối đa 400 ms và warning đối ứng được ghi trong 10 giây gần nhất, giữ warning đầu tiên. Chỉ gộp khi tín hiệu trước thực sự tạo warning; tín hiệu vượt ngưỡng duy nhất vẫn tạo warning. Hai ngưỡng và tổng số để buộc nộp giữ nguyên. Tương quan theo thời gian chỉ là xấp xỉ trong giới hạn Browser API. Khi không có thời điểm trình duyệt, không suy diễn hai sự kiện cùng thao tác.

ACK hết hạn trả HTTP 409 và trình duyệt giữ popup để lấy claim mới. Gửi lại token đã được xác nhận trả thành công mà không đổi thời điểm xác nhận. Token gắn với lượt và không cho xác nhận warning khác. Lỗi webcam ở bài bắt buộc hiển thị yêu cầu khôi phục và thao tác thử lại ngay trên panel.

Các đề đã công bố giữ nguyên snapshot và lịch sử. Policy hiện hành chỉ có hai mã cảnh báo chính thức trong V10. Mất focus, copy/cut/paste là tín hiệu đối soát; NO_FACE và MULTIPLE_FACES là nhắc nhở. Camera chỉ đếm mặt, một trường hợp bị che có thể dẫn đến NO_FACE nếu đủ ngưỡng nhưng không xác định được nguyên nhân hoặc ý định. Không có tín hiệu đáng tin cậy cho thao tác ngoài trang thi hay phím do hệ điều hành chặn.

Khoảng trống trong đợt audit ban đầu là thiếu nhắc nhở AI nổi bật, nhãn phân loại trên Review và sự kiện cut. Dashboard tách số tín hiệu AI, số cảnh báo và trạng thái kỹ thuật. Face detector chỉ đếm mặt, không phân loại che camera, quay đầu, đeo khẩu trang hoặc ánh sáng yếu.

Nếu cần chế tài AI trong tương lai, đề xuất một quy tắc opt-in riêng cho từng loại tín hiệu, với ngưỡng liên tục, điều kiện phục hồi, chế độ nhắc nhở mặc định và bước giảng viên xem xét trước khi áp dụng chế tài. Cần phê duyệt hợp đồng và đánh giá nhầm lẫn theo điều kiện thực tế trước khi xác định có cần thêm schema.

## Trạng thái nghiệm thu theo nhóm

- **PASS** · NO_FACE, MULTIPLE_FACES và khung hình bình thường bằng MediaPipe thật. Bộ máy timeline kiểm tra ngưỡng liên tục và khoảng trống nguồn. Popup Edge headless 390/768/1280/1920, không lặp trong một đợt. Bộ đếm giao diện và đối soát liên kết warning MySQL giữ nguyên. Điểm và buộc nộp tiếp tục dùng quy tắc chính thức trên server. Log `target/warning-audit-webcam-retry.log`.
- **PASS** · Camera giả lập bị từ chối, thiếu, bận, gián đoạn và thử lại. Kiểm tra ảnh JPEG, Dashboard/Review và cleanup camera/Worker. Mẫu tối, che một phần và góc nghiêng kiểm tra detector với ảnh mẫu, chưa suy rộng ra môi trường thực.
- **FAIL** · Nhánh kiểm tra webcam chạy Edge có giao diện dừng khi chờ webcam đang thi nhận khung hình. Nhánh Edge headless chạy qua được cùng bước. Log `target/warning-audit-webcam.log`.
- **PASS** · Focus Mode trên Edge headless dùng Fullscreen API thật. Từ chối/thử lại, xác nhận khi đã fullscreen, ba lần thoát sinh đúng ba warning, lần cuối buộc nộp và điểm trừ đúng. Cảnh báo thường, nộp thường và hết giờ đạt. Hai lượt headful lần lượt dừng khi chờ popup đầu và khi chờ AI thấy mặt. Log `target/warning-audit-focus-headless.log`, `target/warning-audit-focus.log` và `target/warning-audit-focus-retry.log`.
- **NOT RUN** · Camera vật lý, thu hồi quyền trên phần cứng thật, Escape vật lý, bộ ảnh khẩu trang chuyên biệt và reload ngay khi popup AI đang mở trong đợt audit ban đầu.

## Bổ sung V15

Xem [hợp đồng Anti-Cheat mở rộng](extended-anti-cheat-contract.md) cho phím tắt, tải lại và các quy tắc cửa sổ/phiên, bao gồm quy tắc nào có thể cộng cảnh báo chính thức và cách tách sự cố kỹ thuật. Hàng `CONCURRENT_SESSION_DETECTED` ở ma trận trên mô tả hành vi cũ và vẫn áp dụng với đề không bật các quy tắc đồng thời mới.
