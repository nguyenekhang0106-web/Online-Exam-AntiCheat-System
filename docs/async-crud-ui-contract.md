# UX.1 · Lưu đề thi tại chỗ

## Đường đi của một lần lưu

Trang giảng viên dùng cùng URL `/teacher/exams` cho các thao tác dưới đây. Trước UX.1, thành công luôn trả 303 tới chi tiết đề; lỗi cấu hình enforcement trả lại JSP chi tiết với 400 hoặc 409; xung đột đóng/lưu trữ trả JSP với 409; trùng lịch forward sang JSP xác nhận trước khi ghi. Các lỗi khác dùng mã lỗi của Servlet. Script khôi phục cuộn sau chuyển trang không giữ được bản nháp trong các form khác.

| Nút và action POST | ExamService | Cập nhật sau commit |
|---|---|---|
| Tạo đề · create | create | Điều hướng tới đề mới; lỗi giữ nguyên danh sách, bộ lọc và bản nhập |
| Lưu cấu hình · edit | edit | Tiêu đề, cấu hình, chế độ chọn câu và tóm tắt, mẫu giám sát, lịch có tên đề |
| Lưu quy định · enforcement | enforcement | Form ngưỡng, điểm trừ và tóm tắt chính sách |
| Lưu và áp dụng mẫu · customizePolicy | customizePolicy | Danh mục mẫu, cấu hình đang áp dụng, các cờ và ngưỡng |
| Thêm, lưu, loại câu · add/revise/remove | item | Câu và phiên bản, thứ tự, điểm, tổng nguồn, bộ chọn và điều kiện công bố |
| Tạo, cập nhật, thu hồi lịch · assign/reschedule/cancel | assign | Lịch đã lưu và nút thu hồi. Form theo đối tượng và accordion vẫn ở nguyên vị trí |
| Công bố, đóng, lưu trữ · PUBLISHED/CLOSED/ARCHIVED | transition | Điều hướng một lần để lấy trạng thái mới, snapshot và tập thao tác được phép |

Tạo đề dùng CSRF. Các POST còn lại dùng cả CSRF, ID đề và stamp. ID phiên bản câu hỏi là đối tượng của thao tác item; stamp kiểm soát thay đổi cho toàn đề. Trang danh sách chỉ có thao tác ghi tạo mới. Bộ lọc và phân trang là GET.

## Hợp đồng HTTP

Các file phía server là `ExamServlet.java`, `ExamService.java`, `ExamDao.java` và `AuthenticationFilter.java`. Phía giao diện gồm `exam/list.jsp`, `exam/detail.jsp`, `exam/schedule-warning.jsp`, `assets/js/async-form.js` và `assets/css/app.css`. Các vùng dùng lại `keys.jspf`, `config.jspf` và `calendar.jspf`. Runner gồm `verify-enforcement.ps1`, `VerifyAttempts.java` và `verify-attempt-browser.mjs`.

* Form truyền thống hoạt động bằng PRG. `async-form.js` chỉ bắt submit của form có `data-exam-write` trong main. Dữ liệu mã hóa URL giữ cả button submit, CSRF và các hidden input. Một lần ghi trên trang được xử lý tại một thời điểm.
* Header `X-Partial-Update: exam-form` chọn định dạng. Sau commit, POST trả JSON gồm `examId` và `stamp` dạng chuỗi số. Stamp của mutation lấy từ khóa sinh bởi chính INSERT audit trong transaction. Client gửi GET theo URL hiện tại, giữ bộ lọc, thêm `part=<action>&expected=<stamp>`. Servlet kiểm tra quyền qua luồng detail và đối chiếu phiên bản trước khi trả vùng HTML cùng header `X-Exam-Fragment`.
* JSP detail render vùng có `data-exam-region` từ cùng markup dùng cho trang đầy đủ. JSON cho cả cấu trúc UI sẽ buộc JavaScript lặp lại logic hiển thị, quyền sửa và escaping. Thay toàn bộ main khiến form khác mất trạng thái. Fragment giữ phần này ở JSP. Không cần thư viện phía client. Dashboard vẫn dùng bộ điều phối REST/WebSocket riêng.
* Khi trùng lịch, server trả phần nội dung của schedule-warning.jsp với header `X-Exam-Warning: overlap`. Giảng viên phải chọn xác nhận thì mới gửi POST mang confirmOverlap. Service tiếp tục kiểm tra stamp và quyền.
* Client đọc lỗi theo HTTP status. 409 giữ dữ liệu và cho mở bản chính thức trong tab mới. Mất phản hồi của POST có kết quả chưa xác định. Khi POST đã xác nhận commit và GET thất bại, nút **Đồng bộ lại** chỉ gửi GET cho stamp đã ghi. Nếu một phiên khác đã ghi tiếp hoặc người dùng vừa sửa thêm, đối chiếu qua tab mới. Hết phiên đưa người dùng về login.
* Baseline của trường nhập được giữ trong bộ nhớ. Trước khi thay vùng, so sánh giá trị gốc với bản mới. Khi giá trị gốc thay đổi, giữ bản nhập và stamp cũ của form, yêu cầu đối chiếu. Các form không xung đột nhận stamp do chính transaction trả về. Các thay đổi từ phiên khác xảy ra sau đó vẫn bị khóa kiểm tra tại Service.
* Khi mở rộng sang module khác, cần xác định khóa đối tượng, stamp, quyền ghi, action cần điều hướng, vùng phụ thuộc và trường dữ liệu gốc trước khi đăng ký form. Cơ chế hiện tại dùng action và kiểu dữ liệu của trang đề thi.

