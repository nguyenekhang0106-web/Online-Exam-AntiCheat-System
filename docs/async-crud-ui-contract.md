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