## Tự kiểm tra

Từ PowerShell ở gốc repository, với `JAVA_HOME` trỏ tới JDK:

```powershell
.\mvnw.cmd clean package
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1 -ExamUiOnly
```

Bỏ `-ExamUiOnly` để chạy cả hồi quy lượt thi, giám sát và khởi động lại Tomcat. Cả hai chế độ tạo datadir MySQL riêng dưới target, kiểm tra cổng 13367 và đối chiếu datadir trước khi nạp fixture.

Mở một đề nháp có câu hỏi của giảng viên. Trong DevTools, bật Preserve log và lọc Network theo Fetch/XHR. Nhập thử tên đề rồi để nguyên; kéo xuống và thêm câu, đổi điểm, loại câu. Kiểm tra tổng điểm, chuỗi POST/GET, vị trí cuộn và tên đề đang nhập. Mở cùng đề trong hai tab; lưu ở tab đầu rồi thử lưu bản cũ ở tab sau. Tab sau phải giữ dữ liệu và hiện xung đột. Công bố thử trên đề dành cho kiểm thử, rồi tạo/cập nhật/thu hồi lịch với từng nhóm đối tượng.
## Ngân hàng câu hỏi, câu hỏi và tài khoản

Form ghi tại chỗ dùng `data-crud-write` và nằm trong một `data-crud-region`. Script dùng chung `assets/js/async-form.js` gửi đúng URL của nút được bấm, gồm cả `formaction`, cùng CSRF và version của form. Servlet thực hiện validation, kiểm tra quyền và transaction qua service hiện có.

Với header `X-Partial-Update: crud-form`, POST thành công trả 204. Client đọc lại URL hiện tại bằng GET và kiểm tra `X-CRUD-Region` trước khi thay vùng tương ứng. Trang tìm tài khoản giữ nguyên form lọc bên ngoài vùng danh sách. GET cung cấp version mới cho lần sửa tiếp theo. Khi đã nhận 204 nhưng GET thất bại, nút **Đồng bộ lại** chỉ thực hiện GET. Khi chưa xác định được POST đã commit hay chưa, người dùng có thể mở dữ liệu hiện tại ở tab khác để đối chiếu.

Tạo mới có đích đến riêng qua `X-CRUD-Location`. Sau khi tạo câu hỏi hoặc ngân hàng, mở chi tiết bản ghi mới. Sau khi tạo tài khoản, mở danh bạ theo luồng quản trị hiện có. Mở bản ghi, đổi trang tìm kiếm và chuyển sang màn hình phân quyền dùng liên kết thông thường. Khi JavaScript bị tắt, servlet vẫn xử lý POST và redirect theo luồng JSP có sẵn.

Để kiểm tra, chạy `scripts/verify-enforcement.ps1 -ExamUiOnly` bằng PowerShell sau khi build WAR. Dùng `-CatalogRegression` trong một lần chạy riêng để kiểm tra quyền, versioning và transaction của tài khoản và danh mục trên MySQL cô lập.

## UX.4 · Danh mục và tổ chức đào tạo

Áp dụng trực tiếp nền tảng `data-crud-write` / `data-crud-region` / `X-Partial-Update: crud-form` (không tạo lớp AJAX riêng) cho toàn bộ module tổ chức đào tạo hiện có trong mã nguồn (lưu ý: bảng/module `khoa` và `ngành` chưa tồn tại trong schema V1–V11 và mã nguồn Java nên không tự tạo mới):

| Module | Servlet & JSP | Vùng cập nhật (`X-CRUD-Region`) | Hành vi tại chỗ / điều hướng |
|---|---|---|---|
| Môn học (`subjects`) | `SubjectManagementServlet.java`, `academic/subject-form.jsp`, `academic/subject-detail.jsp` | `subject-form`, `subject-detail` | Tạo mới chuyển sang chi tiết (`X-CRUD-Location`); sửa cập nhật `version` tại chỗ; lưu trữ cập nhật badge `ARCHIVED` tại chỗ, trả `409 text/plain` nếu còn lớp học phần/ngân hàng/đề tham chiếu. |
| Chủ đề (`topics`) | `QuestionCatalogServlet.java`, `question/form.jsp`, `question/detail.jsp` | `catalog-form`, `catalog-detail` | Mở `data-crud-write` cho `topics`; `ui.js` gắn lại bộ lọc `select[data-topic-parent]` theo sự kiện `crud:updated`. |
| Lớp hành chính & thành viên (`classes`, `class_students`) | `SchoolClassServlet.java`, `academic/class-form.jsp`, `academic/class-detail.jsp` | `class-form`, `class-detail` (đa phần `data-crud-part`: `header`, `join`, `roster`) | Giữ nguyên `class-filters.jspf` bên ngoài vùng thay thế nên không mất bộ lọc/từ khóa đang nhập khi thêm sinh viên theo mã, rời lớp, quay lại lớp hoặc lưu trữ lớp; giữ focus và vị trí cuộn theo `data-row-key`. |
| Lớp học phần & phân công giảng viên (`offerings`) | `OfferingManagementServlet.java`, `academic/offering-form.jsp`, `academic/offering-detail.jsp` | `offering-form`, `offering-detail` | Tạo mới chuyển sang chi tiết (`X-CRUD-Location`); sửa/phân công lại giảng viên cập nhật `version` tại chỗ; đóng lớp học phần cập nhật vùng đầu trang tại chỗ, giữ bảng sinh viên bên dưới nguyên vẹn. |
| Ghi danh (`enrollments`) | `EnrollmentServlet.java`, `academic/enrollment-form.jsp`, `academic/enrollment-detail.jsp` | `enrollment-form`, `enrollment-detail` | Tạo mới chuyển sang chi tiết (`X-CRUD-Location`); ghi danh trùng trả `409 text/plain` tại chỗ; thu hồi/hoàn tất cập nhật trạng thái tại chỗ và giữ nguyên bảo vệ `409` khi học phần đã gắn đề thi hoặc sinh viên đã có lượt thi. |

## UX.5 · Chuẩn hóa UX toàn hệ thống

- **Xem xét vi phạm tại chỗ (`review-detail`)**: `ViolationReviewServlet.java` và `proctoring/review-detail.jsp` hỗ trợ `X-Partial-Update: crud-form` với `X-CRUD-Region: review-detail`, trả `204` khi lưu quyết định và `text/plain;charset=UTF-8` khi `400`/`409`. Mỗi thẻ sự kiện mang `data-row-key="event-<id>"` và `tabindex="-1"` giúp giữ focus, vị trí cuộn, trạng thái mở `<details>` và bản nháp (`decision`/`reason`) của các sự kiện khác chưa nộp; giữ nguyên PRG `302` (`&saved=1`) khi tắt JavaScript.
- **Chuẩn hóa lỗi `text/plain` phía server**: `UserManagementServlet.java` (`changeRole`, `changeStatus`), `QuestionCatalogServlet.java`, `ViolationReviewServlet.java` và các servlet UX.4 đều trả thông điệp nghiệp vụ `text/plain;charset=UTF-8` cho `400`/`409` khi có `X-Partial-Update: crud-form`.
- **Chuẩn hóa `assets/js/async-form.js` và `assets/css/app.css`**:
  - Toast 3 trạng thái: `.is-success` (`role="status"`, tự ẩn sau 4,5 giây, tạm dừng khi rê chuột/focus), `.is-warning` (409, xung đột rebase, đồng bộ GET sau commit) và `.is-error` (`role="alert"`, lỗi 400/403/404/422/503, lỗi validation, mất mạng trước commit); phím `Escape` đóng toast.
  - Phản hồi inline `.exam-feedback` (lỗi) và `.exam-feedback.is-warning` (cảnh báo/xung đột).
  - Trạng thái loading thống nhất cho cả `form[data-exam-write]` và `form[data-crud-write]` (`aria-busy="true"`, `button.disabled`, `button[data-loading="true"]`, `cursor: progress`, không đổi kích thước nút nên không phát sinh layout shift).
  - Inline client-side validation: bắt sự kiện `invalid` (capture) gắn `aria-invalid="true"`, hiển thị `.exam-feedback[data-validation="true"]` và tự xóa khi dữ liệu hợp lệ trên `input`/`change`.
  - Đồng bộ sự kiện `crud:updated` cho cả `data-exam-write` và `data-crud-write`; `assets/js/ui.js` gắn lại cả `select[name='mode']` và `select[data-topic-parent]`.
  - Gỡ bỏ `assets/js/exam-scroll.js` (utility khôi phục cuộn cũ không còn được nạp ở bất kỳ JSP nào, đã được thay thế hoàn toàn bởi `async-form.js`).
- **Điều hướng toàn trang có chủ đích được giữ nguyên**: đăng nhập (`/login`), đăng xuất (`/logout`), bắt đầu thi (`attempt/start.jsp`), xác nhận nộp bài (`attempt/confirm.jsp`), điều hướng sau tạo mới (`X-CRUD-Location` / `create`), chuyển vòng đời đề thi (`PUBLISHED`/`CLOSED`/`ARCHIVED`), và lọc/tìm kiếm/phân trang bằng `GET`.
- **Phân hệ không thay đổi**: toàn bộ cơ chế làm bài (`attempt/take.jsp`, `attempt.js`, `attempt-contact.js`, `attempt-warnings.js`, `browser-proctoring.js`) và Dashboard Real-time (`proctoring/dashboard.jsp`, `proctoring-dashboard.js`).
