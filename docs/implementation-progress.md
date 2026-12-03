# Tiến độ triển khai

| Giai đoạn | Trạng thái | Bằng chứng hoặc điều kiện nghiệm thu |
|---|---|---|
| 0 · Kiểm kê và thiết kế | Hoàn thành | Đối chiếu README, thiết kế DB, ERD, V1–V7, pom, source MVC, 34 Bean và báo cáo kiểm thử nền tảng. Checker tĩnh đạt 34 bảng, 265 cột và 60 FK. Ma trận đủ 34 dòng. |
| 1 · JDBC Connection & MVC Foundation | COMPLETED | Build WAR, transaction giả lập, HTTP Tomcat và SELECT trên MySQL thật đều đạt. Phạm vi lần này chỉ gồm nền tảng JDBC/MVC. Auth trong roadmap vẫn chờ triển khai. |
| 2 · Admin và đào tạo | Chưa triển khai | Kiểm tra phân quyền, ghi danh, khóa tài khoản, rollback và audit. |
| 2A · Authentication và phiên đăng nhập | COMPLETED | Chủ dự án xác nhận cả ba vai trò đã đăng nhập/đăng xuất thành công trên Tomcat + MySQL. TLS và timeout theo thời gian thực vẫn pending. |
| 2B.1 · Danh sách tài khoản | PARTIAL | Đã triển khai GET /admin/users. MySQL SELECT và smoke HTTP khách đạt. Còn xác minh trang kết quả với phiên ADMIN thật và 403 cho hai vai trò còn lại qua HTTP. |
| 3 · Ngân hàng câu hỏi | PARTIAL | 3A hoàn thành; 3B–3C đã nghiệm thu phạm vi chủ sở hữu. Đọc SHARED của chủ khác còn chờ quyết định. Xem biên bản giai đoạn 3 bên dưới. |
| 4 · Đề và phân công | PARTIAL | Đã triển khai cấu hình, biên soạn và lịch thi. Xem biên bản giai đoạn 4 bên dưới. |
| 5 · Làm bài | PARTIAL | Đã tích hợp cấp lượt, snapshot, autosave, nộp và hết giờ. Hai quyết định về quyền dự thi còn mở. |
| 6 · Kết quả | PARTIAL | Đã tích hợp chấm ALL_OR_NOTHING và xem điểm vào luồng nộp của giai đoạn 5. Công bố MANUAL và điều chỉnh điểm chưa triển khai. |
| 7 · Giám sát | PARTIAL · nền tảng 7A | Retry event không nhân đôi, kiểm tra quyền tải evidence, lưu reviewer và lý do. |
| 8 · Phúc khảo và báo cáo | Chưa triển khai | Đơn đúng chủ lượt, thông báo đúng người, báo cáo khớp policy chọn lượt. |

Ở mỗi giai đoạn, ghi ngày, người phụ trách, file thay đổi, lệnh test, kết quả thực tế và quyết định còn mở trước khi chuyển trạng thái. Lần rà soát giai đoạn 0 chỉ chạy checker tĩnh. Kết quả WAR/Tomcat trước đó thuộc [báo cáo nền tảng](verification.md). Migration và seed chưa được chạy trong giai đoạn 0.
## Nghiệm thu JDBC/MVC ngày 20/11/2026

- Tạo `util/ConnectionFactory.java`, `service/JdbcUnitOfWork.java`, `dao/RoleDao.java` dưới `src/main/java/vn/edu/onlineexam`, cùng `scripts/JdbcSmoke.java` và `scripts/VerifyJdbcTransaction.java`. Cập nhật tài liệu tiến độ này. POM đã có Connector/J 9.6.0 ở scope runtime.
- Cấu hình DB_URL (jdbc:mysql://host:port/schema, không nhúng thông tin đăng nhập), DB_USER và DB_PASSWORD bằng môi trường của tiến trình Tomcat/CLI. Dùng tài khoản riêng với quyền tối thiểu. Factory mở connection khi Service cần và đặt UTC cho session.
- Service dùng read cho một truy vấn độc lập hoặc transaction cho một use case cần tính nguyên tử. Truyền cùng Connection vào từng DAO trong callback. DAO đóng statement và result set. Unit of work đóng connection cả khi lỗi. Không tự retry giao dịch khi commit báo lỗi vì kết quả commit có thể chưa rõ.
- Mapper dùng tên cột, getString cho chuỗi nullable, getObject với kiểu wrapper cho số/Boolean nullable, getBigDecimal cho DECIMAL và getObject với LocalDateTime.class cho DATETIME(3) theo UTC. Optional.empty biểu diễn thiếu hàng. Giá trị NULL trong hàng vẫn là null.
- Controller kiểm tra định dạng tham số trước khi gọi Service. Service kiểm tra điều kiện nghiệp vụ. Trả 400 cho đầu vào sai, 403 cho thiếu quyền, 404 cho tài nguyên không tồn tại khi được phép tiết lộ. Với SQLException, trả lỗi server chung, không đưa message của driver, URL, credential hoặc stack trace vào response. GET forward DTO bằng request attribute tới JSP trong WEB-INF/views, chỉ hiển thị dữ liệu đã escape.
- Maven Wrapper clean package đạt với release 21. Test độc lập `java -cp target/classes scripts/VerifyJdbcTransaction.java` đạt trên Connection giả lập. HTTP Tomcat kiểm tra /home 200 cùng tiếng Việt, welcome route, CSS 200 và truy cập trực tiếp JSP trả 404.
- Smoke test JDBC đã biên dịch. Khi có schema thử nghiệm đã triển khai V1 và tài khoản SELECT được phép, cấu hình ba biến trên rồi chạy từ gốc repo sau build bằng PowerShell:

  ```powershell
  java -cp "target/classes;target/online-exam/WEB-INF/lib/*" scripts/JdbcSmoke.java
  ```

  CLI xác minh DATABASE(), UTC, charset client/connection, liệt kê bảng và tra một role hiện có bằng RoleDao. Nếu roles trống, CLI kiểm tra Optional.empty. Nếu bảng chưa tồn tại, SELECT thất bại.

  Lần nghiệm thu bổ sung dùng JDBC URL `jdbc:mysql://127.0.0.1:3306/online_exam_dev`, user `root` do chủ máy chỉ định, Connector/J 9.6.0. Maven clean package và VerifyJdbcTransaction đạt. CLI đã chạy với classpath trên và dừng trước khi mở kết nối vì thiếu DB_PASSWORD trong môi trường. Đây là kết quả của lần thử trước khi chủ máy cấu hình mật khẩu. Chỉ cập nhật JdbcSmoke.java và tài liệu tiến độ trong lần này.
- Cần có luồng xác thực/phân quyền theo hợp đồng trước khi mở các chức năng Admin. Chưa triển khai chức năng nghiệp vụ tiếp theo.

### Bổ sung cấu hình .env

ConnectionFactory và CLI JdbcSmoke dùng chung JdbcSettings. Đã tạo .env.example và bản .env cục bộ có DB_PASSWORD trống. Quy tắc Git hiện tại đã bỏ qua .env. README hướng dẫn terminal, IntelliJ và đường dẫn tuyệt đối cho Tomcat.

Maven clean package đạt. Kiểm tra nội dung WAR và Git index xác nhận .env nằm ngoài cả hai. Kiểm thử cấu hình độc lập đạt cho fallback file, ưu tiên từng biến môi trường, bỏ qua file khi đủ biến và từ chối dòng sai định dạng. Smoke HTTP Tomcat đạt cho /home, welcome route, CSS và bảo vệ WEB-INF. CLI thật dừng trước khi kết nối vì thiếu DB_PASSWORD. Kết quả lần chạy sau trên máy phát triển được ghi dưới đây.

### Kết quả nghiệm thu cuối cùng trên MySQL thật

Theo kết quả terminal do chủ dự án cung cấp, JdbcSmoke kết nối online_exam_dev qua Connector/J 9.6.0, xác nhận UTC và utf8mb4, nhìn thấy 34 bảng cơ sở và kết thúc với PASS: JDBC read-only smoke. RoleDao thực hiện SELECT thành công trên bảng roles trống và trả Optional.empty. Kết quả này hoàn tất phạm vi JDBC/MVC giai đoạn 1.

Kiểm thử commit/rollback và đóng kết nối dùng Connection giả lập. Smoke test MySQL chỉ đọc, chưa kiểm tra transaction ghi hoặc rollback trên MySQL thật, ánh xạ một dòng Role có dữ liệu, hay các ràng buộc của toàn bộ 34 bảng.

**Dữ liệu chuẩn bị cho 2A.** Tại thời điểm smoke test, roles thiếu cả ADMIN, TEACHER và STUDENT. Seed phát triển dự kiến gán ba vai trò này cho DEV_ADMIN, DEV_TEACHER và DEV_STUDENT. Smoke test chưa kiểm tra users, user_roles hoặc các bảng nghiệp vụ nên trạng thái các dữ liệu mẫu đó chưa xác định. Giai đoạn 2A chưa bắt đầu.

### 2A — Kết quả ngày 20/11/2026

AuthServlet phục vụ GET/POST /login, POST /logout và trang tài khoản tối thiểu cho ba vai trò. AuthenticationService xác minh email, PasswordHasher, ACTIVE và quyền, ghi login_sessions cùng last_login_at trong một transaction. Sau thành công, Servlet đổi session ID và CSRF token. AuthenticationFilter kiểm tra CSRF cho request thay đổi trạng thái và kiểm tra lại phiên, trạng thái tài khoản, quyền cho các route dưới /admin/, /teacher/, /student/. Trước khi thêm module mới phải đặt route trong vùng bảo vệ và kiểm tra quyền đối tượng tại Service.

HttpSession timeout 30 phút. MySQL giới hạn idle 30 phút, thời gian tuyệt đối 8 giờ. Khi hết hạn, hàng phiên được giữ làm lịch sử. Logout thu hồi phiên tại DB và hủy HttpSession. Cookie dùng HttpOnly, SameSite=Lax, tracking bằng cookie. Tomcat đánh dấu Secure khi request tới connector HTTPS; khi dùng reverse proxy cần cấu hình connector nhận đúng scheme. Giới hạn 10 lần thử/địa chỉ peer/5 phút nằm trong bộ nhớ một JVM.

File mới: AuthUser.java, AuthDao.java, AuthenticationService.java, AuthServlet.java, AuthenticationFilter.java, WEB-INF/views/login.jsp, WEB-INF/views/account.jsp, META-INF/context.xml, scripts/VerifyAuth.java. File cập nhật: WEB-INF/web.xml, scripts/smoke-test.ps1 và tài liệu này.

Maven clean package đạt. VerifyAuth (chạy riêng, servlet/JDBC/DAO giả lập) đạt cho đúng/sai mật khẩu, user thiếu/khóa/inactive/thiếu role, tạo và đổi ID phiên, ba role và từ chối sai quyền, phiên mất hiệu lực, logout, giới hạn đăng nhập và bind định danh có dấu nháy bằng PreparedStatement. HTTP Tomcat thật đạt cho trang chủ, CSS, bảo vệ WEB-INF, JSP login, redirect khách, logout GET 405 và POST thiếu CSRF 403. Chưa chạy trình duyệt HTTPS hoặc login thành công qua Tomcat + MySQL. Kiểm thử JDBC giai đoạn 1 chỉ là SELECT.

Để nghiệm thu phần còn lại cần schema thử nghiệm biệt lập, user ACTIVE có hash đúng PasswordHasher, role và user_roles tương ứng. Sau khi chủ dự án cho phép ghi trên DB thử, thực hiện login/logout qua Tomcat, so cookie trước/sau và kiểm tra last_login_at, session_hash, last_seen_at, expires_at, revoked_at. Kiểm tra lại URL bảo vệ sau logout. Chưa chạy seed hay thao tác ghi MySQL trong đợt này.

### Dữ liệu development cho 2A — COMPLETED

Ngày 20/11/2026, kiểm tra qua TCP 127.0.0.1:3306 xác nhận đúng online_exam_dev, đủ 34 bảng theo V1–V7, tất cả trống và kiểm tra FK đang bật. Dùng MySQL CLI ở thư mục MySQL Server 9.6, chạy development-accounts.sql trước rồi development_data.sql. Hai transaction đã commit. Đối chiếu số hàng của cả 34 bảng sau seed xác nhận 25 hàng mới trong 17 bảng. DEV_ADMIN, DEV_TEACHER và DEV_STUDENT đều ACTIVE, mỗi tài khoản đúng một role cùng tên tương ứng. SELECT theo quan hệ đề thi xác nhận WEB101, DEV_WEB, ngân hàng Web mẫu và đề mẫu DRAFT. JdbcSmoke đạt với UTC, utf8mb4, 34 bảng và RoleDao ánh xạ được role có thật. Không chạy lại seed. Phần dữ liệu đã sẵn sàng; nghiệm thu login/logout qua Tomcat trên MySQL thật vẫn chờ, trạng thái chung 2A là PARTIAL.

### Nghiệm thu 2A trên Tomcat và MySQL — PARTIAL

WAR build với release 21, chạy trên Tomcat 10.1.61 bằng JDK 25.0.2. WAR triển khai thử khớp checksum với bản package. URL thực tế trong thời gian test là http://127.0.0.1:18080/online-exam/login. Tomcat đọc cấu hình qua ONLINE_EXAM_ENV_FILE. Server thử tự dừng khi kết thúc.

Đạt trên HTTP thật: trang chủ, welcome, CSS, bảo vệ WEB-INF, JSP login, redirect khách ở cả ba vùng quyền, GET logout 405, POST thiếu/sai CSRF 403, cookie HttpOnly/SameSite=Lax. Một lần sai mật khẩu DEV_STUDENT và một email không tồn tại đều trả 401 với thông báo chung, không thấy dấu hiệu lộ hash/SQL/stack trace được kiểm tra. VerifyAuth xác nhận xử lý phiên mất hiệu lực bằng dữ liệu giả lập. Timeout theo thời gian thật và HTTPS chưa kiểm thử.

Tạo scripts/AcceptAuth.java, bổ sung hai switch cho scripts/smoke-test.ps1. Chưa chạy login đúng cho ADMIN/TEACHER/STUDENT vì cần người giữ mật khẩu nhập cục bộ. Từ gốc repo chạy PowerShell:
```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-25.0.2'
$env:ONLINE_EXAM_ENV_FILE=(Resolve-Path .env).Path
.\scripts\smoke-test.ps1 -TomcatHome 'C:\Program Files\Apache Software Foundation\Tomcat 10.1' -AuthMysql -InteractivePasswords
```
Chạy khi không có người khác dùng ba tài khoản DEV. Script nhập ẩn từng mật khẩu, kiểm tra ACTIVE, đổi session ID, route đúng/sai quyền, last_login_at, hàng phiên mới, POST logout, revoked_at và phát lại cookie cũ. Chỉ ghi nhận đạt khi có PASS cho cả ba vai trò. Kiểm thử idle timeout riêng: với server chạy liên tục, để phiên hợp lệ không gửi request trong hơn 30 phút rồi mở trang account; kỳ vọng chuyển về login. Không sửa thời gian hoặc dữ liệu phiên để giả lập hết hạn trên MySQL.
### Giai đoạn 2B.1

Từ trang tài khoản ADMIN chọn **Quản lý người dùng**. Tìm theo tên, mã hoặc email; lọc role/status; sắp xếp ngày tạo, tên, email hoặc mã, có ID làm khóa phụ. Service kiểm tra ADMIN, mặc định 20 dòng, nhận 1–100 dòng/trang. DAO dùng EXISTS cho lọc role và tổng hợp role trong truy vấn con để mỗi người có đúng một dòng. Chuỗi tìm kiếm và pagination được bind. Chỉ hai enum được phép quyết định ORDER BY.

Tạo UserDao, UserDirectory, UserManagementService, UserManagementServlet, Html, WEB-INF/views/admin/users.jsp và scripts/VerifyUserDirectory.java. Cập nhật AuthenticationFilter để chuyển AuthUser do server xác minh vào request, account.jsp để thêm liên kết và smoke-test.ps1 để kiểm tra khách tại URL mới.

Build WAR đạt. VerifyUserDirectory đạt trên ba tài khoản DEV với SELECT MySQL thật cho search/filter kết hợp, tổng, thứ tự trang, không lặp và không kết quả. Kiểm thử độc lập đạt cho escape HTML, từ chối quyền Service và tham số ngoài whitelist. VerifyAuth giả lập đạt. Smoke Tomcat đạt cho home, CSS, login, logout method, CSRF và chuyển khách từ admin/users về login. Chưa dùng phiên thật trong đợt 2B.1 vì AuthenticationService cập nhật last_seen_at khi xác thực request. Việc xác nhận trang JSP và phân quyền cuối tuyến với phiên thật vẫn chờ. Không test bằng cách thêm user đa vai trò vào dữ liệu mẫu.

### Cổng nghiệm thu trước 2B.2

2B.1 vẫn PARTIAL. Maven clean package, VerifyUserDirectory (SELECT trên online_exam_dev), VerifyAuth (giả lập) và HTTP smoke Tomcat cổng 18081 đã đạt khi kiểm tra lại. Khách bị chuyển về login, các kiểm tra âm tính MySQL/CSRF/cookie đạt. scripts/AcceptAuth.java đã bổ sung kiểm tra HTTP /admin/users trong phiên thật của ba vai trò, gồm tổng số, mã DEV, lọc kết hợp, trang thứ hai và từ chối truy cập ngoài quyền. Chưa chạy phần này vì phải nhập mật khẩu DEV qua console cục bộ. Dùng lệnh nghiệm thu tương tác ở trên với -Port 18081 -AuthMysql -InteractivePasswords. Chờ kết quả PASS cho ba vai trò trước khi triển khai create/update 2B.2.

### 2B.2 — Tạo và sửa tài khoản, 21/11/2026 — PARTIAL

Theo quyết định mới của chủ dự án, triển khai 2B.2 trong khi giữ 2B.1 PARTIAL. Chờ nghiệm thu HTTP với phiên thật cho cả hai giai đoạn.

- UserDao, UserDirectory, UserManagementService, UserManagementServlet và WEB-INF/views/admin/users.jsp đã được mở rộng. Thêm WEB-INF/views/admin/user-form.jsp, scripts/VerifyUserWrites.java. Bổ sung trường hợp GET khách và POST không có CSRF hợp lệ cho hai route mới vào scripts/smoke-test.ps1.
- GET/POST /admin/users/new và /admin/users/edit?id=... sử dụng Filter hiện có và xác minh ADMIN tại Service. Khi tạo, ADMIN phải chủ động chọn vai trò ban đầu theo quyền cấp vai trò trong hợp đồng. Ghi users, liên kết user_roles có assigned_by và audit trong một transaction; lấy status mặc định ACTIVE từ V1. Không có UI đổi vai trò sau đó. Mật khẩu tối thiểu 12 ký tự, yêu cầu xác nhận và băm bằng PasswordHasher. Form lỗi chỉ giữ thông tin hồ sơ và vai trò đã chọn.
- Chỉ sửa họ tên, email chưa xác minh, mã và điện thoại. Trường trống tùy chọn lưu NULL. Giữ email đã xác minh nếu chưa có quy trình xác minh lại. Khóa row FOR UPDATE và đối chiếu updated_at để tránh mất cập nhật. UNIQUE là hàng rào cuối khi hai lần gửi đồng thời. Lỗi dữ liệu 400, thiếu quyền 403, thiếu user 404, trùng hoặc phiên bản cũ 409, thành công redirect 303.
- Build WAR đạt. VerifyUserWrites dùng JDBC double để kiểm tra thao tác create/update, hash, validation, quyền, SQL tham số, rollback khi UNIQUE/thiếu role, stale version, không thấy user, và giới hạn cột profile. Đây không phải thử race bằng hai connection MySQL thật. VerifyUserDirectory đã chạy SELECT trên online_exam_dev; kiểm thử escape HTML và hồi quy VerifyAuth/VerifyJdbcTransaction đạt. Không ghi thử vào online_exam_dev.
- Nghiệm thu giao diện trên DB test riêng: đăng nhập ADMIN, vào /admin/users, chọn Thêm tài khoản, nhập email/mã mới, xác nhận mật khẩu và chọn vai trò; sau khi lưu kiểm tra thông báo, chỉ có một dòng mới, rồi sửa điện thoại từ chính dòng đó. Thử email/mã trùng, gửi bản sửa cũ từ tab thứ hai (409), kiểm tra đăng nhập bằng mật khẩu ban đầu sau sửa. Kiểm tra TEACHER/STUDENT bị 403. Không dùng ba DEV làm đối tượng sửa. HTTP ghi và đua UNIQUE thật vẫn pending.

### 2B.3 — Khóa/mở khóa — PARTIAL (21/11/2026)

2B.1 và 2B.2 tiếp tục PARTIAL. Trang danh sách có thao tác xác nhận cho ACTIVE → LOCKED và LOCKED → ACTIVE. INACTIVE không có thao tác. POST /admin/users/lock và POST /admin/users/unlock dùng CSRF chung. GET không cập nhật dữ liệu. PRG 303 quay về danh sách với các tham số tìm kiếm/lọc/sắp xếp/phân trang đã mã hóa lại từ danh sách khóa cho phép. Controller xử lý 400 (ID/phiên bản sai định dạng), 403 (quyền), 404 (thiếu user), 409 (xung đột).

Trong một transaction, Service khóa hàng roles.ADMIN làm điểm tuần tự hóa, khóa/tải các ADMIN ACTIVE và kiểm tra lại actor từ DB, khóa hàng target, cấm tự khóa/khóa ADMIN hoạt động cuối. UPDATE có điều kiện theo id, status, updated_at. Tăng version đơn điệu như sửa hồ sơ. Khóa tài khoản thu hồi mọi login_sessions chưa revoked và ghi audit; mở khóa chỉ chuyển trạng thái và ghi audit. Không phục hồi session. Luồng login hiện có khóa hàng users, kiểm tra ACTIVE trước khi tạo phiên; filter xác thực session qua JOIN users và điều kiện active/revoked/expiry. Module thay đổi quyền ADMIN tương lai cần tuân thủ cùng thứ tự khóa để giữ bất biến cuối cùng.

File sửa: UserDao, UserDirectory.Row, UserManagementService, UserManagementServlet, WEB-INF/views/admin/users.jsp, scripts/smoke-test.ps1 và tài liệu này. File mới: scripts/VerifyUserStatus.java.

- PASS: Maven clean package, VerifyAuth, VerifyUserWrites và VerifyUserDirectory (phần MySQL dev chỉ SELECT). Hồi quy bao gồm xác thực, hash, CSRF, hồ sơ, bộ lọc và escape HTML.
- PASS: MySQL Server 9.6 thật, instance tạm chỉ bind loopback cổng 13367, schema status_test riêng lấy V1, dữ liệu fixture tự sinh. VerifyUserStatus kiểm tra trạng thái sai, target thiếu, tự khóa, ADMIN cuối, actor không có quyền, version cũ, khóa/mở, login mới, từ chối session trước khóa ngay cả sau khi mở, hai ADMIN khóa chéo qua hai kết nối. Chèn lỗi SQLException có chủ ý tại bước session/audit trên connection thật để kiểm chứng rollback. Đã dừng instance tạm, không đổi .env. Test đầu tiên dùng version trước login và bị từ chối đúng vì login thay đổi last_login_at/updated_at; đã lấy version sau login và chạy đạt trên schema test mới.
- PASS HTTP Tomcat: guest bị chuyển về login tại hai endpoint, POST thiếu/sai CSRF bị 403, home/welcome/CSS/login vẫn hoạt động.
- NOT RUN: xác nhận end-to-end bằng trình duyệt và phiên thật cho ADMIN/TEACHER/STUDENT ở hai endpoint, thông báo/giữ bộ lọc sau POST, GET 405 và các mã 400/404/409 qua HTTP đã đăng nhập. Khi nghiệm thu dùng DB cô lập và tài khoản riêng; đăng nhập đồng thời ADMIN và user thử ở hai trình duyệt, khóa rồi thử request của user, mở khóa rồi thử lại cookie cũ và đăng nhập mới. Không khóa ba DEV. Không triển khai 2C.

## 2C · Quản lý vai trò — PARTIAL

Từ danh sách người dùng, chọn **Vai trò**. GET `/admin/users/roles?id=…` đọc danh mục và các liên kết thực tế qua một truy vấn. POST cùng đường dẫn nhận id, role, action (grant/revoke), csrf và xác nhận khi thu hồi ADMIN. Thành công dùng 303 về danh sách. Một tài khoản có nhiều vai trò theo khóa kép của user_roles.

Service lấy danh tính từ Filter, sau đó trong transaction ghi khóa hàng danh mục ADMIN theo thứ tự của 2B.3, kiểm tra lại ADMIN hoạt động và session trong DB rồi khóa user đích. Khóa kép và số dòng DELETE xác định cấp trùng/thu hồi thiếu. Cấm tự thu hồi ADMIN và thu hồi ADMIN hoạt động cuối. Mọi thay đổi ghi audit và thu hồi các phiên của tài khoản đích trong cùng transaction. Login cũng khóa hàng user nên phiên mở đồng thời được sắp thứ tự với thay đổi quyền. Cả cấp và thu hồi đều yêu cầu đăng nhập lại; Filter tiếp tục kiểm tra phiên và quyền từ DB mỗi request bảo vệ.

| Kiểm tra | Kết quả thực tế |
|---|---|
| Maven Wrapper clean package | PASS, javac release 21 và WAR. Các script nghiệm thu chạy riêng ngoài Surefire. |
| VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction | PASS, giả lập xác thực, tạo/sửa hồ sơ, ràng buộc dữ liệu, commit/rollback. |
| VerifyUserDirectory | PASS, kiểm tra validation/escape và SELECT tìm kiếm, lọc, phân trang trên dev. |
| VerifyRoles, MySQL 9.6 loopback 13367 | PASS, fixture mới, đa vai trò, mã thiếu khỏi danh mục, cấp trùng, thu hồi thiếu, tự thu hồi, ADMIN cuối, khóa/mở khóa, audit, rollback khi lỗi tại bước session hoặc audit. Hai connection cấp cùng liên kết và thu hồi ADMIN chéo, khóa actor khi request đang chờ đều đạt. |
| Tomcat 10.1, HTTP thật cổng 18080 với cookie và MySQL cô lập | PASS, guest redirect, CSRF thiếu/sai, ADMIN xem/cấp/thu hồi, từ chối STUDENT và người có TEACHER+STUDENT, escape tên tài khoản, GET có tham số ghi vẫn chỉ đọc, 400/403/404/409, xác nhận ADMIN, redirect và thông báo cấp thành công, phiên cũ mất hiệu lực, login/logout. |
| Kiểm tra trực quan responsive và thao tác xác nhận trên trình duyệt desktop/mobile | NOT RUN. HTTP client đã gửi form và xác nhận nội dung JSP. Chưa nghiệm thu trực quan. |

File mới: scripts/VerifyRoles.java, src/main/webapp/WEB-INF/views/admin/user-roles.jsp. File sửa: RoleDao.java, UserDirectory.java (DTO), UserManagementService.java, UserManagementServlet.java, admin/users.jsp, scripts/smoke-test.ps1 và tài liệu này.

Chạy lại bằng scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port 18080 -RoleMysql khi DB_URL, DB_USER, DB_PASSWORD trỏ đến schema fixture mới trên 127.0.0.1:13367. Tên schema phải là role_test_ theo sau bởi 32 ký tự hex thường; chuẩn bị trước cấu trúc users, roles, user_roles, login_sessions, audit_logs giống V1 và các bảng rỗng. Script tạo dữ liệu thử trong schema này. Trong lần nghiệm thu chỉ đọc metadata và dữ liệu danh sách trên development. Giữ 2B.1/2B.2/2B.3 ở PARTIAL theo các tiêu chí HTTP riêng còn tồn tại.

## 2D · Quản lý môn học — PARTIAL

Roadmap xếp SubjectDao đầu nhóm học vụ của giai đoạn 2 (Admin và đào tạo). 2D là mã tiểu giai đoạn dùng sau 2C. Giai đoạn 3 dành cho ngân hàng câu hỏi.

- GET /{admin,teacher,student}/subjects hỗ trợ tìm mã/tên theo chuỗi literal, lọc ACTIVE/INACTIVE/ARCHIVED, sắp xếp code/name/updated, ASC/DESC và phân trang 1–100 dòng. GET .../subjects/detail?id=... áp dụng cùng phạm vi dữ liệu. Giáo viên đọc môn có offering mình phụ trách; sinh viên đọc môn ENROLLED hoặc COMPLETED, loại WITHDRAWN.
- ADMIN dùng GET/POST /admin/subjects/new và /admin/subjects/edit; GET edit nhận id. POST /admin/subjects/archive đổi trạng thái. Filter kiểm tra CSRF và phiên; Service xác minh ADMIN đang hoạt động và session trong transaction trước khi ghi. Client chỉ sửa mã, tên, mô tả. Mã trùng do UNIQUE MySQL quyết định theo collation thực tế. Cùng phiên bản updated_at, chỉ một cập nhật cạnh tranh thành công.
- Archive khóa hàng subject rồi kiểm tra course_offerings, topics, question_banks và exams. Chính sách của module là từ chối archive khi còn bất kỳ tham chiếu nào trong bốn bảng, kể cả lịch sử. Thao tác thành công ghi audit trong cùng transaction.
- File mới: SubjectDao.java, SubjectManagementService.java, SubjectManagementServlet.java, model/SubjectPage.java, WEB-INF/views/academic/{subjects,subject-detail,subject-form}.jsp, assets/css/subjects.css, scripts/VerifySubjects.java. File sửa: WEB-INF/views/account.jsp, scripts/smoke-test.ps1, docs/implementation-progress.md.
- PASS Maven Wrapper clean package, release 21. VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction đạt trên giả lập; VerifyUserDirectory đạt với SELECT trên dev.
- PASS MySQL Server 9.6 tại loopback 13367, schema fixture mới dựng riêng bằng V1–V4. Hai POST sửa đồng thời trả 303/409, mã trùng trả 409, lỗi audit ép trên connection thật rollback INSERT. Đã kiểm tra archive thành công và chặn archive khi có offering. Chỉ đọc dữ liệu development.
- PASS HTTP Tomcat 10.1 trên 18082 (18080 đang dùng). VerifySubjects kiểm tra danh sách, tạo/sửa, chi tiết, mã/tên bắt buộc, độ dài mã, tìm kiếm literal, sắp xếp/phân trang/lọc, escape HTML, bỏ qua id/status gửi thêm khi tạo, CSRF, quyền ba vai trò, guest, 404 khi thiếu môn hoặc ngoài phạm vi, archive và audit. VerifyRoles chạy cùng fixture và đạt cho login/logout, khóa/mở, vai trò, session và cạnh tranh ADMIN. Maven không tự chạy các script này.
- Chạy lại bằng scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port 18082 -SubjectMysql với schema rỗng V1–V4, URL 127.0.0.1:13367/role_test_<32 hex thường> và credential test trong biến môi trường. VerifySubjects dùng bộ fixture VerifyRoles.
- Chưa nghiệm thu trực quan desktop/mobile. Cần kiểm tra các trang danh sách, form lỗi, chi tiết và xác nhận lưu trữ trên hai kích thước màn hình. Chưa có fixture riêng cho từng FK topics/question_banks/exams hoặc trạng thái đăng ký WITHDRAWN/COMPLETED. Giữ các trạng thái 2B và 2C theo biên bản trước.

## 2E · Quản lý lớp học phần — PARTIAL

Roadmap quy định thứ tự các dòng giai đoạn. OfferingDao cùng thuộc dòng 2 với SubjectDao và SchoolClassDao; 2E dùng các lớp hành chính có sẵn. V2 yêu cầu subject_id, class_id, teacher_id, academic_year và semester. Chỉ id là duy nhất. Hai lần tạo cùng các thuộc tính vẫn tạo hai lớp học phần riêng.

- GET /{admin,teacher,student}/offerings và .../offerings/detail?id=... đọc danh sách và chi tiết. Tìm mã/tên môn, mã/tên lớp và tên giáo viên; lọc subject/status, sắp xếp theo whitelist, 1–100 dòng/trang. Giáo viên xem theo teacher_id lấy từ danh tính đã xác thực. Sinh viên xem theo ghi danh ENROLLED hoặc COMPLETED; EXISTS tránh nhân bản hàng.
- ADMIN dùng GET/POST /admin/offerings/new, GET/POST /admin/offerings/edit (đổi giảng viên của lớp ACTIVE), POST /admin/offerings/close. Khi mở form edit truyền id trong query. Filter xử lý session/CSRF. Service khóa ADMIN và kiểm tra lại phiên trong transaction ghi. Khi tạo, khóa môn/lớp ACTIVE và xác minh giảng viên ACTIVE có TEACHER. Chính sách chỉnh sửa theo hợp đồng chỉ cho phân công lại; giữ môn, lớp, năm và kỳ của bản ghi đã tạo.
- Đóng lớp chuyển ACTIVE sang CLOSED, giữ các khóa ngoại, ghi số ghi danh và số phân công thi hiện hữu vào detail_json của audit. ARCHIVED là giá trị đọc/lọc. Khóa hàng offering và so phiên bản trước khi sửa; phiên bản dùng ID audit mới nhất của offering (0 cho dữ liệu cũ). Thay đổi và audit commit/rollback cùng nhau. Cơ chế này áp dụng cho các writer tuân thủ hợp đồng audit.
- Tạo OfferingDao.java, OfferingManagementService.java, OfferingManagementServlet.java, model/OfferingPage.java, WEB-INF/views/academic/offering-{list,form,detail}.jsp và scripts/VerifyOfferings.java. Sửa account.jsp, scripts/smoke-test.ps1, scripts/VerifySubjects.java và tài liệu tiến độ. VerifySubjects chuyển fixture/session đã xác minh sang VerifyOfferings khi bật tùy chọn riêng.
- PASS Maven Wrapper clean package (Java release 21). PASS giả lập VerifyAuth, VerifyUserWrites và VerifyJdbcTransaction; VerifyUserDirectory chỉ SELECT trên dev. PASS MySQL Server 9.6 riêng trên 127.0.0.1:13367 và HTTP Tomcat 10.1 trên 18082. Chạy lại VerifyRoles, VerifySubjects và VerifyOfferings. Bao gồm dữ liệu trùng theo V2, môn thiếu/archived, teacher không hợp lệ, validation, quyền theo bản ghi, guest, CSRF, escape HTML, tìm wildcard literal, sort ngoài whitelist, hai ADMIN cạnh tranh, cập nhật thiếu/cũ, rollback khi audit lỗi, đóng lớp có sinh viên và bảo toàn quyền đọc môn. Test xác minh audit đóng lớp với 1 ghi danh và 0 phân công thi.
- PASS bố cục Edge headless từ HTML trả về bởi Tomcat với CSS dự án, đã bỏ trường CSRF. Bốn trang list/detail/new/edit không tràn chiều ngang viewport 390 và 1280 px. Đã xem ảnh form mobile và danh sách desktop. Chưa thao tác tương tác trên thiết bị cảm ứng thật hoặc kiểm tra đóng lớp có phân công thi khác 0.
- Chạy lại với schema test rỗng theo điều kiện VerifyRoles, V1–V4, DB_URL/DB_USER/DB_PASSWORD riêng, rồi dùng scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port <cổng trống> -OfferingMysql sau khi build WAR. Giữ nguyên trạng thái nghiệm thu 2B–2D.

## 2F · Quản lý ghi danh sinh viên — PARTIAL

EnrollmentDao thuộc dòng 2 của roadmap, sau OfferingDao. Bảng course_enrollments có khóa chính (offering_id, student_id); V2 không đặt sĩ số tối đa. Hợp đồng cho ADMIN ghi danh/rút/hoàn thành, TEACHER đọc danh sách lớp phụ trách, STUDENT đọc lịch sử của mình. Lớp hành chính của sinh viên không phải điều kiện ghi danh trong hợp đồng.

- GET /{admin,teacher,student}/enrollments: tìm theo mã/tên/email, lọc offering và status, sắp xếp và phân trang. GET .../enrollments/detail?offering=…&student=… kiểm tra phạm vi ngay trong SQL. GET/POST /admin/enrollments/new, POST /admin/enrollments/withdraw và /admin/enrollments/complete. POST dùng CSRF và 303 sau khi thành công.
- Tạo ENROLLED cho tài khoản ACTIVE có STUDENT, lớp và môn ACTIVE. Chỉ chuyển ENROLLED sang WITHDRAWN hoặc COMPLETED. Khóa chính ngăn cấp lại cặp đã có kể cả sau khi rút. Điều kiện UPDATE theo trạng thái hiện tại chặn form cũ. STUDENT vẫn thấy lịch sử WITHDRAWN ở module này; 2D/2E chỉ cấp quyền đọc môn/lớp theo ENROLLED hoặc COMPLETED.
- Transaction kiểm tra ADMIN và phiên, khóa user sinh viên rồi khóa offering/môn. Khóa offering phối hợp với 2E; khóa user cùng quy ước bắt đầu lượt thi. Mỗi thay đổi có audit cùng transaction, lưu cả hai ID. Kiểm tra phân công lớp của đề PUBLISHED đang mở trước khi kết thúc ghi danh, xét ưu tiên phân công cá nhân. Với đề liên kết đã có lượt của sinh viên, Service chặn thay đổi vì exam_attempts không ghi offering nguồn. Đây là cách bảo toàn lịch sử khi có nhiều đường cấp quyền.
- File mới: EnrollmentDao.java, EnrollmentManagementService.java, EnrollmentServlet.java, model/EnrollmentPage.java, WEB-INF/views/academic/enrollment-{list,form,detail}.jsp, scripts/VerifyEnrollments.java. Sửa account.jsp, scripts/smoke-test.ps1, scripts/VerifySubjects.java và tài liệu này.

| Nhóm kiểm tra | Kết quả |
|---|---|
| Maven Wrapper clean package | PASS, javac release 21, WAR. Các script dưới scripts chạy riêng. |
| Giả lập và hồi quy | PASS VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction. VerifyUserDirectory đạt với SELECT trên dev. |
| MySQL 9.6 cô lập 13367 và Tomcat 10.1 cổng 18082 | PASS VerifyRoles, VerifySubjects, VerifyOfferings và VerifyEnrollments với fixture V1–V5 và phiên HTTP thật. Bao gồm đăng ký trùng đồng thời 303/409, đóng lớp song song ghi danh, phát hiện ghi danh đã kết thúc, rollback khi audit lỗi, bảo vệ quyền thi đang mở và lượt thi, từ chối đối tượng ngoài phạm vi, CSRF, escape HTML, kiểm tra bộ lọc và thứ tự sắp xếp. |
| Tích hợp 2D/2E | PASS WITHDRAWN vẫn có lịch sử nhưng mất quyền đọc môn/lớp từ ghi danh này, COMPLETED giữ quyền đọc. Đóng lớp có một phân công thi và ghi danh thực tế giữ bản ghi, audit ghi chính xác số lượng cả hai. Các trạng thái nghiệm thu trước giữ nguyên. |
| Bố cục | PASS Edge headless trên HTML thực từ Tomcat, đã loại CSRF, dùng CSS dự án. List, form và detail vừa chiều rộng 390 và 1280 px. Đã xem ảnh form mobile và danh sách desktop. |
| Nghiệm thu còn lại | NOT RUN thao tác trực tiếp trên thiết bị cảm ứng và fixture kiểm chứng riêng phân công cá nhân chồng cửa sổ phân công lớp khi đổi ghi danh. |

Chạy lại với schema fixture rỗng V1–V5 trên loopback 13367, tên role_test_<32 ký tự hex thường> theo điều kiện VerifyRoles, khai báo DB_URL/DB_USER/DB_PASSWORD riêng. Sau khi build, dùng scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port <cổng trống> -EnrollmentMysql. Script chạy cả các suite 2C/2D/2E trước 2F. MySQL test tách riêng khỏi online_exam_dev.

## 2G · Lớp hành chính và thành viên lớp

Hai module còn thiếu ở dòng 2 của crud-roadmap là SchoolClassDao và ClassStudentDao. 2G là mã tiểu giai đoạn dùng cho gói này. Ngân hàng câu hỏi thuộc dòng 3. Trạng thái riêng của 2B–2F giữ theo các mục trước.

| Module | Trạng thái | Bằng chứng nghiệm thu |
|---|---|---|
| Quản lý lớp hành chính | COMPLETED | MySQL và HTTP thật: thêm, sửa, mã trùng, trường bắt buộc, tra cứu, lọc/tìm, phân trang, quyền theo vai trò, hai cập nhật cạnh tranh, rollback audit, archive giữ thành viên và lớp học phần đang tham chiếu. |
| Quản lý thành viên lớp | COMPLETED | MySQL và HTTP thật: thêm, rời, tái gia nhập, trùng khóa kép, hai request thêm đồng thời, thao tác sai, ID thiếu bản ghi, giảng viên đọc đúng lớp, sinh viên chỉ thấy bản thân, lịch sử vẫn truy cập được và audit giữ thời điểm rời trước khi tái gia nhập. |

**Sử dụng.** Từ trang tài khoản chọn Lớp hành chính. GET /{admin,teacher,student}/classes tra cứu theo mã/tên, trạng thái, thứ tự mã và phân trang. GET .../classes/detail?id=… xem chi tiết và danh sách thành viên, lọc theo mã/tên, trạng thái, sắp theo tên và phân trang. GET/POST /admin/classes/new, GET/POST /admin/classes/edit, POST /admin/classes/archive. POST /admin/classes/membership nhận join, leave hoặc rejoin. Khi thêm dùng ID tài khoản sinh viên. Filter bảo vệ route và CSRF; sau POST thành công trả 303.

**Quan hệ và quyền.** ADMIN quản lý lớp và quan hệ thành viên; khi thêm hoặc tái gia nhập, cả lớp và tài khoản STUDENT phải ACTIVE. TEACHER đọc lớp có course_offerings.teacher_id của mình. STUDENT đọc lớp từng có quan hệ class_students và chỉ thấy tư cách cá nhân. Thay đổi thành viên lớp hành chính không tự ghi danh lớp học phần. Archive cập nhật classes.status. Khóa chính (class_id,student_id) giữ một quan hệ xuyên các lần rời/tái gia nhập. LEFT có left_at; lần tái gia nhập mới cập nhật joined_at và xóa left_at, với khoảng thời gian cũ được giữ trong audit_logs.detail_json.

**Transaction.** Service xác minh ADMIN và phiên trong transaction, khóa hàng lớp và so updated_at từ form. Thao tác thành viên khóa thêm user và cập nhật phiên bản lớp. Điều kiện trạng thái trên UPDATE, khóa kép, UNIQUE(class_code) và audit cùng transaction bảo vệ cả trường hợp retry và ghi đồng thời.

**File.** SchoolClassDao.java và ClassStudentDao.java phụ trách hai bảng. ClassManagementService.java, SchoolClassServlet.java và ClassDirectory.java dùng chung cho hai module. View gồm academic/class-list.jsp, class-form.jsp, class-detail.jsp và class-{filters,paging,token}.jspf. Đã cập nhật account.jsp và assets/css/subjects.css. Kiểm thử thêm scripts/VerifyClasses.java và tích hợp với scripts/VerifySubjects.java, scripts/smoke-test.ps1.

**Kiểm thử thực tế.** PASS Maven Wrapper clean package, Java release 21. PASS VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction, VerifyUserDirectory và các suite VerifyRoles, VerifySubjects, VerifyOfferings, VerifyEnrollments, VerifyClasses. Suite tích hợp dùng Tomcat 10.1 cổng 18082, MySQL 9.6 mới tại 127.0.0.1:13367. Schema test lấy bằng SHOW CREATE TABLE; chỉ đọc metadata và SELECT trên dev. Không chạy migration hoặc seed. Để chạy lại trên schema fixture rỗng, cấu hình credential test qua môi trường theo VerifyRoles rồi chạy scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port <cổng trống> -ClassMysql.

PASS Edge headless trên HTML do Tomcat trả về với CSS dự án, đã bỏ trường CSRF: danh sách, chi tiết/thành viên và form ở 390 và 1280 px. Đã sửa encoding UTF-8 trong fragment bộ lọc và giữ bảng thành viên cuộn ngang trên mobile. NOT RUN thao tác trên thiết bị cảm ứng thật. Các bài thử câu hỏi/đáp án chưa áp dụng trong gói học vụ này.

## Giai đoạn 3 · Ngân hàng câu hỏi

Roadmap giao giai đoạn 3 cho Trung. 3A–3C là mã bàn giao cho ba module trong giai đoạn này.

| Module | Trạng thái | Phạm vi nghiệm thu |
|---|---|---|
| 3A · Chủ đề | COMPLETED | ADMIN quản lý cây; TEACHER tạo/sửa trong môn phụ trách. Khóa cây theo môn, kiểm tra cha cùng môn, chu trình và mã duy nhất trong môn. Giữ nguyên môn khi sửa. Chặn sửa chủ đề có câu đã đưa vào đề. V3 không có cột trạng thái để lưu trữ chủ đề. |
| 3B · Ngân hàng | PARTIAL | Giáo viên tạo/sửa ngân hàng sở hữu, đặt PRIVATE/SHARED; ADMIN tra cứu metadata. Số câu đếm theo bank_id. Tên ngân hàng có thể trùng theo V3. Chặn sửa ngân hàng đã có câu trong đề. Phạm vi đọc SHARED của giáo viên khác chờ quyết định trong roadmap. |
| 3C · Câu hỏi và đáp án | PARTIAL | Đã nghiệm thu tạo/sửa nháp trong ngân hàng sở hữu, lưu version và options cùng transaction, công bố và lưu trữ câu hỏi. Còn quyền đọc nội dung SHARED ngoài sở hữu và ca có tệp đính kèm thực tế. |

**Sử dụng.** Từ tài khoản ADMIN hoặc TEACHER chọn Chủ đề, Ngân hàng câu hỏi hoặc Câu hỏi. GET /{admin,teacher}/{topics,banks,questions} mở danh sách; GET /detail?id=… dưới mỗi đường dẫn mở chi tiết. GET/POST /new và /edit dùng cho vai trò có quyền ghi. POST /teacher/questions/publish và /teacher/questions/archive đổi trạng thái. Danh sách câu hỏi có bộ lọc môn, ngân hàng, chủ đề, loại, độ khó và trạng thái. ADMIN chỉ tra cứu metadata của câu hỏi. JSP hiển thị văn bản đã escape; STUDENT không có đường dẫn soạn thảo hoặc xem đáp án.

**Dữ liệu và lịch sử.** Chủ đề tùy chọn của câu phải cùng môn với ngân hàng. Chủ sở hữu và tác giả lấy từ phiên. Mỗi câu có ít nhất hai phương án khác nhau, không rỗng. SINGLE_CHOICE cần đúng một đáp án đúng; MULTIPLE_CHOICE cần ít nhất một. Sửa nháp tạo version_no mới dưới khóa question. Thay đổi question, version, options và audit dùng chung một connection. Đối chiếu dấu phiên bản từ audit để phát hiện form cũ. Khóa phiên và kiểm tra vai trò trong Service trước khi đọc/ghi. Câu đã công bố hoặc có version được đề tham chiếu bị chặn sửa. Sửa nháp có attachment trên phiên bản hiện hành bị chặn để bảo toàn liên kết tệp.

**File triển khai.** DAO riêng gồm TopicDao.java, QuestionBankDao.java, QuestionDao.java. Ba module dùng chung QuestionCatalogDao.java, model/QuestionCatalog.java, QuestionBankService.java và QuestionCatalogServlet.java. JSP nằm trong WEB-INF/views/question/{list.jsp,detail.jsp,form.jsp,common.jspf}. Đã thêm scripts/VerifyQuestionCatalog.java và cập nhật account.jsp, scripts/VerifySubjects.java, scripts/smoke-test.ps1 cùng tài liệu tiến độ.

**Kiểm thử thực tế.** Maven Wrapper clean package dùng javac release 21. Các suite nghiệm thu chạy độc lập với Surefire.

- PASS MySQL 9.6 cô lập (13367) và Tomcat 10.1 (18082), phiên ADMIN/TEACHER/STUDENT thật. VerifyQuestionCatalog kiểm tra phân trang/lọc, quan hệ cha/con, chủ đề sai môn, mã trùng, cạnh tranh cập nhật, quyền sở hữu, thiếu/sai CSRF, từ chối phiên cũ và bảo mật đáp án. Lỗi audit được chèn ở cả ba module; lỗi ghi phương án khi tạo và khi sửa đều rollback. Kiểm tra sau rollback gồm nội dung, lựa chọn, version và dấu phiên bản. Fixture exam_questions xác minh chặn sửa câu, ngân hàng và chủ đề đã dùng.
- PASS hồi quy VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction, VerifyUserDirectory, VerifyRoles, VerifySubjects, VerifyOfferings, VerifyEnrollments và VerifyClasses. Tất cả kiểm thử ghi dùng schema thử riêng.
- PASS Edge headless trên HTML Tomcat đã loại trường CSRF: danh sách, chi tiết, form của cả ba module tại 390 và 1280 px (18 bố cục); kiểm tra tiếng Việt dài, bốn lựa chọn và thêm/bỏ phương án. NOT RUN thiết bị cảm ứng vật lý và fixture draft có attachment thực.
- Để chạy lại: dùng schema test rỗng V1–V5 và biến môi trường riêng theo điều kiện VerifyRoles (loopback 13367, role_test_<32 ký tự hex thường>), build WAR rồi chạy scripts/smoke-test.ps1 -TomcatHome <Tomcat-10.1> -Port <cổng trống> -CatalogMysql. Các trạng thái 2B–2G giữ theo biên bản trước.

## Giai đoạn 4 · Đề và phân công

Roadmap gộp quản lý đề, câu thuộc đề, phân công và mẫu chính sách trong một dòng. Trong gói này 4A, 4B, 4C là ba phần nghiệm thu. Chức năng mẫu chính sách chỉ gồm chọn mẫu hiện có và chụp cấu hình khi công bố. Việc quản lý danh mục mẫu thuộc phạm vi riêng.

| Phần | Cách sử dụng | Quy tắc |
|---|---|---|
| 4A · Cấu hình đề | TEACHER mở /teacher/exams để tìm kiếm, lọc trạng thái, đổi thứ tự, phân trang và tạo đề. Chọn tên đề để xem hoặc sửa. ADMIN tra cứu ở /admin/exams. | Chỉ chủ đề thi có quyền ghi. Lưu thời lượng, điểm đạt, giới hạn lượt, hướng dẫn, trộn câu/phương án, quy tắc lấy điểm giữa các lượt và chế độ công bố. Publish chụp cấu hình và các trường của mẫu giám sát. |
| 4B · Biên soạn | Trong chi tiết đề nháp, giáo viên lọc theo ngân hàng, chủ đề, độ khó, thêm/loại phiên bản, chỉnh thứ tự và điểm. Trang chi tiết hiển thị số câu và tổng điểm. | Kiểm tra phiên bản mới nhất, câu PUBLISHED, đúng môn, cả ngân hàng và câu thuộc giáo viên, phương án và số đáp án đúng hợp lệ. Phiên bản có tệp đính kèm bị loại khỏi danh sách và bị từ chối tại Service. Khi đã dùng trong đề, cơ chế giai đoạn 3 bảo vệ phiên bản. |
| 4C · Phân công và lịch | Trên đề PUBLISHED, giáo viên chọn lớp học phần hoặc cá nhân, nhập hai mốc UTC và số lượt ghi đè tùy chọn. Sinh viên xem /student/schedule. | Lớp phải cùng môn, đang mở, do giáo viên phụ trách và có ghi danh hợp lệ. Chọn cá nhân từ sinh viên đang học trong một lớp hợp lệ. Lịch cá nhân đã cấp được lưu độc lập. Chỉ sửa/thu hồi trước giờ mở và khi đề chưa có lượt thi. |

V4 dùng exams.max_attempts và max_attempts_override trên từng loại phân công. Giá trị hợp lệ 1–32767, override trống lưu SQL NULL. Lịch liệt kê rõ từng cửa sổ và giá trị cấu hình, không cộng hai giới hạn. Lượt thực tế sẽ được kiểm soát ở giai đoạn 5. CRUD contract mô tả ưu tiên override cá nhân, lớp hợp lệ có ID nhỏ nhất, rồi mặc định đề; roadmap vẫn yêu cầu chốt trường hợp nhiều lớp và lượt hủy. Phạm vi chia sẻ ngân hàng và công thức PARTIAL_CREDIT vẫn mở.

Ghi dữ liệu dùng POST/CSRF/PRG, xác minh phiên và vai trò trong transaction. Các thao tác trên cùng đề khóa hàng exams trước khi đọc dấu phiên bản từ audit_logs. Dấu phiên bản áp dụng chung cho cấu hình, câu và lịch. Xung đột trả HTTP 409. Audit và thay đổi dữ liệu commit cùng nhau. Trạng thái lần lượt DRAFT → PUBLISHED → CLOSED → ARCHIVED. Chặn đóng khi đang có lượt hoặc cửa sổ đang mở. ADMIN đọc metadata và lịch. Truy vấn lịch STUDENT chỉ lấy thông tin phân công, tiêu đề và giới hạn.

**File triển khai** gồm dao/ExamDao.java, dao/ExamQuestionDao.java, dao/ExamAssignmentDao.java, service/ExamService.java (gồm Config và Detail), controller/ExamServlet.java và WEB-INF/views/exam/{list.jsp,detail.jsp,schedule.jsp,header.jspf,keys.jspf,config.jspf,calendar.jspf}. account.jsp thêm liên kết theo vai trò. scripts/VerifyExams.java dùng chung fixture và session với VerifySubjects.java. scripts/smoke-test.ps1 thêm tùy chọn -ExamMysql.

Để nghiệm thu lại trên một schema fixture rỗng V1–V7 riêng, đặt DB_URL trỏ 127.0.0.1:13367/role_test_<32 hex>, khai báo credential thử và JAVA_HOME trong tiến trình, chạy Maven Wrapper clean package rồi chạy scripts/smoke-test.ps1 -TomcatHome <đường dẫn Tomcat 10.1> -Port <cổng trống> -ExamMysql. Suite tự kiểm tra tên schema, cổng và trạng thái fixture trước khi ghi.


### Nghiệm thu 21/11/2026

| Phần | Trạng thái | Bằng chứng và giới hạn |
|---|---|---|
| 4A · Quản lý đề | COMPLETED trong phạm vi quản lý đề | Đã tạo/sửa, kiểm tra thời lượng, giới hạn lượt 0 và vượt SMALLINT, lưu cấu hình và snapshot mẫu, từ chối công bố đề rỗng, chạy toàn bộ vòng đời trạng thái và bảo vệ cửa sổ đang mở/lượt đã bắt đầu. |
| 4B · Biên soạn | PARTIAL | Đã nghiệm thu câu thuộc chủ sở hữu, ghim phiên bản, đề sai môn, phiên bản thiếu, câu nháp/trùng, thêm/loại, tính tổng và giao dịch. Fixture có bản ghi attachment bị từ chối. Chia sẻ giữa giáo viên còn mở; tệp vật lý chưa được nghiệm thu. |
| 4C · Phân công và lịch | PARTIAL | Đã nghiệm thu lịch lớp/cá nhân, giới hạn ghi đè, khoảng thời gian sai, lớp thiếu, cá nhân không hợp lệ, phân công trùng, thu hồi và bảo vệ lịch sử. Hai lịch chồng nhau hiển thị được đồng thời. Chính sách áp dụng khi nhiều lớp cùng hợp lệ và cách tính lượt hủy còn cần chốt trước giai đoạn 5. |

- PASS Maven Wrapper clean package, javac release 21, WAR có đủ servlet và JSP giai đoạn 4. Surefire báo No tests to run. Các kết quả nghiệp vụ bên dưới đến từ script riêng.
- PASS MySQL 9.6 scratch tại 127.0.0.1:13367 và Tomcat 10.1 tại 127.0.0.1:18084. Các test ghi dùng schema riêng. Đã thử phiên ADMIN, hai phiên độc lập của giáo viên sở hữu, giáo viên khác, STUDENT và guest. Các thao tác đồng thời sửa cấu hình, thêm cùng câu và phân công cùng lớp đều cho một HTTP 303 và một HTTP 409. Lỗi audit cưỡng bức sau ghi của cả ba module trả 503 và rollback dữ liệu.
- PASS ca 2F: khi cửa sổ lớp đang mở và chưa có lịch cá nhân, rút ghi danh trả 409. Sau khi cấp lịch cá nhân trùng cửa sổ, rút ghi danh trả 303; lịch cá nhân vẫn xuất hiện. Sinh viên không nhận nội dung câu hỏi khi xem lịch. Không cấp hoặc cộng lượt trong kiểm thử này.
- PASS hồi quy VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction, VerifyUserDirectory, VerifyRoles, VerifySubjects, VerifyOfferings, VerifyEnrollments, VerifyClasses, VerifyQuestionCatalog. VerifyUserDirectory đọc dữ liệu dev bằng SELECT; các bài thử ghi dùng fixture cô lập hoặc JDBC giả lập.
- PASS scripts/verify-exam-layout.ps1 trên Edge headless: danh sách, đề nháp, phân công, lịch sinh viên ở 390 và 1280 px (8/8 không tràn ngang). HTML dùng trong kiểm tra lấy từ Tomcat và bỏ giá trị CSRF trước khi lưu vào target. Lần chạy đầu phát hiện JSP fragment sai encoding; sau khi khai báo UTF-8 từng file, ca HTTP tiếng Việt và bộ hồi quy chạy thành công.
- NOT RUN thao tác cảm ứng trên thiết bị vật lý, phân phối tệp câu hỏi thật, kiểm tra tải lớn hoặc quá trình bắt đầu/chấm lượt thi. Trạng thái các giai đoạn 1–3 giữ theo biên bản trước.

## Giai đoạn 5 · Làm bài và tích hợp chấm khi nộp

Roadmap chính thức đặt Làm bài ở giai đoạn 5 và Chấm và công bố ở giai đoạn 6. Các mã 5A–5C dưới đây là phạm vi bàn giao chung của lượt triển khai này.

| Module | Trạng thái | Phạm vi bàn giao |
|---|---|---|
| 5A · Cấp và tiếp tục lượt | PARTIAL | Sinh viên có đúng một phân công hiệu lực, đề PUBLISHED và cấu hình được hỗ trợ có thể bắt đầu. Mở lại trả về cùng lượt. Nhiều phân công cùng hiệu lực, lịch sử CANCELLED hoặc INVALIDATED cần quyết định của nhóm trước khi cấp lượt mới. |
| 5B · Làm bài | COMPLETED cho trắc nghiệm đã nghiệm thu | Ghim phiên bản và thứ tự khi bắt đầu. Có radio/checkbox, điều hướng câu, đồng hồ, trạng thái lưu, autosave, lưu thủ công và khôi phục khi tải lại. |
| 5C · Nộp, chấm và xem kết quả | PARTIAL | Nộp thủ công hoặc tự nộp khi hết giờ, xử lý tập lựa chọn, chấm đúng toàn bộ, xét đạt và chọn điểm giữa các lượt. PARTIAL_CREDIT và công bố MANUAL cần chính sách được duyệt. |

**Đường dẫn.** Từ /student/schedule chọn “Kiểm tra quyền vào thi”. GET /student/attempts?action=start&exam=… hiển thị tình trạng và giới hạn. POST start giữ khóa hàng sinh viên, đề và phân công/ghi danh. Event ATTEMPT_START lưu loại và ID phân công trong audit_logs.detail_json. Các lần mở bài, lưu và nộp trước hạn kiểm tra lại đúng phân công đó. Lượt cũ thiếu dấu nguồn phân công không tự chuyển sang phân công khác. Số lượt tính theo cặp exam_id/student_id; override của đúng một phân công hoặc mặc định đề. Số thứ tự là max(attempt_no)+1. ID lượt gần nhất trên form được so với DB dưới khóa, để retry form cũ sau khi đã nộp không cấp một lượt mới. Lịch cá nhân ngoài cửa sổ chặn fallback sang lớp theo hợp đồng. Khi nhiều phân công cùng hợp lệ, yêu cầu hiện tại của nhóm ưu tiên chặn an toàn.

**Trong lượt.** GET /student/attempts?action=take&id=… dùng attempt_questions → exam_questions → question_versions và attempt_option_orders. Thứ tự được trộn một lần và lưu trong cùng transaction tạo lượt. Deadline UTC là mốc sớm hơn giữa thời điểm bắt đầu cộng thời lượng và giờ đóng phân công. POST save chỉ chấp nhận lựa chọn thuộc snapshot, kiểm tra chủ sở hữu, phiên, quyền còn hiệu lực, trạng thái và deadline. Audit ID của lần lưu câu là dấu phiên bản. Retry cùng tập chọn là idempotent, request cũ có tập chọn khác bị trả 409. Trình duyệt tuần tự hóa autosave từng câu và báo khi cần thử lại.

**Nộp và chấm.** Trang xác nhận dùng GET action=confirm. POST submit khóa lượt, so sánh tập chọn với đáp án của phiên bản ở server, chấm từng câu trên points_snapshot và ghi điểm chi tiết, tổng điểm, phần trăm, điều kiện đạt, trạng thái cùng audit trong một transaction. Câu bỏ trống được 0; câu nhiều lựa chọn phải đúng toàn bộ tập. Timeout do server quyết định. Bộ xử lý của Tomcat kiểm tra theo lô 50 lượt mỗi 15 giây, tự nộp khi trình duyệt đã đóng và tiếp tục quét khi ứng dụng khởi động lại. Trong thời gian máy chủ dừng, trạng thái có thể chờ xử lý; yêu cầu lưu đến muộn vẫn bị từ chối.

**Kết quả.** GET /student/attempts, /teacher/attempts và /admin/attempts. HIGHEST chọn điểm lớn nhất, hòa chọn attempt_no nhỏ nhất; LATEST/FIRST dùng thứ tự lượt. Chỉ xét lượt đã nộp và có điểm. IMMEDIATE hiển thị ngay; AFTER_CLOSE xét cửa sổ còn lại của chính sinh viên và lượt đang mở; MANUAL giữ ẩn. Bài làm và lịch sử sinh viên không trả khóa đáp án/lời giải. Giáo viên xem đề sở hữu. Với ADMIN, schema chưa có quan hệ giao nhiệm vụ tra cứu độc lập, nên truy vấn chỉ trả đề có created_by trùng người xem; quyền tra cứu rộng hơn cần nhóm xác nhận.

**File.** dao/AttemptDao.java (truy vấn, snapshot, câu trả lời, điểm); service/AttemptService.java (quyền, giao dịch, deadline), service/AttemptExpiry.java (vòng đời bộ xử lý timeout); controller/AttemptServlet.java; WEB-INF/views/attempt/{start,take,confirm,history}.jsp; assets/js/attempt.js. account.jsp và exam/calendar.jspf thêm điều hướng. Bộ kiểm thử gồm scripts/VerifyAttempts.java, scripts/verify-attempt-browser.mjs, scripts/smoke-test.ps1 và scripts/verify-exam-layout.ps1.

**Chạy lại.** Build bằng Maven Wrapper clean package. Chuẩn bị schema fixture rỗng riêng V1–V7 tại 127.0.0.1:13367/role_test_<32 hex>, dùng credential thử và JAVA_HOME trong tiến trình. Chạy scripts/smoke-test.ps1 -TomcatHome <Tomcat10.1> -Port <cổng trống> -AttemptMysql. Đặt ATTEMPT_BROWSER=1 để chạy thêm Node 24 và Edge headless trên ứng dụng thật. Sau suite chạy scripts/verify-exam-layout.ps1 -Attempts. Suite -ExamMysql dùng một schema rỗng khác cho hồi quy 2–4.

### Biên bản nghiệm thu 21/11/2026

- PASS Maven Wrapper clean package, javac release 21, target/online-exam.war. Surefire không có test; kết quả tích hợp đến từ các script chạy riêng sau khi build.
- PASS MySQL 9.6 cô lập ở 127.0.0.1:13367 và HTTP qua Tomcat 10.1 ở 127.0.0.1:18085. Đã kiểm tra start hợp lệ, đề nháp, đề dùng PARTIAL_CREDIT, thiếu phân công, ngoài giờ, chồng phân công, trường hợp CANCELLED, override và hết lượt. Hai phiên độc lập cùng start khi chỉ còn một lượt đều đi đến cùng lượt thi. Khi transaction thu hồi phân công hoặc đổi trạng thái enrollment đang giữ khóa, start chờ commit và bị từ chối.
- PASS snapshot câu và phương án, thứ tự sau reload, lưu lại lựa chọn, lặp request, revision cũ, sai câu/option, option của câu khác, truy cập chéo sinh viên và POST sai CSRF. Thay nguồn phân công giữa lượt, logout, thu hồi vai trò, khóa tài khoản và phiên hết hạn đều chặn truy cập. Đã kiểm tra quyền qua HTTP thật của ba vai trò.
- PASS hai submit đồng thời chỉ chấm một lần. Khi save cạnh tranh với submit, điểm cuối khớp với thao tác thắng khóa. Các lỗi ghi thứ tự phương án, điểm chi tiết hoặc audit được kích hoạt có chủ đích trong schema thử và rollback. Lượt chấm một câu đơn đúng và câu đa chọn đủ hai đáp án được 5/5; chọn sai hoặc thiếu đáp án được 0. Lượt bỏ trống được tự chấm 0 sau deadline, kể cả khi không còn trình duyệt hoặc phiên hợp lệ. FIRST, LATEST, HIGHEST và ba chế độ hiển thị điểm đều có ca kiểm thử.
- PASS Edge headless trên ứng dụng thật: ngắt mạng khi đổi lựa chọn, hiển thị lỗi, kết nối lại, thử lưu, reload khôi phục lựa chọn, autosave và điều hướng xác nhận nộp. Thêm 8/8 phép đo chống tràn ngang trên HTML bắt đầu/làm bài/xác nhận/lịch sử tại 390 và 1280 px.
- PASS hồi quy VerifyAuth, VerifyUserWrites, VerifyJdbcTransaction, VerifyUserDirectory, VerifyRoles, VerifySubjects, VerifyOfferings, VerifyEnrollments, VerifyClasses, VerifyQuestionCatalog và VerifyExams. Các bài ghi dùng fixture hoặc JDBC giả lập. VerifyUserDirectory chỉ SELECT trên dev. Suite lượt thi dùng fixture đăng nhập riêng sau khi lần chạy ghép ban đầu gặp giới hạn tần suất đăng nhập của ứng dụng.
- NOT RUN thiết bị cảm ứng vật lý, tải lớn nhiều sinh viên và vận hành nhiều node Tomcat. MANUAL hiện được kiểm tra ở trạng thái ẩn; chưa có cơ chế phê duyệt công bố thủ công. PARTIAL_CREDIT, quyền ADMIN ngoài đề có bằng chứng phụ trách, chính sách chồng phân công và cách tính lượt hủy/vô hiệu cần nhóm chốt. Chưa triển khai điều chỉnh điểm, phân phối attachment hoặc giám sát.


## Bổ sung 5D · Đánh giá trước khi phê duyệt V8

V4 lưu hai cờ đảo thứ tự nhưng thiếu cấu hình chế độ chọn câu và số câu cần rút trên exams. Với FIXED, giáo viên thêm thủ công 40 câu từ ngân hàng 50 câu vào đề nháp ở /teacher/exams rồi công bố. exam_questions ghim question_version_id, points và fixed_order. Service chặn sửa nội dung câu đã công bố và chặn đổi trạng thái câu đã được đề tham chiếu. Không bổ sung câu nguồn từ ngân hàng sau publish.

V5 đủ để lưu tập thực nhận. Khi bắt đầu lượt, AttemptDao.snapshot hiện sao chép toàn bộ tập đã cấu hình vào attempt_questions, gồm exam_question_id, display_order và points_snapshot. attempt_option_orders lưu thứ tự phương án. Reload đọc snapshot cũ. Chấm điểm cộng points_snapshot của các câu thuộc lượt; tổng tối đa được xác định bởi snapshot và ghi vào exam_attempts.max_score khi chấm.

Đề xuất tối thiểu cho V8 (chưa tạo hoặc chạy): bổ sung vào exams một cột chế độ bắt buộc mặc định FIXED và một cột số câu nguyên cho phép NULL. Ràng buộc FIXED đi với NULL; RANDOM_PER_ATTEMPT đi với số dương. Service kiểm tra số cần rút không vượt số question_id khác nhau đủ điều kiện khi lưu cấu hình và dưới khóa khi publish. Các đề cũ tiếp tục dùng toàn bộ exam_questions. Giữ nguyên 34 bảng, quan hệ phiên bản và snapshot; không dùng JSON chính sách để lưu cấu hình này.

Sau khi được duyệt: giáo viên chọn 50 phiên bản nguồn khi đề còn nháp, đặt chế độ ngẫu nhiên và số cần rút 40. Trong transaction cấp lượt mới, server lấy mẫu không hoàn lại bằng SecureRandom. Nếu tắt đảo thứ tự, sắp lại các câu trúng theo fixed_order trước khi lưu. Resume không lấy mẫu. Với nguồn có điểm khác nhau và rút ít hơn tổng số câu, tổng tối đa giữa các lượt có thể khác nhau; HIGHEST hiện so total_score. Cần chốt quy tắc trước khi cho phép trường hợp đó. Phương án ban đầu đề xuất là chỉ cho rút tập con từ nguồn đồng điểm.

Nghiệm thu 5D: NOT RUN build, MySQL, HTTP, concurrency/rollback và responsive cho tính năng mới do dừng ở bước phê duyệt schema. Biên bản 4–5C là bằng chứng cho luồng hiện có. Khi kiểm thử FIXED với hai tài khoản STUDENT trên fixture cô lập, cấp mỗi người đúng một phân công hiệu lực, bắt đầu từ /student/schedule, đối chiếu tập exam_question_id của hai lượt với đúng 40 dòng đã chọn. Ghi lại display_order của câu/phương án trước và sau tải lại. Với RANDOM sau triển khai, đối chiếu mỗi lượt có đúng 40 question_id khác nhau thuộc 50 nguồn, chấm trên 40 snapshot; không yêu cầu hai lượt phải khác nhau. Giữ nguyên trạng thái 5A và 5C.

### 5D sau phê duyệt V8 · Chọn câu theo từng lượt

V8 thêm exams.selection_mode và exams.question_count. Đề có trước V8 nhận FIXED và NULL. Build/deploy WAR không tự nâng schema. V8 mới được chạy trên MySQL cô lập; online_exam_dev cần quyết định triển khai riêng trước khi dùng bản WAR này.

**Thực hành với hai sinh viên.** Tại /online-exam/teacher/exams, tạo đề nháp và chọn môn. Với FIXED, thêm đúng 40 phiên bản trong ngân hàng 50 câu. Với RANDOM_PER_ATTEMPT, thêm cả 50 câu làm tập nguồn với cùng trọng số, lưu cấu hình “Ngẫu nhiên mỗi lượt”, số câu 40, rồi công bố. Có thể khai báo mục tiêu số câu khi tạo nháp; publish luôn kiểm tra lại toàn bộ nguồn. Phân công cho mỗi sinh viên đúng một cửa sổ hiệu lực. Mở hai phiên trình duyệt độc lập, vào /online-exam/student/schedule và bắt đầu thi. Kiểm tra 40 câu mỗi lượt, tải lại rồi đăng xuất/đăng nhập lại. Nếu có lượt thứ hai, đối chiếu theo ID lượt; hai tổ hợp ngẫu nhiên tình cờ giống nhau vẫn hợp lệ.

**Kỹ thuật.** ExamService khóa đề, kiểm tra quyền, phiên bản, số câu và trọng số trước công bố. exam_questions cố định tập nguồn theo question_version_id. AttemptDao dùng SecureRandom lấy mẫu không hoàn lại trong transaction cấp lượt mới. Khi tắt trộn câu, sắp tập đã rút theo fixed_order. attempt_questions và attempt_option_orders lưu tập đã cấp và thứ tự thực tế. Luồng resume dùng snapshot cũ; autosave và chấm điểm chỉ đọc các câu của lượt. Tổng điểm tối đa của ví dụ bằng 40 nhân trọng số chung. Chính sách nhiều phân công và lượt hủy của 5A, công bố điểm của 5C giữ theo biên bản trước.

**File thuộc 5D.** database/migrations/V8__add_exam_question_selection.sql, ExamDao.java, ExamQuestionDao.java, ExamService.java, ExamServlet.java, AttemptDao.java, exam/config.jspf, exam/detail.jsp, scripts/VerifyAttempts.java, README.md và tài liệu tiến độ này.


**Nghiệm thu 21/11/2026 — 5D COMPLETED.**
- PASS Maven Wrapper clean package (release 21). PASS nâng một đề PUBLISHED có trước V8 trên MySQL 9.6 scratch cổng 13368: mode FIXED, count NULL, giữ thời lượng, trạng thái và số lượt.
- PASS MySQL 9.6 scratch cổng 13367 và Tomcat 10.1 cổng 18085 với hai sinh viên. FIXED chọn 40 từ 50; RANDOM chọn 40 từ nguồn 50. Kiểm tra đủ 40 question_id phân biệt, thuộc nguồn theo từng chế độ, nội dung HTML chỉ có 40 câu, khóa đáp án/lời giải ẩn. Hai request start cùng sinh viên cho đúng một lượt; lượt thứ hai có snapshot riêng. Không dùng kiểm tra xác suất yêu cầu các lượt phải khác nhau.
- PASS từ chối rút 0, rút 51/50 và nguồn khác trọng số. Chèn lỗi ghi attempt_questions hoặc audit làm rollback toàn bộ. Lựa chọn của câu không được cấp bị từ chối. Một câu đúng trong 40 câu đồng điểm cho kết quả 1/40, nộp lặp giữ nguyên kết quả. Đăng nhập lại tiếp tục đúng tập và thứ tự; Edge thật xác minh mất mạng, retry autosave, reload và xác nhận nộp trên lượt ngẫu nhiên.
- PASS hồi quy giai đoạn 4 và 5 gồm VerifyExams, VerifyAttempts, bộ role/học vụ/ngân hàng, thu hồi phiên, transaction và audit. PASS Edge 390/1280 px trên 4 trang quản lý/lịch và 4 trang lượt thi. NOT RUN thiết bị cảm ứng vật lý và tải lớn. Các blocker trước đây của 5A/5C giữ nguyên.
- Chạy lại bằng suite -AttemptMysql với schema scratch rỗng V1–V8 theo hướng dẫn giai đoạn 5; đặt ATTEMPT_BROWSER=1 để kiểm thử mất mạng trong Edge. Dùng schema rỗng riêng cho -ExamMysql.

## Giai đoạn 7 · Giám sát và review — phần 7A

**Gửi tín hiệu.** POST /online-exam/student/proctoring/events, Content-Type application/x-www-form-urlencoded, tối đa 1024 byte, Content-Length xác định. Form chỉ có csrf (từ phiên), attempt (ID lượt), key (UUID dạng chuẩn chữ thường), code và occurred tùy chọn (UTC kết thúc bằng Z, tối đa mili giây). Ví dụ trong client thử của sinh viên đã đăng nhập: gửi csrf từ form của phiên, ID lượt đang mở, UUID mới và code=CONNECTION_RESTORED. Giữ cùng UUID, loại và thời gian khai báo nếu retry. 201 là đã ghi; 204 là đã nhận trước đó. Cùng khóa nhưng nội dung khác trả 409. Body sai 400, sai CSRF 403, sai chủ hoặc không có lượt 404, quá kích thước 413, quá hạn mức 429. Lỗi database trả 503. Giao diện làm bài không tự gửi tín hiệu.

**Nguồn và policy.** V4 lưu mẫu proctoring_policies và policy_snapshot_json trên đề; cấu hình áp dụng là snapshot khi publish, không có override giám sát riêng trên assignment. 7A đọc warn_on_focus_loss cho TAB_HIDDEN/WINDOW_BLUR, require_fullscreen cho FULLSCREEN_EXIT, detect_paste cho PASTE_ATTEMPT. CONNECTION_LOST và CONNECTION_RESTORED là tín hiệu client được phép ghi INFO. Các ngưỡng max_tab_switches, max_fullscreen_exits, max_parallel_sessions và cờ camera thuộc snapshot hiện có; chưa dùng chúng để cảnh báo hoặc xử phạt. detail_json chỉ ghi source=BROWSER do server gán. Thời điểm server nhận là UTC của MySQL; client_occurred_at chỉ là khai báo. Chưa có detector, ghi nội dung clipboard hoặc mã thu webcam.

**Liên kết và trạng thái.** V6 có FK proctoring_events.attempt_id → exam_attempts. Từ lượt lấy được student_id và exam_id; không nhận các giá trị đó từ client. attempt_session_id là FK tùy chọn, để NULL khi chưa mở phiên giám sát thiết bị. Phiên đăng nhập được kiểm tra lại qua login_sessions/users và vai trò trong transaction. Lượt được khóa cùng hàng với submit. Chỉ thêm tín hiệu mới khi IN_PROGRESS và trong hạn; retry bản ghi đã có không thay đổi lịch sử. Các sự kiện đến muộn chưa có quy tắc tiếp nhận bù. Không ghi bản sao sự kiện vào audit_logs. Sự kiện, proctoring_evidence và quyết định violation_reviews là ba đối tượng khác nhau. Trạng thái đã xem xét dựa vào review liên kết trực tiếp với event.

**Giới hạn.** Khóa hàng lượt + UNIQUE(attempt_id,client_event_id) chống trùng xuyên node. UUID thuộc phạm vi một lượt; cùng UUID ở lượt khác không phải quyền truy cập. Khóa/quota dùng index (attempt_id,server_received_at); tối đa 30 bản ghi mới mỗi phút cho mỗi lượt. Trước khi gọi JDBC, mỗi node giới hạn 4 POST đồng thời và tối đa 120 request/phút theo phiên. Đây là giới hạn vận hành ban đầu, không phải điểm nghi vấn. Lớp chống tải trong JVM không phải bộ giới hạn request toàn cụm. Retry cùng bản ghi không tiêu tốn quota insert.

**Tra cứu.** GET /online-exam/teacher/proctoring/events và /online-exam/admin/proctoring/events. Cả hai truy vấn theo exams.created_by của người đăng nhập. ADMIN ngoài phạm vi đó cần cơ chế giao nhiệm vụ được duyệt. Tham số tùy chọn: id, attempt, student, code, from, until, sort (oldest/newest), page, size (1–50, mặc định 20); lọc thời gian server theo [from,until). Tổng số và dữ liệu có cùng giới hạn quyền. GET không ghi review hoặc thay đổi bài thi. Index V6 đủ cho tra cứu theo lượt; truy vấn rộng theo thời gian/loại cần đo tải trước khi đề xuất index mới.

**File.** ProctoringEventDao.java (Filter và Page), ProctoringService.java, ProctoringEventServlet.java, AuthenticationFilter.java, WEB-INF/views/proctoring/events.jsp, account.jsp, scripts/VerifyAttempts.java, scripts/verify-exam-layout.ps1 và tài liệu này. V1–V8 và Java Bean giữ nguyên.

**Kiểm thử độc lập.** Build WAR bằng Maven Wrapper clean package. Với schema role_test_<32 hex> rỗng V1–V8 trên MySQL riêng 127.0.0.1:13367, đặt DB_URL/DB_USER/DB_PASSWORD và JAVA_HOME trong tiến trình thử. Chạy scripts/smoke-test.ps1 -TomcatHome <Tomcat10.1> -Port <cổng trống> -AttemptMysql, sau đó scripts/verify-exam-layout.ps1 -Attempts. Hồi quy -ExamMysql dùng schema scratch rỗng khác. Đối với dev, đã SELECT information_schema xác nhận có hai cột V8 của exams; phép kiểm tra này không chứng minh toàn bộ lịch sử migration.


Ví dụ thao tác thủ công trên trang làm bài của sinh viên trong môi trường test. Chạy cùng đoạn gửi hai lần với cùng giá trị body để kiểm tra 201 rồi 204. Chỉ in mã HTTP.

```javascript
const body = new URLSearchParams({
    attempt: new URL(location.href).searchParams.get("id"),
    csrf: document.querySelector('input[name="csrf"]').value,
    key: crypto.randomUUID(),
    code: "CONNECTION_RESTORED",
    occurred: new Date().toISOString()
});
const send = () => fetch("proctoring/events", {method: "POST", body});
console.log((await send()).status, (await send()).status);
```


**Nghiệm thu 7A · COMPLETED trong phạm vi nền tảng.** Maven Wrapper clean package PASS (Java release 21). Các bài JDBC/HTTP chạy riêng với Surefire. PASS MySQL 9.6 scratch cổng 13367, Tomcat 10.1 cổng 18085: hai phiên cùng gửi một UUID trả 201/204; retry giữ một dòng; tái dùng khóa với nội dung khác trả 409. Đã thử thời gian UTC client, snapshot bật/tắt paste, thiếu ID, sai chủ, sai mã, CSRF, trường ngoài allowlist và body lớn. Giữ lại đúng 30 bản ghi khi vượt hạn mức, kể cả khi đổi phiên. Gửi lặp bản ghi đã có chạm hạn mức request. Trigger gây lỗi ghi trả 503 và không để lại sự kiện. Lượt đã nộp/hết giờ, tài khoản khóa, phiên hết hạn và vai trò thu hồi đều bị chặn. Khi request đang đợi, transaction thu hồi phiên commit trước thì request bị từ chối. Khi submit cạnh tranh với event, event chỉ thành công nếu được tiếp nhận khi lượt còn mở.

PASS tra cứu đúng chủ đề, lọc theo loại/thời gian, đếm/phân trang và giới hạn ADMIN. PASS Edge headless cho lịch sử tại 390/1280 px. PASS VerifyAuth, VerifyJdbcTransaction, suite role/học vụ/ngân hàng, VerifyExams, VerifyAttempts, hai chế độ 40/50, autosave offline/reload qua Edge, submit và chấm hết giờ. Truy vấn dùng bind parameter; JSP escape nội dung động. NOT RUN benchmark phân tán nhiều Tomcat node, tải sản xuất, thiết bị cảm ứng vật lý, kiểm toán bảo mật độc lập. Chưa có chính sách retention/xóa, quyền evidence, tiếp nhận bù sau deadline, xử phạt hoặc cấp nhiệm vụ ADMIN ngoài phạm vi chủ đề. Các quyết định đó thuộc giai đoạn sau.

### 7B · Giám sát trình duyệt trên trang làm bài

Trang `attempt/take.jsp` khởi động `assets/js/browser-proctoring.js` khi lượt còn IN_PROGRESS. `AttemptDao` và `AttemptService.Paper` truyền ba cờ chính sách từ snapshot của đề. `visibilitychange` theo dõi trạng thái hidden, `blur/focus` theo dõi cửa sổ còn hiển thị, `requestFullscreen`, `fullscreenElement` và `fullscreenchange` phân biệt vào và thoát toàn màn hình. Listener copy/paste giới hạn trong câu hỏi. Copy được ghi nhận trên trang làm bài, paste phụ thuộc detect_paste. Nút toàn màn hình cần thao tác của sinh viên. Khi API bị từ chối hoặc không được hỗ trợ, sinh viên vẫn tiếp tục làm bài.

Năm mã TAB_HIDDEN, WINDOW_BLUR, FULLSCREEN_EXIT, COPY_ATTEMPT và PASTE_ATTEMPT đi qua POST /student/proctoring/events → ProctoringEventServlet → ProctoringService → ProctoringEventDao → proctoring_events. Client gửi mã, UUID, thời gian quan sát, ID lượt và CSRF. Server kiểm tra phiên, quyền sở hữu lượt, policy và deadline theo giờ server. Trang teacher/proctoring/events hiển thị diễn giải, lượt, sinh viên và giờ server trong phạm vi đề của giáo viên.

Browser trì hoãn blur 350 ms và bỏ blur nếu tab đã ẩn hoặc đã lấy lại focus. Chỉ ghi nhận thay đổi trạng thái, debounce cùng mã 1,5 giây và cách hai lần gửi ít nhất 2,2 giây. Queue trong RAM giữ tối đa 20 sự kiện. Khi offline, chờ online để gửi cùng UUID và thời gian ban đầu. 201/204 lấy sự kiện khỏi queue, 429 chờ ít nhất 60 giây, lỗi mạng/5xx retry có backoff, lỗi quyền/xung đột dừng gửi. Reload, rời trang và hết giờ có thể làm mất tín hiệu chưa gửi. Autosave và nộp bài độc lập với queue. Chỉ quan sát tín hiệu trình duyệt cung cấp; chuyển ứng dụng hợp lệ cũng có thể gây blur. Không thu clipboard, phím gõ hoặc đáp án qua kênh này. Các tín hiệu chỉ phục vụ tra cứu và không tham gia tính điểm.

Các file 7B gồm AttemptDao.java, AttemptService.java, ProctoringService.java, attempt/take.jsp, proctoring/events.jsp, assets/js/attempt.js, assets/js/browser-proctoring.js, scripts/VerifyAttempts.java, scripts/verify-attempt-browser.mjs và tài liệu tiến độ này.

| Trường hợp nghiệm thu | Kết quả | Bằng chứng |
|---|---|---|
| Build Java 21 và đóng gói WAR | PASS | Maven Wrapper clean package; các bài tích hợp chạy riêng với Surefire. |
| Ẩn và quay lại tab, thoát fullscreen, copy vùng chữ câu hỏi | PASS | Edge headless mở tab thứ hai, thoát fullscreen qua Browser API và gọi lệnh copy với vùng chọn. API tiếp nhận qua HTTP. |
| Paste trong câu hỏi, blur lặp, fullscreen không được hỗ trợ | PASS | Phát DOM event trong Edge; gửi 20 blur liên tiếp; mô phỏng fullscreenEnabled=false sau reload. |
| Ghi đúng lượt, CSRF thiếu/sai, truy cập lượt người khác, lịch sử giáo viên | PASS | Tomcat 10.1 và MySQL scratch. SELECT xác minh cả năm mã theo attempt_id. |
| Retry đồng thời, khác payload, hạn mức, lỗi ghi | PASS | HTTP 201/204, 409, 429 và 503; kiểm tra số dòng và rollback qua JDBC. |
| Offline và online, reload, autosave, API giám sát chậm | PASS | Edge nhận lại sự kiện paste sau reconnect, khôi phục đáp án, lưu và chuyển trang xác nhận trong khi request giám sát bị giữ bằng CDP. |
| FIXED và RANDOM_PER_ATTEMPT 40/50 | PASS | Hai sinh viên độc lập, đối chiếu snapshot và điểm trong MySQL. |
| Thiết bị vật lý, clipboard hệ điều hành cho thao tác paste, Alt+Tab cấp hệ điều hành, trình đọc màn hình | NOT RUN | Viewport và DOM event trong trình duyệt headless chỉ kiểm tra được phần hành vi web. |
| Thu hồi phiên, nộp bài, hết giờ và chấm điểm | PASS | VerifyAttempts kiểm tra hết phiên/thu hồi, tranh chấp đồng thời, auto-submit, chặn sự kiện mới sau khi lượt kết thúc và điểm thực nhận. |
| Responsive 390/1280 px | PASS | Edge kiểm tra chiều rộng trang làm bài trực tiếp và năm trang start/take/confirm/history/events. |

**7B COMPLETED** trên MySQL cô lập cổng 13367, Tomcat 10.1 cổng 18085 và Edge headless. Hàng đợi là best effort trên từng trang. Trình duyệt chỉ thấy các thao tác bên trong phạm vi Browser API; kết quả không xác định ý định của sinh viên.

### 7C · Phiên thi và liên lạc với máy chủ

7C thuộc module 7 của roadmap. V1 cho phép nhiều login_sessions cùng user. Khi đăng nhập, backend đặt sessionRef trong HttpSession; V5 gắn lượt với sinh viên và phân công gốc. V6 đã có attempt_sessions và FK ghép từ proctoring_events về đúng phiên và lượt. V4 có max_parallel_sessions nhưng chưa quy định ngưỡng heartbeat. Hai ngưỡng kỹ thuật bên dưới chỉ phục vụ quan sát. V8 tiếp tục quản lý chọn câu. Không cần V9.

**Heartbeat.** Trang làm bài gửi POST /online-exam/student/proctoring/heartbeat ngay khi mở, mỗi 30 giây sau phản hồi thành công và khi trình duyệt báo online. Body chỉ có attempt và csrf. Service khóa phiên đăng nhập hợp lệ, kiểm tra STUDENT, khóa lượt của đúng sinh viên, kiểm tra deadline và phân công gốc trong cùng transaction. HTTP 204 xác nhận máy chủ vừa nhận liên lạc. 401 biểu thị login mất hiệu lực, 403/404 từ chối truy cập, 409 cho lượt hoặc phân công đã đổi, 503 cho lỗi dữ liệu. Heartbeat và tín hiệu nền không cập nhật login_sessions.last_seen_at. DB vẫn kiểm tra giới hạn nhàn rỗi 30 phút và hạn tuyệt đối 8 giờ.

**Danh tính và thời gian.** Backend sinh SHA-256 từ ID lượt và sessionRef phía server để định danh một hàng attempt_sessions cho mỗi cặp lượt/phiên đăng nhập. Chỉ mốc nhận heartbeat hợp lệ theo UTC MySQL được lưu ở last_seen_at. Hai tab chung cookie cập nhật cùng hàng. Một phiên mới hoặc vừa quay lại, trong khi phiên khác còn hợp lệ đã liên lạc trong 90 giây, tạo CONCURRENT_SESSION_DETECTED. Quan sát này không xác định số thiết bị, số người hay ý định. Server không nhận dạng thiết bị bằng IP hoặc User-Agent.

**Chuyển trạng thái.** Worker độc lập quét tối đa 50 ứng viên mỗi 30 giây, khóa và kiểm tra lại từng lượt trước khi đóng phiên và thêm sự kiện. HEARTBEAT_TIMEOUT (DERIVED) cho biết quá 90 giây chưa có heartbeat của phiên. CONNECTION_RESTORED (SERVER) ghi nhận heartbeat hợp lệ trở lại sau khoảng gián đoạn. SESSION_REVOKED, SESSION_EXPIRED và SESSION_ACCESS_CHANGED phản ánh trạng thái backend quan sát khi lượt còn mở. Nếu không có heartbeat đầu tiên thì chưa có phiên thi để theo dõi. Mốc quét có thể trễ khi máy chủ bận; server không biết thời điểm Wi-Fi thực sự bị ngắt. BROWSER ghi nhận offline/online tự báo qua API 7A. Chỉ đường ghi nội bộ được đặt nguồn SERVER hoặc DERIVED. Heartbeat bình thường không tạo event. Khóa lượt và trạng thái phiên giúp retry không nhân đôi chuyển trạng thái. Trạng thái dùng chung ở MySQL; triển khai hiện tại vẫn cần định tuyến đúng HttpSession trên Tomcat.

**Giao diện.** Trang làm bài phân biệt ngoại tuyến, đang chờ, vừa nhận xác nhận, hết phiên và bị từ chối. Request heartbeat timeout sau 8 giây; lỗi liên tiếp được thử lại với khoảng chờ tăng dần, tối đa năm lần trước khi hiện nút thử lại. Queue sự kiện 7B vẫn ở RAM, tối đa 20 mục và có thể mất khi reload. Autosave, phiên bản đáp án, đồng hồ và nộp bài sử dụng luồng cũ. Trang teacher/proctoring/events lọc theo lượt, sinh viên, mã, khoảng UTC và nguồn. ADMIN vẫn dùng phạm vi chủ đề được phép.

**Tự nghiệm thu với hai trình duyệt trên dữ liệu thử**

1. Dùng tài khoản STUDENT mở một lượt còn hạn. Trong Network quan sát heartbeat trả 204 và dòng xác nhận trên trang.
2. Mở cùng lượt ở tab thứ hai trong cùng profile. Sau đó đăng nhập lại bằng profile riêng hoặc trình duyệt khác, mở đúng lượt. Giáo viên lọc theo lượt và nguồn SERVER; hai phiên đăng nhập tạo dấu hiệu chồng lấn, hai tab chung phiên không tạo thêm danh tính.
3. Chuyển profile thứ hai sang Offline trên DevTools trong hơn 90 giây và chờ một chu kỳ quét. Giáo viên lọc DERIVED. Khi chuyển Online, chờ phản hồi heartbeat và kiểm tra CONNECTION_RESTORED nguồn SERVER. Phân biệt với tín hiệu BROWSER và kiểm tra lại các đáp án đã lưu.
4. Nộp bài trong một profile rồi quay lại profile kia. Heartbeat kế tiếp dừng; kiểm tra lịch sử và điểm của cùng một lượt.

**File 7C.** Backend thêm AttemptHeartbeatServlet, AttemptContactService, AttemptSessionDao; cập nhật AuthenticationFilter, AuthenticationService, AttemptExpiry, AttemptService, ProctoringService, ProctoringEventDao và ProctoringEventServlet. Web thêm assets/js/attempt-contact.js, cập nhật assets/js/browser-proctoring.js, attempt/start.jsp, attempt/take.jsp, attempt/confirm.jsp và proctoring/events.jsp. Kiểm thử nằm trong scripts/VerifyAttempts.java, scripts/verify-attempt-browser.mjs.

#### Nghiệm thu 7C

| Nhóm | Kết quả | Phạm vi kiểm chứng |
|---|---|---|
| Build | PASS | Maven Wrapper clean package, Java release 21, target/online-exam.war. VerifyAuth và VerifyJdbcTransaction chạy độc lập. |
| Heartbeat | PASS | Tomcat và MySQL scratch xác nhận đúng lượt, CSRF, chủ lượt, login idle, deadline, retry, hết giờ và lượt đã nộp. |
| Kết nối | PASS | DevTools mô phỏng offline/online và HTTP 503. Edge lưu được đáp án và bấm nộp bài trong kịch bản trì hoãn heartbeat. Bộ kiểm thử đặt mốc last_seen_at của fixture lùi lại để tái hiện timeout ở backend. |
| Đồng thời và rollback | PASS | Hai request cùng phiên, hai login cùng lượt, thu hồi phiên khi request đang đợi và cạnh tranh với submit. Lỗi INSERT sự kiện do trigger trên MySQL thử trả 503; mốc liên lạc không được commit một phần. |
| 7A và 7B | PASS | Năm mã tín hiệu, giới hạn 30 sự kiện, quyền sở hữu, lọc lịch sử và CSRF. Edge dùng hai profile riêng và hai tab chung cookie. |
| Hồi quy lượt thi | PASS | Hai sinh viên, FIXED và RANDOM_PER_ATTEMPT 40/50, resume, autosave, reload, nộp bài, hết giờ, lịch sử và chấm điểm. |
| Responsive | PASS | Edge headless 390/1280 px trên các trang bắt đầu, làm bài, xác nhận, lịch sử và sự kiện. |
| Thiết bị và hạ tầng | NOT RUN | Hai thiết bị vật lý, ngắt Wi-Fi thật, nhiều Tomcat node, benchmark tải và sự cố tắt toàn bộ MySQL. |

Trong lần chạy đầu của ca nộp từ Edge, MySQL vẫn báo IN_PROGRESS sau khi trình duyệt rời trang xác nhận. Form POST kế thừa query action=confirm từ URL và xung đột với action=submit. Các form trong start.jsp, take.jsp và confirm.jsp nay gửi trực tiếp về attempts. Test nộp cuối yêu cầu Edge tải đúng tiêu đề lịch sử, sau đó đọc trạng thái SUBMITTED và điểm từ MySQL.

**7C COMPLETED · 22/11/2026.** Sau khi sửa đích POST, bộ nghiệm thu chạy hết với exit code 0 trên MySQL 9.6 cô lập (13367), Tomcat 10.1 (18085) và Edge headless. MySQL xác nhận SUBMITTED và điểm 1/40 cho fixture đã chọn đúng một câu. Hồi quy thu hồi quyền, nộp bài đồng thời và cả 10 phép đo chiều rộng đều đạt.

### 7E.1 · Proctoring Policy & Signal Evaluation (module 7 Giám sát và review)

**Phạm vi.** Giảng viên chọn mẫu của mình trên đề nháp tại `/teacher/exams`. ExamService kiểm tra quyền sở hữu đề thi, quyền sở hữu mẫu, trạng thái nháp và phiên bản, rồi ghi audit trong transaction thay đổi đề. Khi công bố, ExamDao sao chép mẫu từ `proctoring_policies` vào `exams.policy_snapshot_json`. Mỗi lượt tham chiếu đề qua `exam_attempts.exam_id`. V5 không có bản sao policy độc lập cho lượt. Tính ổn định dựa trên quy tắc bất biến của đề đã publish qua ứng dụng. Chỉnh trực tiếp JSON trong DB sẽ phá vỡ bảo đảm này.

**Đánh giá tại thời điểm tra cứu.** Trang `/teacher/proctoring/events` (ADMIN vẫn theo chủ sở hữu đề) kiểm tra session và role. ProctoringEventDao đọc snapshot và nhóm các event đã lưu theo attempt, mã, nguồn, chỉ cho các lượt xuất hiện trên trang hiện tại. Cùng một transaction REPEATABLE READ cho danh sách và tổng số. Bộ lọc ngày và phân trang giới hạn các dòng hiển thị; tổng số quan sát là của toàn lượt. Mỗi dòng hiển thị ID nguồn, tên mẫu, số bản ghi, đánh giá và tình trạng review riêng. Dữ liệu gốc, severity, điểm và trạng thái lượt không bị cập nhật.

| Tín hiệu | Nguồn và cách đánh giá |
|---|---|
| TAB_HIDDEN | BROWSER; khi bật warn_on_focus_loss, so số lần báo ẩn trang với max_tab_switches trong snapshot. Chỉ đánh dấu cần xem xét khi vượt giá trị tối đa đã cấu hình. Số lần ẩn trang không chứng minh ý định hay số lần mở tab khác. |
| WINDOW_BLUR | BROWSER; cùng cờ theo dõi nhưng không cộng vào bộ đếm ẩn trang. |
| FULLSCREEN_EXIT | BROWSER; require_fullscreen và max_fullscreen_exits, cùng quy tắc vượt giới hạn. |
| COPY_ATTEMPT / PASTE_ATTEMPT | BROWSER; paste dùng detect_paste. Copy không có cờ riêng. Không tính điểm hoặc ngưỡng. |
| CONNECTION_LOST / RESTORED | Khai báo BROWSER; riêng RESTORED cũng có nguồn SERVER khi nhận lại liên lạc. Không cộng các mã thành số lần mất mạng. |
| HEARTBEAT_TIMEOUT | DERIVED từ việc chưa nhận heartbeat; không xác minh nguyên nhân. |
| CONCURRENT_SESSION_DETECTED | SERVER quan sát hai phiên; chuyển thông tin cho giảng viên xem xét. Không suy ra số phiên từ số event. |
| SESSION_REVOKED / EXPIRED / ACCESS_CHANGED | Dữ kiện phiên từ SERVER. Không có mã SESSION_ANOMALY tổng quát trong contract hiện tại. |

Snapshot thiếu cờ hoặc thiếu giới hạn không kích hoạt một ngưỡng mặc định. Việc tính lại là phép đọc từ các hàng nguồn; unique (attempt_id, client_event_id) xử lý retry client. Hai GET đồng thời không tạo kết quả ghi trùng. Không tự ghép các mã gần nhau theo timestamp. Hàm đánh giá chỉ chạy khi tra cứu, độc lập với heartbeat, autosave và submit.

**Giới hạn schema và quyết định tiếp theo.** V6 dành violation_reviews cho quyết định có reviewer_id; severity thuộc bản ghi gốc. Chưa có nơi lưu kết quả đánh giá tổng hợp có phiên bản, quan hệ nhiều sự kiện nguồn và khóa chống phát lại cảnh báo. Giai đoạn này không cần migration để hiển thị đánh giá. V9 đã dành cho phân công thi. Nếu cần lưu đánh giá lịch sử trước 7E.2, đề xuất V10 (chưa tạo): bảng kết quả khóa duy nhất theo lượt, quy tắc/phiên bản và event vượt ngưỡng; bảng liên kết có khóa ghép kết quả/event cùng lượt. Nếu muốn thay đổi chính sách giữa các lượt cùng đề, cần phê duyệt thêm snapshot bất biến khi cấp lượt và cách xử lý lượt cũ. Cần duyệt quy tắc tương quan, ngưỡng đồng thời, đối tượng nhận và tần suất nhắc trước 7E.2, quyền reviewer và quy trình ra quyết định trước 7E.3.
**Cấu hình thực tế.** Tại chi tiết đề nháp, lưu một mẫu thuộc giảng viên trước, rồi mở “Tùy chỉnh chính sách giám sát”. Giảng viên có thể lưu một mẫu mới với tên, cờ focus/fullscreen/paste và hai giá trị tối đa không âm. Các trường camera và số phiên tối đa kế thừa từ mẫu nền. Nếu chưa có mẫu nền, hệ thống chỉ cho chọn các mẫu sẵn có; việc tự cấp giá trị bắt buộc cho max_parallel_sessions chưa thuộc chính sách đã duyệt. Giao dịch khóa đề, kiểm tra stamp/owner, sao chép mẫu thuộc giảng viên, gắn mẫu mới vào đề và ghi EXAM_POLICY_CREATE. Các đề khác vẫn tham chiếu mẫu cũ.

**Các file của 7E.1**

- DAO: ExamDao.java, ProctoringEventDao.java. Service: ExamService.java, ProctoringService.java.
- Servlet: ExamServlet.java (POST cấu hình đề), ProctoringEventServlet.java (xử lý lỗi đọc đánh giá).
- JSP: exam/detail.jsp, proctoring/events.jsp.
- Test: scripts/VerifyPolicyEvaluation.java, VerifyAttempts.java, VerifyExams.java, VerifyRoles.java và smoke-test.ps1. Smoke runner nạp Connector/J khi khởi động Tomcat cô lập; fixture layout ánh xạ đường dẫn assets của WAR khi mở trang đã lưu trong Edge.
**7E.1 COMPLETED · 22/11/2026 · đánh giá chỉ đọc theo snapshot đề.**

| Nghiệm thu | Kết quả thực tế |
|---|---|
| Maven và evaluator | PASS clean package (release 21); VerifyPolicyEvaluation kiểm tra cờ tắt, snapshot cũ, nguồn sai, nhiều blur, ngưỡng bằng giới hạn và vượt giới hạn, các tín hiệu kết nối/phiên. |
| Chính sách trên MySQL 9.6 cô lập và Tomcat 10.1 | PASS mẫu ngoài phạm vi bị từ chối; giới hạn âm, CSRF, role STUDENT bị từ chối; copy mẫu trên đề nháp thành công; lỗi audit rollback mẫu mới; sửa đề đã publish sau cấp lượt bị chặn; thay đổi mẫu nền không làm đổi ngưỡng dùng trong lịch sử HTTP. |
| Đánh giá và quyền đọc | PASS retry cùng key, hai POST đồng thời, hai GET đồng thời, đếm toàn lượt sau khi lọc, RBAC, phạm vi chủ sở hữu, từ chối severity từ client, lỗi ghi và rollback. |
| Hồi quy thi | PASS FIXED và RANDOM 40/50 với hai sinh viên, start/resume, autosave, submit, auto-submit, rollback cấp lượt/chấm điểm, chính sách kết quả, timeout heartbeat, khôi phục, hai profile và năm detector. |
| Hồi quy form confirm 7C | PASS Edge lưu đáp án, mở xác nhận, bấm nộp trong khi heartbeat bị giữ chậm. Ngay sau thao tác trình duyệt MySQL xác nhận SUBMITTED, total_score=1 và max_score=40. |
| Bố cục | PASS 10/10 phép đo ở 390 và 1280 px trên Edge headless, gồm trang lịch sử sự kiện. |
| Ngoài phạm vi | NOT RUN benchmark tải production, lưu cảnh báo bền vững, thông báo tự động và review/xử phạt. |

Runner sử dụng instance MySQL riêng trên 127.0.0.1:13367, kiểm tra datadir trước khi tạo schema thử rỗng, Tomcat cổng 18085. Bộ thử tạo fixture trong schema thử và chạy V9 phân công đã có để tương thích các truy vấn lịch thi. Không có migration mới cho 7E.1. Hai lần kiểm tra ban đầu gặp lỗi nạp JDBC trong Tomcat thử và ánh xạ CSS khi đo HTML offline; lần nghiệm thu cuối chạy hết với exit code 0.
### 7E.2 — Cảnh báo sinh viên theo chính sách giám sát (PARTIAL, chờ phê duyệt)

7E.1 đánh giá tín hiệu ở server. Ngưỡng trong snapshot là số lần tối đa cho phép. Đề xuất cảnh báo lần đầu khi số lần hợp lệ **lớn hơn** giới hạn. Ví dụ giới hạn 2 thì cảnh báo ở lần 3. Chỉ áp dụng cho TAB_HIDDEN và FULLSCREEN_EXIT có theo dõi và có giới hạn rõ ràng. WINDOW_BLUR không cộng thêm vào TAB_HIDDEN. Cờ theo dõi dán thiếu ngưỡng, heartbeat và mất kết nối chưa có chính sách phát cảnh báo. Đề xuất áp dụng cho lượt mới sau khi kích hoạt để sinh viên đang thi không bất ngờ nhận cảnh báo từ sự kiện cũ.

**Khoảng trống lưu trữ.** V6 chống trùng sự kiện gửi lại theo lượt và client_event_id. violation_reviews lưu quyết định của người đánh giá. V7 notifications lưu người nhận, nội dung, thời điểm tạo và đọc. Hiện thiếu liên kết có ràng buộc tới lượt, quy tắc, sự kiện gây vượt ngưỡng, giá trị ngưỡng và trạng thái cấp quyền hiển thị. V9 đã dành cho phân công thi.

**Đề xuất V10, chờ duyệt.** Thêm một bảng proctoring_warnings, với khóa duy nhất (attempt_id, rule_code), FK tới lượt và sự kiện kích hoạt, số lần ghi nhận, giới hạn đã áp dụng, notification_id duy nhất tham chiếu notifications và thời điểm cấp quyền hiển thị. Dùng người nhận và thời điểm tạo ở notifications. Kiểm tra sự kiện thuộc đúng lượt. Bảng bắt đầu trống, không cần backfill hoặc thay đổi bản ghi hiện tại.

**Luồng đề xuất.** Server tuần tự hóa xử lý theo lượt, ghi nhận sự kiện hợp lệ, dùng snapshot để đếm và lưu cảnh báo cùng notification trong một transaction. Retry phải kiểm tra khóa nghiệp vụ. Lỗi giữa hai lần ghi phải rollback cả hai. Việc này độc lập với autosave, submit và chấm điểm. Sinh viên có thể nhận cảnh báo qua POST /student/proctoring/warnings/claim với CSRF và kiểm tra sở hữu lượt đang làm. Cập nhật có điều kiện để chỉ một tab nhận quyền hiển thị. Nếu tab đóng sau khi server cấp quyền nhưng trước khi render, banner có thể bị bỏ lỡ; lịch sử vẫn cho đọc lại. Thời điểm cấp quyền không chứng minh sinh viên đã thấy. Banner dự kiến nhắc hành vi cụ thể và cho tiếp tục làm bài. Giảng viên xem lịch sử qua GET /teacher/proctoring/warnings, chỉ trong đề phụ trách, truy vấn chỉ đọc. Hai URL này là đề xuất.

**Điều kiện nghiệm thu.** Chờ duyệt chính sách, V10 và cách xử lý banner bị bỏ lỡ. Chưa chạy kiểm thử tạo/hiển thị cảnh báo, retry hai tab, rollback ghi notification, hoặc phân quyền hai URL mới. Trước 7E.3 cần ổn định định danh cảnh báo và đường dẫn về sự kiện nguồn để người đánh giá đối chiếu.

**Hồi quy thực chạy ngày 22/11/2026 — PASS.** Maven Wrapper clean package tạo WAR. VerifyPolicyEvaluation kiểm tra cờ, giới hạn, snapshot cũ và nguồn tín hiệu. Bộ .local/verify7c-run.ps1 dùng MySQL 9.6 cô lập, Tomcat 10.1 và Edge. Đã qua tiếp nhận sự kiện, lịch sử có kiểm tra quyền, retry đồng thời, rollback, heartbeat hai tab, mất kết nối, autosave, reload, submit, deadline và chấm điểm FIXED/RANDOM_PER_ATTEMPT. Các trang start, confirm, take, history và events qua kiểm tra bố cục ở 390 và 1280 px. Kết quả này thuộc luồng hiện có; toàn bộ luồng cảnh báo 7E.2 vẫn NOT RUN.

### 7E.2 — Triển khai sau phê duyệt ngày 22/11/2026

Quyết định đã duyệt thay thế đề xuất ở mục trước. V10 thêm proctoring_warnings; không backfill. Khi triển khai, sau khi database đích đã được duyệt và có V10, đặt biến môi trường tiến trình Tomcat `ONLINE_EXAM_WARNINGS_FROM_UTC` bằng thời điểm kích hoạt UTC theo ISO-8601 (kết thúc bằng Z). Giữ nguyên mốc này qua các lần restart và giữa các instance. Bỏ trống biến để tắt phát cảnh báo mới. Mốc chỉ được đặt trong tiến trình test cho lần nghiệm thu này.

Khi nhận sự kiện BROWSER mới, Service kiểm tra snapshot và thời điểm bắt đầu lượt trong cùng transaction đang giữ khóa lượt. Chỉ TAB_HIDDEN và FULLSCREEN_EXIT có giới hạn hợp lệ mới được đếm riêng. Khi vượt giới hạn, ghi notification và warning tham chiếu sự kiện; khóa UNIQUE (attempt_id, rule_code) bảo vệ tính duy nhất. Retry sự kiện đã ghi trả về trước bước phát cảnh báo.

Sinh viên nhận banner nhắc số lần và giới hạn trên trang làm bài. POST /student/proctoring/warnings/claim cấp lease 30 giây; POST /student/proctoring/warnings/ack chỉ xác nhận lease hiện hành sau khi banner được đưa lên giao diện. Claim không cập nhật notifications.read_at. Nếu mất liên lạc trước ack, server có thể giao lại sau khi lease hết hạn. Trong trường hợp trình duyệt đã hiện banner nhưng ack bị mất, lần giao lại có thể nhắc lại; bảo đảm đúng một bản ghi, chỉ một lease hiệu lực tại một thời điểm. GET /student/proctoring/warnings hiển thị lịch sử cá nhân. GET /teacher/proctoring/warnings giới hạn theo exams.created_by. Mỗi trang lịch sử tối đa 20 cảnh báo.

Các thành phần tạo/sửa cho 7E.2 gồm V10, ProctoringEventDao, ProctoringWarningDao, ProctoringService, AuthenticationFilter, ProctoringEventServlet, ProctoringWarningServlet, proctoring/warnings.jsp, proctoring/events.jsp, attempt/history.jsp, attempt/take.jsp, attempt-warnings.js, VerifyAttempts.java và verify-attempt-browser.mjs. Runner test cục bộ .local/verify7c-run.ps1 sắp migration theo số để V10 chạy sau V9.

**Trạng thái cuối 7E.2 — COMPLETED trên môi trường test cô lập.** Maven Wrapper clean package PASS (WAR). VerifyAttempts chạy qua HTTP trên Tomcat 10.1, MySQL 9.6 riêng tại cổng 13367 và Edge headless. PASS cho giới hạn 2 ở lần 3, lần 4/5, hai quy tắc độc lập, blur, quy tắc tắt, cutoff, snapshot công bố, sự kiện retry, tạo đồng thời, rollback khi mỗi bảng lỗi, CSRF, claim đồng thời, lease hết hạn, ack, quyền sở hữu, giáo viên ngoài phạm vi và lịch sử sau đăng nhập lại. Phép thử phục hồi chủ động làm lease hết hạn trong fixture. PASS banner hai tab ở 390/1280 px, heartbeat hai profile, năm detector, autosave/offline/retry, form xác nhận nộp, deadline và chấm điểm FIXED/RANDOM 40/50. Một lần chạy trung gian bị HTTP 429 do fixture đăng nhập thừa; tái sử dụng lần đăng nhập hồi quy sẵn có, toàn bộ suite cuối exit 0. NOT RUN trên online_exam_dev; chưa benchmark độ trễ dưới tải. Đầu vào sẵn có cho 7E.3 là ID warning, sự kiện nguồn, snapshot và số lần khi vượt ngưỡng.

### 7E.3 — Nghiệm thu review sự kiện giám sát, 23/11/2026

Tiếp quản sáu file dở dang gồm ViolationReviewServlet, ReviewService, ViolationReviewDao, proctoring/events.jsp, reviews.jsp và review-detail.jsp. Dòng trắng có sẵn trong migration V9 nằm ngoài thay đổi của giai đoạn. Dùng violation_reviews và audit_logs hiện có.

Giảng viên vào Lịch sử giám sát → Xem xét lượt thi để lọc danh sách, đọc tín hiệu, cảnh báo, snapshot và các quyết định của đề mình phụ trách. GET /teacher/proctoring/reviews và /detail?attempt=… chỉ đọc. POST /teacher/proctoring/reviews/submit nhận attempt, event, decision, reason và CSRF. Service kiểm tra lại phiên, vai trò, chủ đề thi và quan hệ sự kiện–lượt trước khi ghi. Một quyết định cho mỗi sự kiện qua luồng này; khóa hàng trong transaction và rollback cả quyết định nếu audit lỗi. ADMIN có trang đọc giới hạn theo chủ đề thi; phân công reviewer độc lập và chính sách hủy kết quả còn mở theo roadmap. Ba quyết định được ghi là VALID_EVENT, FALSE_POSITIVE và WARNING. WARNING ở đây là nhận định của reviewer, khác banner tự động 7E.2. Chưa cho phép gửi INVALIDATE_ATTEMPT vì tác động lên lượt thi và kết quả được chọn chưa được duyệt.

Đã sửa lỗi JSP gọi phương thức đánh giá không truy cập được, đường dẫn quay lại danh sách, trang chi tiết bỏ sót cảnh báo do lọc sau phân trang toàn bộ đề của giảng viên, và giới hạn cứng 200 sự kiện. Đánh giá được tính ở Service, sự kiện phân trang 50 dòng, cảnh báo đọc theo lượt. Nội dung lý do được giữ nguyên và escape khi hiển thị.

Maven Wrapper clean package PASS. Mở hai trang JSP và POST bằng HTTP trên Tomcat 10.1 với MySQL 9.6 cô lập, cổng 13367. VerifyAttempts bổ sung các ca quyền giảng viên/sinh viên, CSRF sai, từ chối quyết định hủy lượt, sai chủ đề thi, hai POST nhận 302/409, đúng một quyết định kèm audit và rollback khi trigger test từ chối audit. Hồi quy cảnh báo 7E.2 PASS (ngưỡng, tranh chấp, lease, ack, hai tab, lịch sử). Edge PASS cho heartbeat, autosave, submit, FIXED/RANDOM 40/50 và bộ layout hiện có ở 390/1280 px. Layout hai trang review mới chưa được kiểm tra trực quan riêng; JSP đã kiểm tra bằng HTTP. Không có ca kiểm thử trên online_exam_dev.
Kết luận: PASS phạm vi review sự kiện của 7E.3. Lượt chạy cuối exit 0, bao gồm ADMIN chỉ thấy danh sách thuộc phạm vi, nhận 404 khi đọc lượt ngoài quyền và 403 khi gửi quyết định qua route giảng viên.

### 7E.4A · Thiết kế kết thúc lượt thi theo chính sách — hoàn tất thiết kế, chờ duyệt

[Thiết kế và SQL dự thảo V11](proctoring-auto-enforcement-design.md) đối chiếu V1–V10, nguồn tín hiệu, khóa sự kiện, snapshot đề, phân loại trạng thái đã chấm và transaction dùng chung. Ngưỡng riêng dùng số lần > giới hạn; ngưỡng tổng dùng tổng cảnh báo >= ngưỡng, kể cả cảnh báo vừa ghi. Điểm cuối bằng max(0, điểm gốc − điểm trừ). Hồ sơ gồm thiết kế chuyển đổi V10, giới hạn tín hiệu browser, quy trình review và kịch bản nghiệm thu 4B. HEAD đối chiếu 5d7894d. Kiểm tra tĩnh đã thực hiện; build, MySQL/Tomcat/Edge và kiểm thử hành vi mới NOT RUN trong 4A. 7E.4B chưa triển khai. Chờ duyệt V11, tương thích đề cũ và chính sách sự kiện đến muộn trước khi viết migration hoặc code.

### 7E.4B — Buộc kết thúc lượt theo ngưỡng cảnh báo

**Phạm vi.** Nhánh feature/exam-proctoring, HEAD khi tiếp quản 5d7894d. V11 dành cho schema đã có V1–V10, yêu cầu mọi writer dừng trong lúc nâng cấp. Bản WAR này cần schema V11 để chấm bài. Database development chưa nâng cấp. Thay đổi V9 có sẵn chỉ là khoảng trắng dòng 42.

**Chính sách.** ExamService chỉ nhận cấu hình từ giáo viên phụ trách đề DRAFT với CSRF và stamp hiện hành. Kiểm tra ngưỡng nguyên dương, điểm trừ không âm/tối đa hai số lẻ, thang điểm thực nhận và chính sách có ít nhất một detector thích hợp. Kiểm tra lại cấu thành đề khi publish. ExamDao đóng băng đối tượng enforcement phiên bản 1 vào policy_snapshot_json lúc công bố; đề công bố cũ thiếu version 1 dùng quy tắc V10 và mốc kích hoạt V10. Trên đề mới, ngưỡng riêng dùng count > limit. Chỉ TAB_HIDDEN và FULLSCREEN_EXIT có nguồn BROWSER và được bật mới tính. Mỗi event đủ điều kiện tạo một warning/notification. Khi tắt xử lý, cảnh báo vẫn lặp. Quyết định cuối của 4B sử dụng thời gian nhận hợp lệ của server trước deadline. Một event trong hàng đợi browser vẫn có thể được nhận khi còn hạn. Không sử dụng timestamp client để cấp thêm thời gian hoặc xác định gian lận.

**V11 và điểm.** V11 thay khóa duy nhất theo cặp lượt/quy tắc bằng khóa duy nhất source_event_id, bổ sung FK ghép kiểm tra cùng attempt cho event và warning kích hoạt. Giữ ID, liên kết notification, lease và ACK hiện có. V5 status dạng VARCHAR có CHECK được mở rộng. Khi force, submit_reason là PROCTORING_THRESHOLD; trigger_warning_id dẫn tới rule, ngưỡng và event. Điểm từng câu vẫn là ALL_OR_NOTHING trên tập câu thực cấp. raw_score lưu tổng gốc, penalty_score lưu số điểm trừ cấu hình, total_score = max(0,raw_score − penalty_score). Phần trăm và đạt/rớt dùng điểm cuối. Lượt mới nộp thường/hết giờ có penalty bằng 0; cột mới ở dữ liệu cũ để NULL. FIRST và LATEST xét thứ tự lượt, HIGHEST xét total_score; cả ba cho phép FORCED_SUBMITTED đã chấm. Giữ nguyên quyền công bố kết quả.

**Transaction.** ProctoringService kiểm phiên/role và khóa lượt, kiểm UUID retry trước trạng thái terminal, đối chiếu deadline bằng UTC phía DB và quyền dự thi. Cùng connection ghi event, notification, warning rồi đếm các warning của lượt. Khi đạt N, tái dùng AttemptDao.grade, cập nhật đúng một hàng IN_PROGRESS, giờ kết thúc/chấm và audit ATTEMPT_FORCED_SUBMIT trước commit. Grade, warning hay audit lỗi đều rollback. Autosave commit trước được chấm; save đến sau nhận 409 cùng trạng thái terminal. Submit lặp an toàn, worker hết giờ không chấm lại lượt terminal. Claim/ACK 30 giây kiểm soát banner, không tham gia quyết định chấm. Reload đọc trạng thái MySQL. Học viên không nhận đáp án đúng hoặc điểm chưa công bố từ response giám sát. Review FALSE_POSITIVE không tự sửa điểm.

**File của 4B**
- Schema và Bean: database/migrations/V11__add_attempt_enforcement.sql, ExamAttempt.java.
- DAO: ExamDao, AttemptDao, ProctoringEventDao, ProctoringWarningDao, ViolationReviewDao.
- Service và Servlet: ExamService, AttemptService, ProctoringService, ExamServlet, AttemptServlet, ProctoringEventServlet, ProctoringWarningServlet.
- Giao diện: exam/detail.jsp, attempt/start.jsp, attempt/take.jsp, proctoring/events.jsp, proctoring/review-detail.jsp, layout/app-shell-start.jspf, attempt.js, attempt-warnings.js, browser-proctoring.js.
- Nghiệm thu: scripts/VerifyAttempts.java, VerifyRoles.java, verify-attempt-browser.mjs, smoke-test.ps1, verify-enforcement.ps1, verify-v11-upgrade.ps1 và biên bản này.

**Tái lập trên Windows.** Tại thư mục gốc chạy `.\mvnw.cmd clean package`, rồi `powershell -NoProfile -File .\scripts\verify-enforcement.ps1` với JAVA_HOME trỏ đến JDK 21+. Có thể truyền -MysqlBin và -TomcatHome. Runner cần Edge và Node, dùng MySQL 9.6 riêng tại 127.0.0.1:13367 và Tomcat 10.1 tại 18085, xác minh datadir dưới target/scratch-…, tạo schema mới và fixture tạm. Chạy script trong tiến trình riêng để cấu hình test chỉ sống trong tiến trình đó.

**Tự thử giao diện trên môi trường test có V11.** TEACHER mở /teacher/exams, thêm câu vào đề DRAFT, chọn mẫu bật ẩn trang và thoát toàn màn hình, đặt giới hạn ẩn trang 2 và fullscreen 1. Lưu quy định buộc kết thúc ở 3 cảnh báo, trừ 5 điểm trên đề có ít nhất 5 điểm. Công bố và phân công. STUDENT xem quy định trước khi bắt đầu qua /student/schedule, lưu một số đáp án, ẩn trang 3 lần, thoát fullscreen 2 lần rồi ẩn trang lần 4. Chờ server xác nhận từng hành vi; thao tác liên tiếp quá nhanh có thể được detector gộp. Ở lần cuối trang báo kết thúc; tải lại không hiện form đáp án. TEACHER xem /teacher/proctoring/events và /teacher/proctoring/reviews/detail?attempt=… để đối chiếu warning, event và điểm. Các URL tính từ context /online-exam.

**Nghiệm thu 23/11/2026 — COMPLETED trên test cô lập.** Maven clean package PASS. Runner verify-enforcement.ps1 kết thúc exit 0. PASS nâng cấp V10 có fixture warning/notification đã xem và lượt đã chấm; HTTP/MySQL kiểm cảnh báo lặp, tắt xử lý, ngưỡng N, rollback khi ghi warning/notification/điểm/audit, dedup và hai request khác event cùng ngưỡng. PASS tranh chấp autosave/submit/hết giờ, phiên bị thu hồi khi request đang chờ, mất phản hồi HTTP và replay, quyền và CSRF. FIXED và RANDOM 40/50 đều kiểm riêng raw=25, penalty=5, final=20 và raw=3, penalty=5, final=0, max=40. PASS FIRST/LATEST/HIGHEST, hết lượt, review FALSE_POSITIVE giữ nguyên điểm; Tomcat khởi động lại trên cùng DB, sinh viên đăng nhập lại, nộp lặp vẫn giữ điểm. Edge thật PASS banner lần 3 và 4, lưu bài, thoát fullscreen đạt tổng 3, điều hướng terminal, reload, teacher xem lý do/điểm ở 390/1280 px. Suite giai đoạn 5 và 7E.2/7E.3 PASS cùng hồi quy form xác nhận nộp, autosave offline và heartbeat. Một lần chạy trung gian FAIL do runner PowerShell mất UTF-8 BOM, đã phục hồi encoding và chạy lại thành công. NOT RUN trên online_exam_dev và chưa benchmark tải lớn. Giới hạn còn lại: tín hiệu BROWSER do client báo, việc chỉnh điểm sau review cần quyết định riêng.
## 7F.1 — API giám sát của giảng viên (28/11/2026)

HEAD đầu kỳ `5dccd4c`, nhánh `feature/exam-proctoring`. Roadmap nêu GradingService dự kiến. Code hiện hành chấm trong AttemptDao qua transaction của AttemptService/ProctoringService. Dashboard đọc dữ liệu đã commit. Quy tắc cấp lượt khi phân công chồng nhau và quyết định còn mở về CANCELLED/INVALIDATED được giữ nguyên.

### Hợp đồng cho 7F.2

Ba GET dưới `/teacher/proctoring/dashboard/` yêu cầu session TEACHER và `examId` thuộc người tạo đề. Thiếu phiên chuyển tới login theo AuthenticationFilter, sai vai trò 403, đề ngoài quyền hoặc không tồn tại 404. Dữ liệu UTF-8, no-store. API không có route ADMIN. Tài khoản nhiều vai trò vẫn phải là giảng viên sở hữu đề.

- `summary?examId=5` trả một object. Ví dụ đề trống: `{"examId":5,"examTitle":"Web","examStatus":"DRAFT","assignedStudentCount":0,"notStartedStudentCount":0,"inProgressStudentCount":0,"submittedStudentCount":0,"forcedSubmittedStudentCount":0,"warnedStudentCount":0,"disconnectedStudentCount":0,"concurrentSessionStudentCount":0,"totalAttemptCount":0,"totalWarningCount":0,"generatedAtUtc":"2026-11-28T01:00:00.000Z"}`.
- `participants?examId=5&status=IN_PROGRESS&sort=warnings` trả mỗi lượt một hàng. Sinh viên được phân công và chưa thi có một hàng NOT_STARTED, attemptId null. Điểm chỉ hiện cho đề giảng viên sở hữu khi lượt hoàn tất và đã chấm, như lịch sử giảng viên. Dữ liệu điểm gốc trước V11 có thể null.
- `events?examId=5&pageSize=20&sort=newest` chỉ trả sự kiện đã lưu. Có nguồn BROWSER/SERVER/DERIVED, thời điểm tiếp nhận, quyết định review liên quan gần nhất, ID cảnh báo và cờ cảnh báo kích hoạt forced submit. Giá trị chưa có là null.
- Hai danh sách dùng envelope, ví dụ `{"page":1,"pageSize":20,"hasMore":false,"items":[]}`. page >= 1, pageSize 1–100, mặc định 20. q là chuỗi con tên hoặc mã (tối đa 150 ký tự), status là trạng thái lượt hoặc NOT_STARTED, connection là trạng thái kết nối, warned=true/false xét số warning của lượt. Sort newest/oldest theo thời gian bắt đầu hoặc thời gian nhận event, warnings theo số warning giảm rồi thời gian mới nhất. ID phân xử khi trùng thời gian. Dữ liệu đang thay đổi có thể dịch trang giữa hai lần gọi. Lọc riêng lượt buộc nộp bằng status=FORCED_SUBMITTED.

### Cách đọc các chỉ số

- Assigned là hợp sinh viên của mọi lịch hiện còn bản ghi (kể cả lịch tương lai/đã đóng), lấy thành viên lớp ACTIVE, ghi danh ENROLLED của học phần ACTIVE đúng môn, cộng phân công cá nhân. Public lấy danh sách động toàn bộ tài khoản ACTIVE có vai trò STUDENT. UNION loại trùng. Những người có lịch sử thi nhưng hiện ra khỏi danh sách vẫn có mặt trong thống kê lượt và trạng thái. Assigned không phải mẫu số cố định cho đề public.
- Tổng quan ưu tiên lượt IN_PROGRESS, sau đó lượt có attempt_no lớn nhất, ID làm khóa phụ. SUBMITTED và AUTO_SUBMITTED cùng nhóm đã nộp, FORCED_SUBMITTED riêng. Nếu lượt đại diện bị CANCELLED/INVALIDATED thì vẫn có trong tổng lượt và danh sách chi tiết, ngoài các nhóm trạng thái chính. Quy tắc này phục vụ hiển thị; hệ thống không suy ra quyền thi tiếp. Warning đang có là cảnh báo trên lượt đại diện đang làm bài. Tổng warning đếm từng bản ghi thực lưu của mọi lượt, kể cả warning lặp V11. Các chỉ số giám sát có thể chồng nhau.
- Tiến độ dùng attempt_questions và số câu có ít nhất một lựa chọn đã lưu thuộc snapshot của câu. Hàng answer rỗng do chấm bài hoặc đã bỏ chọn tính 0. Câu nhiều lựa chọn đã có một lựa chọn hợp lệ được xem là đã trả lời, độc lập việc chọn đúng/đủ để được điểm.
- UTC, heartbeat chu kỳ 30 s, mốc 90 s như 7C. Session gần đây phải còn mở, login chưa thu hồi/hết hạn/idle. Không có heartbeat là UNKNOWN, có heartbeat nhưng không còn session hợp lệ là DISCONNECTED. Đã kết thúc hoặc qua deadline là NOT_APPLICABLE. Concurrent là có hơn một session hợp lệ của cùng lượt. Đây là chỉ báo kết nối. GET không ghi sự kiện, không touch đồng hồ đăng nhập hoặc chấm bài.
- Đọc ngưỡng tổng từ policy_snapshot_json.enforcement.warning_limit, bật từ enforcement.enabled. Snapshot đời cũ thiếu ngưỡng tổng trả null. Người gọi thấy từng warning đã persist, bao gồm các warning cùng rule có source_event_id khác nhau.
- DashboardServlet nhận/validate request, DashboardQuery là DTO filter, DashboardResponse.Summary/Page là DTO trả về, DashboardService kiểm quyền và mở REPEATABLE READ read-only, DashboardDao thực hiện hai SELECT (kiểm chủ đề và truy vấn projection trong cùng snapshot). Bốn tài nguyên SQL trong src/main/resources/dashboard định nghĩa các trường JSON công khai. MySQL JSON_OBJECT xử lý escape. LIMIT pageSize+1 dùng để xác định hasMore. Không khóa lượt thi; hai HTTP request là hai snapshot độc lập. Hai SELECT là số câu theo code, ngoài bước xác thực và thiết lập connection.

Tái lập trên Windows: đặt JAVA_HOME tới JDK 21+, chạy `.\mvnw.cmd clean package` rồi `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1`. Runner tạo schema riêng và MySQL 13367, Tomcat 18085. Fixture Dashboard ở scripts/VerifyAttempts.java. Không chạy các fixture này trên database development.

**Nghiệm thu 28/11/2026 — COMPLETED.** Maven clean package tạo online-exam.war. Bộ verify-enforcement hoàn tất exit 0 trên MySQL 9.6 cô lập, Tomcat 10.1 thật và Edge, gồm restart. PASS đề trống, chưa thi, đang thi và đã nộp, ưu tiên lượt đang mở, hai sinh viên, ba loại phân công chồng nhau và public. PASS fixture FIXED và RANDOM 40/50, 25/40 = 62,5% và 3/40 = 7,5%, phản hồi sau retry có 3 warning, filter forced và warned, score sau force. PASS V10/V11, hai session, timeout và phục hồi. PASS phân trang, tìm theo mã, tham số sai, chuỗi tìm chứa ký tự SQL, guest redirect, STUDENT 403 và cả ba route 404 sau khi đổi chủ đề. PASS đọc đồng thời với heartbeat/autosave/submit; đối chiếu event, warning và điểm trước/sau ba GET. Hồi quy 7E.4B gồm rollback, forced submit, lưu dữ liệu qua restart và Edge 390/1280 px. 41 request thành công được đo từ HTTP client, 24–63 ms, trung bình 36,6 ms trên fixture. NOT RUN load test và EXPLAIN trên dữ liệu lớn. Chưa đề xuất index. Log local: target/dashboard-acceptance.log.

File mới: controller/DashboardServlet.java, service/DashboardService.java, dao/DashboardDao.java, model/DashboardQuery.java và model/DashboardResponse.java dưới vn.edu.onlineexam; src/main/resources/dashboard/{base,summary,participants,events}.sql. File cập nhật: filter/AuthenticationFilter.java, scripts/VerifyAttempts.java và tài liệu tiến độ này. File V9 đã có thay đổi khoảng trắng từ trước khi bắt đầu.

## 7F.2 — Giao diện giám sát cuộc thi của giảng viên, 28/11/2026

Trang `GET /teacher/proctoring/dashboard` hiển thị trong sidebar giảng viên, trang Lịch sử giám sát và trang chi tiết đề thi. Liên kết từ chi tiết đề truyền examId. Servlet nạp bộ chọn theo exams.created_by, kiểm tra đề được chọn thuộc người đăng nhập. Truy vấn bổ sung kiểm tra phân công public để giải thích mẫu số ngay tại bộ chọn. Ba API của 7F.1 cung cấp dữ liệu hiển thị và giữ hợp đồng cũ.

Giao diện gồm bộ chọn đề, tổng quan mười chỉ số, bảng sinh viên/lượt thi và bảng sự kiện. Hai bảng dùng cùng bộ lọc nhưng phân trang độc lập. Thời gian cập nhật thuộc lần lấy tổng quan thành công. Khi đổi đề, bộ lọc hoặc trang, mỗi khu vực hủy request cũ và kiểm tra request còn hiệu lực trước khi render. Mỗi khu vực có trạng thái tải, rỗng, lỗi và thử lại. Nút Làm mới giữ bộ lọc. Trang cập nhật theo thao tác người dùng. Chi tiết forced hiển thị điểm gốc, trừ, cuối, lý do và thời điểm; liên kết sự kiện mở đúng lượt và sự kiện ở trang review 7E.3. Chỉ số tiến độ, trạng thái và điểm lấy nguyên từ API. Giá trị JSON được đưa vào DOM bằng textContent/append, tiêu đề đề thi được escape tại JSP.

File mới của 7F.2: controller/DashboardPageServlet.java, WEB-INF/views/proctoring/dashboard.jsp, assets/css/proctoring-dashboard.css, assets/js/proctoring-dashboard.js. File bổ sung tích hợp: dao/DashboardDao.java, service/DashboardService.java, filter/AuthenticationFilter.java, controller/ViolationReviewServlet.java, service/ReviewService.java, views/layout/app-shell-start.jspf, views/exam/detail.jsp, views/proctoring/events.jsp và review-detail.jsp. Kiểm thử: scripts/VerifyAttempts.java, scripts/verify-attempt-browser.mjs. Các file 7F.1 có sẵn trong working tree được bảo toàn.

Tái lập: dùng JDK 21+, chạy `.\mvnw.cmd clean package`, sau đó `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1`. Môi trường test dùng MySQL 9.6 cổng 13367 và Tomcat 10.1 cổng 18085. Ảnh chụp do Edge tạo ở target/dashboard-390.png và target/dashboard-1280.png.

**Nghiệm thu — COMPLETED.** Maven clean package PASS. Runner cuối exit 0 trên MySQL 9.6 cô lập, Tomcat 10.1 và Edge thật. PASS Dashboard qua menu, chọn đề, đề trống, public, ký tự HTML trong tên sinh viên hiển thị dạng chữ, V10, tắt enforcement, RANDOM 25/40, nhiều lượt thi, tìm kiếm, lọc, phân trang và sort. Hai session độc lập xác nhận giảng viên làm mới từ chưa bắt đầu qua 3/40 câu đã lưu, 2/3 cảnh báo đến buộc kết thúc với điểm 3, trừ 5, cuối 0 và liên kết review đúng sự kiện. Sinh viên dùng HTTP fixture để bắt đầu/lưu và Edge cho bước forced submit. PASS kiểm tra không tràn ngang ở 390 và 1280 px, session hết hạn, offline/retry, chuyển nhanh giữa đề và lỗi riêng từng khu vực (4xx/5xx/JSON hỏng do test mô phỏng ở lớp fetch). PASS phân quyền trang/API, quyền sở hữu và hồi quy API 7F.1, cảnh báo, review, forced submit, heartbeat, autosave, submit và khởi động lại Tomcat. NOT RUN kiểm thử tải lớn và kiểm thử trên online_exam_dev. Giới hạn: cờ public phản ánh lúc tải trang JSP; tải lại toàn trang sau khi thay đổi phân công public. 7F.3 chưa triển khai.

## 7F.3A — WebSocket Foundation (28/11/2026)

Nhánh feature/exam-proctoring, HEAD đầu kỳ bc7da36. Roadmap chuyển từ polling sang REST + WebSocket. Ba REST API và trang giảng viên 7F.2 tiếp tục phục vụ dữ liệu chính thức. Endpoint mới ở /ws/teacher/proctoring/dashboard. Giao thức, allowlist, các giới hạn và cách chạy test được mô tả trong [hợp đồng WebSocket](dashboard-websocket-contract.md).

Các file production gồm pom.xml, dao/DashboardDao.java (chia sẻ phép kiểm sở hữu với REST), websocket/Command.java, DashboardSocket.java và DashboardSockets.java. Fixture và runner gồm scripts/VerifyDashboardSocket.java, SocketPublisherFixture.java, VerifyAttempts.java, smoke-test.ps1 và verify-enforcement.ps1. Publisher test chạy từ thư mục build, trong bản sao WAR của Tomcat cô lập, không có route HTTP. Tài liệu gồm crud-roadmap.md, dashboard-websocket-contract.md và biên bản này. Không viết migration, sửa database development hoặc gắn hook vào transaction thi.

Reload thực tế của Tomcat bộc lộ lỗi Connector/J: driver của classloader cũ bị container hủy đăng ký và lần login đầu sau reload trả HTTP 503. Listener util/JdbcDeployment.java nạp driver theo classloader mới, dừng cleanup thread và gỡ đúng driver thuộc bản triển khai khi undeploy. Connector/J có trên compile classpath để gọi checkedShutdown, vẫn đóng gói cùng phiên bản 9.6.0. Publisher nội bộ chỉ phân phối hint. Không thay đổi transaction chấm bài.

**Nghiệm thu 7F.3A — COMPLETED.** Build clean package PASS, runner verify-enforcement.ps1 exit 0, MySQL 9.6 cổng 13367, Tomcat 10.1.61 cổng 18085, java.net.http.WebSocket thật. PASS CONNECTED/SUBSCRIBE/UNSUBSCRIBE/PING, từ chối guest/STUDENT/ADMIN-only và origin sai/null/thiếu, quyền sở hữu, đổi chủ, session hết hạn/thu hồi/logout, khóa tài khoản và mất role; JSON sai/quá lớn, phiên bản/lệnh/trường giả và rate limit. PASS hai giảng viên, hai đề, đổi subscription, publisher fixture không rò chéo, tám tab hợp lệ và từ chối tab thứ chín, đóng/mở lặp, đăng ký đồng thời, client ngừng đọc trong khi client khác nhận hint. PASS restart Tomcat, reload webapp cùng JVM, kiểm tra thread ID executor cũ đã kết thúc và login/mở socket trên deployment mới. PASS hồi quy 7F.1/7F.2, 7E.2–4B, autosave, heartbeat sinh viên, submit và Edge 390/1280. NOT RUN TLS/WSS qua reverse proxy thật, load test quy mô lớn, bão hòa mạng/queue tới mức đầy kernel buffer, heap profiling dài hạn. Log target/ws-final.log. Database development không được sử dụng.

## 7F.3B — Phát thay đổi nghiệp vụ sau commit

Nhánh `feature/exam-proctoring`, HEAD đầu kỳ `0e94b2b`. Luồng thực tế đi từ HTTP qua Service và JDBC, chờ MySQL commit và đóng connection rồi mới phân phối Change qua registry của webapp. Các lời gọi transaction lồng nhau trên cùng thread dùng connection ngoài, một lỗi lồng đánh dấu rollback-only cả khi caller bắt exception. Đọc dashboard, claim/ACK và lưu lại cùng lựa chọn đều không sinh thông báo thay đổi nghiệp vụ.

**Phạm vi mã nguồn**

- Thêm `service/DashboardChanges.java`. Cập nhật `service/JdbcUnitOfWork.java` để gom callback theo transaction và cô lập lỗi publisher sau commit.
- `service/AttemptService.java` báo bắt đầu, thay đổi đáp án, nộp thủ công và chấm hết hạn kể cả worker. `service/AttemptContactService.java` báo heartbeat, timeout, kết nối lại và nhiều phiên.
- `service/ProctoringService.java` báo sự kiện browser mới, cảnh báo V10/V11 và buộc nộp. `service/ReviewService.java` báo review đã ghi audit. `service/ExamService.java` báo sửa đề, đổi trạng thái và phân công trực tiếp cho cá nhân, lớp, học phần hoặc PUBLIC.
- `websocket/DashboardSocket.java` và `websocket/DashboardSockets.java` xử lý subscription, bảo vệ hàng đợi, gộp heartbeat/tiến độ, phục hồi khi quá tải và giải phóng tài nguyên lúc dừng Tomcat.
- Fixture trong `scripts/VerifyAttempts.java`, `VerifyDashboardSocket.java`, `SocketPublisherFixture.java` và `VerifyNestedCommit.java`. `smoke-test.ps1` biên dịch fixture riêng. `verify-attempt-browser.mjs` chờ tín hiệu đồng bộ giữa hai browser test. `verify-exam-layout.ps1` tách stderr của Edge khỏi kết quả đo DOM và kiểm tra exit code.
- Cập nhật `docs/crud-roadmap.md`, `docs/dashboard-websocket-contract.md` và biên bản này. Thay đổi khoảng trắng V9 đã tồn tại khi bắt đầu.

**Tái lập trên Windows**

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-25.0.2'
.\mvnw.cmd clean package
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1
```

Runner tạo datadir mới trong target, xác minh @@datadir và cổng MySQL 13367 trước khi tạo schema role_test riêng. Tomcat trên 18085 nhận HTTP và WebSocket từ các session độc lập. Các trigger gây lỗi, named lock làm barrier và fixture giữ worker chỉ phục vụ môi trường này. Kịch bản nghiệp vụ dùng HTTP thật để phát tín hiệu; fixture gọi dispatch trực tiếp phục vụ kiểm thử hạ tầng. Maven kiểm tra biên dịch/đóng gói; các bài kiểm thử tích hợp chạy bằng runner.

**7F.3B — COMPLETED, 28/11/2026.** Maven clean package PASS. Runner verify-enforcement.ps1 kết thúc với exit code 0. Log cục bộ nằm tại `target/verify-7f3b.log`.

| Nhóm kiểm thử | Kết quả quan sát trên MySQL 9.6.0, Tomcat 10.1.61 |
| --- | --- |
| Maven, ba API REST, Dashboard thủ công | PASS. Build WAR bằng release 21. Hai phiên giảng viên và sinh viên độc lập, đối chiếu REST với trạng thái lượt, số câu, điểm và cảnh báo trong MySQL. |
| Ghi và phát thông báo | PASS. Bắt đầu, chọn rồi xóa đáp án, retry giữ nguyên lựa chọn, heartbeat, nhiều phiên, kết nối lại, cảnh báo V10/V11, nộp thủ công, hết giờ, buộc nộp và lưu review. Đổi trạng thái đề và tạo/thu hồi phân công PUBLIC được kiểm chứng qua HTTP và MySQL. |
| Nguyên tử và lỗi | PASS. Named lock giữ giao dịch ở audit trước commit. Client chưa nhận các hint kết thúc và connection độc lập còn đọc IN_PROGRESS. Gây lỗi ghi event, warning, notification, điểm và audit rồi kiểm tra rollback. Lỗi từ publisher thử nghiệm sau commit vẫn trả đúng kết quả; fixture lồng nhau chứng minh rollback-only. |
| Đồng thời và phục hồi | PASS. Hai sinh viên lưu đáp án, gửi heartbeat và tạo cảnh báo song song. Cảnh báo cuối cạnh tranh với autosave, submit và timeout; retry sau HTTP timeout giữ đúng điểm. Làm đầy 256 ô chờ khi giữ cả bốn worker; thao tác thu hồi PUBLIC vẫn commit và socket nhận close để tải lại snapshot. |
| Quyền, restart và reload | PASS. Kiểm tra Origin, vai trò, sở hữu đề, logout, thu hồi session, hai đề và nhiều tab. Giữ worker khi đổi subscription hoặc đổi chủ rồi thả hàng đợi. Socket cũ không nhận hint sai phạm vi. Sau restart, heartbeat cạnh tranh với bộ quét timeout vẫn trả về CONNECTED qua REST. Reload webapp giải phóng các thread executor đã ghi nhận và cho phép mở socket mới. |
| Hồi quy nghiệp vụ và Edge | PASS. FIXED/RANDOM 40 câu, FIRST/LATEST/HIGHEST, xem xét, cảnh báo, autosave offline, reconnect, xác nhận nộp và kiểm tra Dashboard tại 390/1280 px. |

**Số đo của lần chạy lúc 20:52 ngày 28/11/2026.** Với 25 lần lưu, client đã nhận 7 frame tiến độ ở đề FIXED và 6 frame ở đề RANDOM tại điểm lấy mẫu. Với 3 lần lưu, mỗi đề cho 1 frame. Độ trễ lớn nhất từ lúc publisher ghi timestamp sau commit đến callback WebSocket trong bốn mẫu lần lượt là 554, 342, 222 và 211 ms. Một cặp request autosave trên loopback mất 87 ms khi chưa subscribe và 98 ms khi đã subscribe. Sau khi fixture đưa hai heartbeat quá ngưỡng 90 giây, client nhận đủ hai hint sau 25,508 giây. Đây là số đo trong runner, chưa phải percentile cho tải production.

**NOT RUN.** Load test quy mô lớn, đo băng thông/kernel buffer, đếm truy vấn SQL bằng profiler và TLS qua reverse proxy. Thay đổi roster gián tiếp hoặc do tiến trình PHP thực hiện được phản ánh khi tải lại REST. Danh sách message, ví dụ JSON, vùng REST tương ứng và quy tắc reconnect nằm trong [hợp đồng WebSocket](dashboard-websocket-contract.md).

## 7F.3C — Real-time Dashboard Integration (28/11/2026)

Nhánh `feature/exam-proctoring`, HEAD đầu kỳ `170b153`. Giao diện Dashboard giảng viên tại `/teacher/proctoring/dashboard` được nối trực tiếp với WebSocket Foundation (7F.3A) và Event Broadcasting (7F.3B), giữ MySQL và ba REST API 7F.1 là nguồn dữ liệu chính thức duy nhất và không sử dụng AJAX polling định kỳ.

**Phạm vi mã nguồn**

- Backend tương thích tối thiểu: `src/main/resources/dashboard/summary.sql` bổ sung trường boolean JSON `publicExam` (`CAST(IF(EXISTS(...),'true','false') AS JSON)`) giúp cập nhật chú thích đề công khai theo `EXAM_UPDATED` mà không cần tải lại toàn trang; không sửa hợp đồng cũ, không thêm migration, không sửa V1–V11 hay DB development.
- Frontend & giao diện: `WEB-INF/views/proctoring/dashboard.jsp` (thêm `data-ws` theo context path, huy hiệu `#rt-status` và `#rt-stale`), `assets/css/proctoring-dashboard.css` (style trạng thái kết nối và ẩn chắc chắn `[hidden]`), `assets/js/proctoring-dashboard.js` (Native WebSocket client một kết nối/tab, chờ `CONNECTED` → `SUBSCRIBE` → `SUBSCRIBED` → đồng bộ đủ 3 REST snapshot; kiểm tra chặt JSON v1 và phạm vi `examId`; chống trùng `eventId` giới hạn 512 mục; điều phối/gộp REST bằng cờ dirty + `AbortController` + `selectionGen`/`reqGen` + debounce 250 ms thường / 60 ms ưu tiên cho cảnh báo và kết thúc lượt / trần chờ 1000 ms; giữ bộ lọc, sắp xếp, kích thước trang, `<details>` đang mở, tự lùi trang khi trang hiện tại rỗng; hiển thị thời gian heartbeat gần nhất và điểm chi tiết cho lượt đã nộp/buộc nộp; PING/PONG 30 s / timeout 10 s; xử lý `online`/`offline`/`visibilitychange`/`pagehide`/`pageshow`; reconnect exponential backoff có jitter 1 s–30 s; phân biệt close `1008` qua REST `summary` giữa hết phiên/đăng xuất, mất quyền, mất sở hữu đề và server reload/restart; fallback về REST + nút `Làm mới dữ liệu` khi WebSocket không khả dụng từ đầu).
- Cấu hình chạy local VS Code: `scripts/run-local.ps1` mặc định khai báo `$env:ONLINE_EXAM_WS_ORIGINS = "http://127.0.0.1:$Port,http://localhost:$Port"` khi chưa có biến môi trường, giúp `Ctrl + Shift + B` kết nối WebSocket hợp lệ mà không sửa `.env` hay hardcode origin trong mã Java production.
- Kiểm thử: cập nhật `scripts/verify-attempt-browser.mjs` (nâng cấp `--dashboard-live` sang cập nhật tự động không bấm Làm mới, đo độ trễ, giữ `<details>` qua `REVIEW_UPDATED`, kiểm tra ảnh 390/1280 px), tạo mới `scripts/verify-dashboard-realtime.mjs` (toàn bộ ca nghiệp vụ thật, fault-injection giao thức, reload webapp và đăng xuất ngoài cửa sổ), và tích hợp vào `scripts/VerifyAttempts.java`. Tài liệu cập nhật: `docs/crud-roadmap.md`, `docs/dashboard-websocket-contract.md` và biên bản này. Thay đổi khoảng trắng V9 đã có sẵn trước khi bắt đầu được bảo toàn nguyên vẹn.

**Tái lập trên Windows**

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-25.0.2'
.\mvnw.cmd clean package
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-enforcement.ps1
```

**7F.3C — COMPLETED, 28/11/2026.** Maven `clean package` PASS (release 21, `target/online-exam.war`). Runner `scripts/verify-enforcement.ps1` kết thúc với **exit code 0** trên MySQL 9.6 cô lập (`127.0.0.1:13367`), Tomcat 10.1.61 (`127.0.0.1:18085`) và Edge headless thật. Log đầy đủ lưu tại `target/verify-7f3c-final.log`; ảnh nghiệm thu tại `target/dashboard-390.png` và `target/dashboard-1280.png`.

| Nhóm kiểm thử | Kết quả thực tế trên MySQL 9.6, Tomcat 10.1.61, Edge headless |
| --- | --- |
| Build & nâng cấp V11 | PASS `mvnw.cmd clean package` và nâng cấp V10→V11 trên schema cô lập. |
| Nghiệp vụ Real-time (không bấm Làm mới, không reload) | PASS kết nối đúng `/ws/teacher/proctoring/dashboard` (1 socket/tab, không query token), 0 REST polling trong 2,5 s nhàn rỗi; bật/tắt `PUBLIC` tự cập nhật chú thích và số đủ điều kiện; bắt đầu thi, lưu 5 đáp án (RANDOM 40/50), xóa 1 đáp án (5/40→4/40), cảnh báo V10/V11 lặp, buộc kết thúc (`FORCED_SUBMITTED`, điểm gốc/trừ/cuối), nộp thủ công, tự nộp hết giờ (`AUTO_SUBMITTED`) và cập nhật review (`FALSE_POSITIVE`) giữ nguyên `<details>` đang mở và không đổi điểm. |
| Heartbeat & nhiều phiên | PASS tự cập nhật `Đang kết nối` + giờ heartbeat UTC, `Nhiều phiên`, tự chuyển `Heartbeat quá hạn / mất kết nối` sau khi quá ngưỡng 90 s, tự khôi phục `Đang kết nối` khi sinh viên gửi lại heartbeat; lượt đã nộp hiển thị `Không áp dụng`; mất kết nối WebSocket phía giảng viên không ảnh hưởng heartbeat sinh viên (HTTP 204). |
| Bộ lọc, phân trang, offline & reconnect | PASS giữ nguyên bộ lọc `status=IN_PROGRESS`, `sort=oldest`, `pageSize=1`; tự lùi từ Trang 2 về Trang 1 khi sinh viên nộp làm trang 2 rỗng; ngắt mạng Dashboard hiện `Mất kết nối — đang kết nối lại` + `Dữ liệu có thể đã cũ`, sinh viên vẫn thi và bị buộc nộp trong lúc giảng viên offline, khi online lại Dashboard tự reconnect và resync đủ trạng thái cuối; nút `Làm mới dữ liệu` thủ công hoạt động; ảnh 390 px và 1280 px đạt, không tràn ngang, huy hiệu `Dữ liệu có thể đã cũ` ẩn đúng khi đang hoạt động. |
| Reload, restart & mất quyền | PASS đăng xuất từ phiên khác tự xóa dữ liệu và chuyển về `/login`; mất quyền sở hữu đề trong DB (`1008` + REST `404`) xóa bảng giám sát và báo không thuộc phạm vi; JMX reload webapp trên Tomcat đóng socket, phát hiện session in-memory bị xóa bởi Tomcat, chuyển sạch về `/login` và khôi phục Real-time sau khi đăng nhập lại; khởi động lại Tomcat giữ nguyên trạng thái và điểm. |
| Fault-injection giao thức & race (tách riêng với nghiệp vụ thật) | PASS bỏ qua JSON lỗi/sai version/sai `examId` (0 REST call); chống trùng `eventId` (2 frame trùng → đúng 1 lượt 3 REST call); bỏ qua hint tiến độ đến muộn sau `FORCED_SUBMITTED`; hint đến khi REST đang chạy kích hoạt lượt fetch bù không mất cập nhật; close `1013` tự reconnect; `ERROR/ACCESS_DENIED` xóa dữ liệu không rò rỉ đề cũ; WebSocket bị chặn từ đầu tự fallback về REST với `Real-time không khả dụng` và nút `Làm mới dữ liệu` vẫn hoạt động; `pagehide` đóng socket và giải phóng timer; chuyển đề nhanh hủy/bỏ response cũ; cô lập lỗi từng panel 400/403/404/500/503/JSON hỏng và không hiện trạng thái xanh khi panel lỗi. |
| Bảo mật & hồi quy 7A–7F.3B | PASS XSS tên đề (`<img src=x onerror=...>`) và tên sinh viên hiển thị dạng văn bản; Origin sai/null/thiếu 403; STUDENT/guest 403/302; rollback không phát hint; hồi quy FIXED/RANDOM 40/50, autosave offline/retry, 5 detector 7B, cảnh báo 7E.2/V11, review 7E.3, form xác nhận nộp bài 7C và 10/10 bố cục Edge 390/1280 px. |

**Số đo thực tế (lượt chạy cuối ngày 28/11/2026, `target/verify-7f3c-final.log`, loopback cục bộ — không phải độ trễ 0 hay tải production):**

- Độ trễ cập nhật tiến độ: `57 ms` (live 3 câu) và `184 ms` (burst 5 câu gộp thành `2` WS frame → `2` REST call, `0` call `events`).
- Độ trễ cập nhật cảnh báo: `186 ms` (`6` WS frame gộp thành `3` REST call).
- Độ trễ cập nhật `FORCED_SUBMITTED`: `106 ms`.
- Độ trễ cập nhật review `FALSE_POSITIVE`: `406 ms`.
- Độ trễ `heartbeat timeout` (từ lúc fixture đặt quá 90 s đến khi Dashboard cập nhật qua bộ quét 7C 30 s): `14.585 ms`.
- Độ trễ `offline → online` reconnect & resync đầy đủ: `205 ms`.

**NOT RUN / Giới hạn chuyển tiếp sang 7F.4:** Kiểm thử tải lớn nhiều giảng viên/nhiều trăm sinh viên đồng thời, kiểm thử trên `online_exam_dev`, triển khai đa node Tomcat, TLS/WSS qua reverse proxy thật, đo profiler SQL và giấc ngủ phần cứng máy tính thật (chỉ kiểm tra bằng sự kiện trình duyệt và ngắt mạng CDP). Thay đổi trực tiếp từ PHP/SQL ngoài JVM hoặc thay đổi gián tiếp (thành viên lớp/ghi danh) cần đồng bộ qua nút `Làm mới dữ liệu` hoặc reconnect. Chưa triển khai 7F.4.
# 7E.5 — Cấu hình chính sách giám sát trên website Java

Trạng thái COMPLETED ngày 29/11/2026. Runner `verify-enforcement.ps1` kết thúc với mã 0. Sau khi khởi động lại Tomcat, trạng thái buộc nộp và điểm vẫn đúng. Dashboard xử lý đăng xuất và reload ứng dụng. Năm màn hình bắt đầu, làm bài, xác nhận nộp, lịch sử thi và lịch sử giám sát đạt kiểm tra bố cục ở 390 và 1280 px. Xem [bảng audit, danh sách thành phần thay đổi và hướng dẫn cấu hình](anti-cheat-configuration.md).

| Hạng mục | Kết quả thực tế |
|---|---|
| Maven Wrapper `clean package` | PASS, tạo WAR. |
| Cấu hình qua giao diện | PASS, tạo đề chưa có mẫu, tạo mẫu giới hạn ẩn trang 2 và thoát toàn màn hình 1, lưu ngưỡng 3 và điểm trừ 2, công bố và tạo lịch công khai. |
| Sinh viên | PASS, đọc quy định, bắt đầu thi, thấy số cảnh báo do server trả về, reload vẫn thấy số đã lưu. Năm lần thay đổi visibility mô phỏng dẫn tới buộc nộp. Kiểm tra trạng thái và điểm sau trừ trực tiếp trong MySQL cô lập. |
| Hồi quy | PASS trên các kịch bản FIXED/RANDOM 40/50, hai sinh viên, autosave, xác nhận nộp, rollback, tranh chấp đồng thời, claim/ACK, dashboard giảng viên và reconnect. Kiểm tra dashboard/review dùng fixture riêng. |
| Detector | Edge chạy thật. Fullscreen dùng API trình duyệt, copy bằng lệnh trình duyệt. Blur/paste và chuỗi visibility đánh ngưỡng có dùng sự kiện mô phỏng. Hai profile độc lập thực sự gửi heartbeat. Timeout dùng fault injection bằng cách làm cũ phiên thử nghiệm. |
| Giới hạn | NOT RUN với Alt+Tab vật lý, extension của người dùng và mất kết nối phần cứng. Audit development chỉ đọc. |

Ảnh sau khi lưu quy định nằm ở `target/policy-390.png` và `target/policy-1280.png`. Build sạch tiếp theo sẽ xóa các ảnh này.

## UX.1 · CRUD bất đồng bộ cho trang đề thi

Nhánh `feature/exam-proctoring`, HEAD ban đầu `355ac0c`. Đã triển khai lưu tại chỗ cho cấu hình, quy định, mẫu giám sát, câu hỏi và phân công. Tạo đề và chuyển trạng thái điều hướng sau commit. [Audit action, hợp đồng fragment, các file và hướng dẫn kiểm thử](async-crud-ui-contract.md).

Ngày 29/11/2026, Maven clean package tạo WAR thành công. Trên Edge headless, Tomcat 10.1 và MySQL 9.6 cô lập, chuỗi thêm → đổi điểm/thứ tự → loại → thêm câu thực hiện 8 request, 0 lần chuyển document. Nút thêm lệch 0 px, giữ focus; một lần đo từ thao tác đến quan sát DOM là 133 ms, bao gồm thời gian polling của runner. Tên đề nhập dở vẫn còn. Kiểm thử đã quan sát 409 thật trên stamp cũ, một POST khi bấm đúp, giữ bộ lọc sau lỗi tạo đề, tạo bằng PRG khi tắt JavaScript, cập nhật chính sách và lịch công khai. Mất response sau commit, mạng ngắt trước POST, lỗi fragment, JSON sai và 503 ở client được kiểm tra bằng fault injection trong Edge.

**Nghiệm thu chức năng UX.1: COMPLETED.** Runner hồi quy đầy đủ và runner riêng `-ExamUiOnly` đều kết thúc với mã 0. Sau các tinh chỉnh cuối về bộ chọn câu, giữ bản nhập và phục hồi GET, WAR được đóng gói lại và chạy lại bộ riêng.

| Phạm vi | Kết quả |
|---|---|
| Tạo đề, lỗi nhập, JavaScript tắt | PASS. Native POST/PRG mở đúng đề. Lỗi tạo giữ bộ lọc và dữ liệu nhập. Double-click tạo đúng một đề trong MySQL. |
| Cấu hình, mẫu và nội dung đề | PASS. Tên chứa markup hiển thị như văn bản. Khi đổi mẫu làm bản nhập ở form cấu hình xung đột, form giữ giá trị và yêu cầu đối chiếu. Câu đã chọn biến mất khỏi bộ chọn và xuất hiện lại sau khi loại. |
| Lịch thi | PASS. Tạo, cập nhật, thu hồi lịch PUBLIC; tạo và thu hồi lịch lớp học phần, cá nhân, lớp hành chính. Giữ panel đang mở. |
| Bảo mật và nhất quán | PASS. CSRF sai trả 403, mất session về login, student bị từ chối, fragment kiểm tra quyền sở hữu. Hai phiên giảng viên cùng ghi chỉ một phiên thành công. Lỗi audit rollback cả thay đổi câu. |
| Trên Edge, WAR cuối | 138 ms cho một thao tác thêm, lệch 0 px tại nút, focus giữ đúng. Chuỗi bốn thao tác có 8 request, 0 lần chuyển document và 0 lỗi JavaScript không được xử lý trên window. Tổng layout-shift quan sát được trong chuỗi là 0,623; phép đo gộp cả việc thêm và loại hàng. Chưa tách riêng phần đóng góp của toast hoặc từng vùng. |
| HTTP và mạng | PASS với 409 thật, 503 mô phỏng, JSON sai, lỗi trước khi gửi và mất phản hồi sau commit. Nút đồng bộ gửi GET khi fragment thất bại. |
| Hồi quy | PASS. FIXED/RANDOM, điểm và chính sách chọn lượt, cảnh báo, autosave, heartbeat, review, buộc nộp, dashboard, reconnect, Tomcat restart, xác nhận nộp. Bố cục trang đề và các màn hình lượt thi được kiểm tra ở 390/1280 px. |
| Chưa đo | Không có baseline độ trễ trên cùng fixture cho WAR cũ. Chưa đo mạng vật lý bị ngắt, thời gian chờ đủ 30 giây hoặc độ lệch từng nút trên mọi kích thước màn hình. |
## UX.2 và UX.3 · nghiệm thu ngày 29/11/2026

| Giai đoạn | Thay đổi | Các file triển khai |
| --- | --- | --- |
| UX.2 | Lưu ngân hàng, nội dung câu hỏi, các đáp án, đáp án đúng, chủ đề và độ khó trên form đang mở. Công bố hoặc lưu trữ cập nhật vùng chi tiết câu hỏi. | `QuestionCatalogServlet.java`, `question/form.jsp`, `question/detail.jsp`, `assets/js/question-editor.js` |
| UX.3 | Sửa hồ sơ sinh viên hoặc giảng viên tại chỗ. Khóa/mở khóa cập nhật kết quả trong danh bạ đang lọc. Cấp/thu hồi quyền cập nhật các thẻ vai trò, giữ bước xác nhận thu hồi ADMIN. | `UserManagementServlet.java`, `admin/users.jsp`, `admin/user-form.jsp`, `admin/user-roles.jsp` |

Cả hai dùng `assets/js/async-form.js` của UX.1 cho loading, toast, ngăn nhấn lặp và đồng bộ lại sau commit. Servlet gọi các service nghiệp vụ hiện có. Tạo bản ghi chuyển sang trang đích sau khi server xác nhận. Chức năng mở bản nháp mới từ câu đã công bố tiếp tục tạo bản ghi độc lập. Cách chạy lại nằm trong `docs/async-crud-ui-contract.md`.

Kiểm thử dùng `scripts/VerifyAttempts.java`, `scripts/verify-attempt-browser.mjs` và `scripts/verify-enforcement.ps1`. Các fixture học phần trong `VerifyOfferings.java`, `VerifyEnrollments.java` và `VerifyClasses.java` dùng năm học liên tiếp và mã học kỳ đã được service chấp nhận.

**PASS trên Edge headless, Tomcat thật và MySQL loopback cô lập.** UX.2 sửa ngân hàng, tạo câu hỏi, sửa liên tiếp, công bố, lưu trữ và kiểm tra ba phiên bản nội dung trong MySQL. UX.3 tạo tài khoản, khóa/mở khóa trong danh sách đang lọc, giữ từ khóa nhập dở, sửa hồ sơ hai lần và cấp/thu hồi TEACHER. SQL xác nhận trạng thái ACTIVE và số điện thoại sau lần lưu cuối. Cả hai đã thử conflict, mất kết nối trước POST, GET lỗi sau commit và hết phiên.

| Thao tác đo trên Edge | Rộng | Độ trễ quan sát | Request | Navigation | Lệch nút lưu | Focus |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Sửa câu hỏi | 390 / 1280 px | 945 / 593 ms | 2 | 0 | 0 px | Giữ |
| Sửa hồ sơ | 390 / 1280 px | 304 / 343 ms | 2 | 0 | 0 px | Giữ |

Mỗi số độ trễ là một mẫu cục bộ, có cả thời gian công cụ phát hiện DOM đã cập nhật. Hồi quy UX.1 thêm/sửa/loại/thêm câu ghi nhận 8 request và 0 document navigation. Thao tác thêm câu lệch 0 px. PASS Maven clean package.

**UX.2 — COMPLETED.** PASS hồi quy quyền sở hữu ngân hàng, quyền đọc đáp án, validation, phân trang, ghi đồng thời, rollback và tính bất biến của câu đã tham chiếu.

**UX.3 — COMPLETED.** PASS hồi quy quyền ADMIN, CSRF, hiển thị tên có ký tự HTML, khóa/mở khóa, thu hồi phiên, thu hồi quyền đồng thời, audit và rollback. Bộ hồi quy đầy đủ cũng PASS sau khi tăng thời gian bộ thử Edge chờ Java chuẩn bị fixture buộc nộp bài. Các log của lần nghiệm thu nằm ở `target/ux-final-ui.log`, `target/ux-rerun-catalog.log` và `target/ux-rerun-full.log`.

**Giới hạn đo.** Tạo mới, xem chi tiết và duyệt kết quả tìm kiếm có chuyển trang chủ đích. Các phép đo độ trễ và vị trí ở trên chỉ áp dụng cho hai form đã nêu. NOT RUN kiểm thử tải nhiều người dùng trên môi trường triển khai thực tế.

## UX.4 — Quản lý danh mục và tổ chức đào tạo (29/11/2026)

Nhánh `feature/exam-proctoring`, kế thừa nền tảng `assets/js/async-form.js` (`X-Partial-Update: crud-form`) của UX.1–UX.3. Đã rà soát toàn bộ mã nguồn và chỉ triển khai cho các danh mục/tổ chức đào tạo thực sự tồn tại (môn học, chủ đề, lớp hành chính và thành viên lớp, lớp học phần và phân công giảng viên, ghi danh). Bảng/module `khoa` và `ngành` chưa có trong schema V1–V11 hay mã nguồn Java nên không tự sinh mới.

**Thay đổi chính**

- `assets/js/async-form.js`, `assets/js/ui.js`: hỗ trợ cập nhật nhiều mảnh cùng vùng qua `data-crud-part` (giữ nguyên form lọc `class-filters.jspf` bên ngoài), mở rộng `formKey` (`data-form-key`, `student`, `offering`, `event`) để tránh trùng khóa khi bảo toàn bản nháp, cải thiện khôi phục focus hàng theo `data-row-key`, và gắn lại `select[data-topic-parent]` khi có sự kiện `crud:updated`.
- `QuestionCatalogServlet.java`, `question/form.jsp`, `question/detail.jsp`: mở `data-crud-write` và `text/plain` 400/409 cho module `topics`.
- `SubjectManagementServlet.java`, `academic/subject-form.jsp`, `academic/subject-detail.jsp`: tạo mới điều hướng (`X-CRUD-Location`), sửa và lưu trữ môn học tại chỗ, giữ nguyên kiểm tra `409` khi môn đang được tham chiếu.
- `SchoolClassServlet.java`, `academic/class-form.jsp`, `academic/class-detail.jsp`: tạo mới điều hướng, sửa lớp tại chỗ; màn chi tiết lớp chia 3 mảnh (`header`, `join`, `roster`) để thêm sinh viên theo mã, rời lớp, quay lại lớp và lưu trữ lớp tại chỗ mà không làm mất bộ lọc/từ khóa đang nhập.
- `OfferingManagementServlet.java`, `academic/offering-form.jsp`, `academic/offering-detail.jsp`: tạo mới điều hướng, sửa/phân công lại giảng viên và đóng lớp học phần tại chỗ (giữ nguyên bảng danh sách sinh viên).
- `EnrollmentServlet.java`, `academic/enrollment-form.jsp`, `academic/enrollment-detail.jsp`: tạo mới điều hướng, báo lỗi trùng ghi danh `409` tại chỗ, thu hồi/hoàn tất tại chỗ và giữ nguyên bảo vệ khi học phần đã phân công đề thi hoặc sinh viên đã có lượt thi.
- Kiểm thử: bổ sung `--academic-ui` trong `scripts/verify-attempt-browser.mjs` và xác minh MySQL/audit/RBAC/CSRF trong `scripts/VerifyAttempts.java`.

**UX.4 — COMPLETED, 29/11/2026.** Build Maven `clean package` PASS (`BUILD SUCCESS`, Java release 21). Cả hai lần chạy độc lập `scripts/verify-enforcement.ps1 -ExamUiOnly` (Edge 390/1280, Tomcat 10.1, MySQL 9.6 cô lập) và `scripts/verify-enforcement.ps1 -CatalogRegression` (`target/ux4-catalog.log`) đều kết thúc với **exit code 0**.

| Thao tác UX.4 đo trên Edge (`target/ux5-ui.log`) | Rộng | Độ trễ | Request | Navigation | Lệch neo | Focus |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Sửa môn học (`subject`) | 390 / 1280 px | 137 / 136 ms | 2 | 0 | 0 px | Giữ |
| Sửa chủ đề (`topic`) | 1280 px | 142 ms | 2 | 0 | 0 px | Giữ |
| Sửa lớp hành chính (`class`) | 390 / 1280 px | 132 / 134 ms | 2 | 0 | 0 px | Giữ |
| Thành viên lớp (`leave` / `rejoin`, giữ bộ lọc nhập dở) | 1280 px | 138 / 138 ms | 2 | 0 | 0 px | Giữ |
| Phân công lại lớp học phần (`offering`) | 1280 px | 134 ms | 2 | 0 | 0 px | Giữ |

| Hạng mục kiểm thử UX.4 | Kết quả |
| --- | --- |
| CRUD tại chỗ, XSS escaping, bấm đúp, `409` tham chiếu/trùng ghi danh/version cũ, phục hồi GET, hết phiên | PASS trên Edge + MySQL cô lập (`--academic-ui`). |
| Tính bền MySQL, audit logs (`SUBJECT_*`, `CLASS_*`, `OFFERING_*`, `WITHDRAWN`), RBAC (STUDENT/TEACHER 403), CSRF partial 403 | PASS (`VerifyAttempts.java`). |
| Hồi quy backend toàn bộ danh mục, ràng buộc khóa ngoại, bảo vệ đề đã công bố & phân công thi | PASS (`-CatalogRegression`: `VerifyRoles`, `VerifySubjects`, `VerifyOfferings`, `VerifyEnrollments`, `VerifyClasses`, `VerifyQuestionCatalog`). |

## UX.5 — Chuẩn hóa UX toàn hệ thống (29/11/2026)

Audit toàn bộ `<form>` và `<script>` trên mọi JSP của ADMIN, TEACHER và STUDENT. Phát hiện 1 màn hình nghiệp vụ còn reload PRG toàn trang không cần thiết (`proctoring/review-detail.jsp`), 2 nhánh trả lỗi HTML thay vì `text/plain` ở `UserManagementServlet.java` (`changeRole`, `changeStatus`), thiếu style loading cho `form[data-crud-write][aria-busy=true]`, toast chỉ dùng 1 màu chung chưa phân biệt thành công/cảnh báo/lỗi, thiếu `aria-invalid` cho client-side validation, `ui.js` chưa gắn lại `select[name='mode']` sau partial update đề thi, và 1 file JS utility trùng lặp không còn tham chiếu (`assets/js/exam-scroll.js`).

**Thay đổi chính**

- `ViolationReviewServlet.java` & `WEB-INF/views/proctoring/review-detail.jsp`: chuyển gửi quyết định review sang `X-Partial-Update: crud-form` (`X-CRUD-Region: review-detail`, `204`, `text/plain` 400/409), gắn `data-row-key="event-<id>"` và `tabindex="-1"` để giữ vị trí cuộn/focus trên thẻ sự kiện vừa review đồng thời bảo toàn `<details open>` và bản nháp của các sự kiện khác; giữ nguyên PRG `302` (`&saved=1`) khi tắt JavaScript.
- `UserManagementServlet.java`: bổ sung `writeError(...)` trả `text/plain;charset=UTF-8` cho `400`/`409` ở `changeRole` và `changeStatus` khi gọi partial.
- `assets/js/async-form.js` & `assets/css/app.css`: chuẩn hóa toast 3 trạng thái (`.is-success` tự ẩn sau 4,5 giây + dừng khi hover/focus, `.is-warning`, `.is-error`, đóng bằng `Escape`, `role="status"`/`role="alert"`), `.exam-feedback` / `.exam-feedback.is-warning`, loading state thống nhất cho cả `data-exam-write` và `data-crud-write` (`aria-busy="true"`, `data-loading="true"`, không gây layout shift), client-side inline validation (`aria-invalid="true"` + `.exam-feedback[data-validation="true"]`), khôi phục focus/cuộn cho hàng có `tabindex="-1"`, và phát sự kiện `crud:updated` ở cả luồng đề thi.
- `assets/js/ui.js`: tách `initModeSelects()` chạy cùng `initTopicParents()` trên sự kiện `crud:updated`.
- Xóa `assets/js/exam-scroll.js` (không còn tham chiếu ở bất kỳ file nào).
- Kiểm thử: bổ sung `--ux5-ui` và `--ux5-admin` trong `scripts/verify-attempt-browser.mjs`; bổ sung xác minh DB/audit/RBAC/CSRF/PRG fallback và đồng bộ cửa sổ `LoginLimit` 5 phút cho bước đăng nhập thứ 11 trong `scripts/VerifyAttempts.java` (không thay đổi giới hạn bảo mật production trong `AuthenticationService.java`).

**UX.5 — COMPLETED, 29/11/2026.** Toàn bộ 3 tổ hợp kiểm thử sau build cuối (`target/online-exam.war`, Java release 21, `node --check` PASS) đều kết thúc với **exit code 0**:

- `target/ux5-ui.log` (`scripts/verify-enforcement.ps1 -ExamUiOnly`): PASS toàn bộ UX.1, UX.2, UX.3, UX.4 và UX.5.
- `target/ux5-catalog.log` (`scripts/verify-enforcement.ps1 -CatalogRegression`): PASS toàn bộ 6 suite hồi quy tài khoản và danh mục.
- `target/ux5-full.log` (`scripts/verify-enforcement.ps1`): PASS toàn bộ hồi quy hệ thống 7A–7E.5, UX.1, Real-time Dashboard 7F.1–7F.3C, WebSocket reload/logout, khởi động lại Tomcat và 10/10 bố cục Edge 390/1280 px.

| Thao tác UX.5 đo trên Edge (`target/ux5-ui.log`) | Rộng | Độ trễ | Request | Navigation | Lệch neo | Focus / Bảo toàn |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Lưu quyết định review sự kiện 1 (bấm đúp + delay 150 ms) | 1280 px | 260 ms | 2 (1 POST) | 0 | 0 px | Giữ focus thẻ sự kiện 1; giữ nguyên `<details open>` + `WARNING` + bản nháp sự kiện 2; `aria-busy` & `data-loading` quan sát đúng; XSS escaped |
| Lưu quyết định review sự kiện 2 | 390 px | 134 ms | 2 | 0 | không tràn ngang | Giữ nguyên document, 0 overflow |
| Thu hồi quyền ADMIN cuối (`admin/users/roles?id=1`) | 1280 px | — | 1 POST (`409`) | 0 | — | Hiển thị đúng `text/plain` (`Không thể thu hồi quyền ADMIN hoạt động cuối cùng.`) + `.exam-feedback.is-warning` + `.exam-toast.is-warning` |

| Hạng mục kiểm thử UX.5 & hồi quy | Kết quả |
| --- | --- |
| Inline validation (`aria-invalid`, `.exam-feedback[data-validation]`), đóng toast bằng `Escape`, toast 3 trạng thái, loading state | PASS (`--ux5-ui`). |
| `409` review trùng (`text/plain` + warning toast), phục hồi GET sau commit (`Đồng bộ lại`, 1 POST), hết phiên về `/login`, non-partial PRG `302` fallback, RBAC/CSRF (STUDENT/ADMIN 403, CSRF sai 403) | PASS (`--ux5-ui`, `VerifyAttempts.java`). |
| Hồi quy UX.1–UX.4 (đề thi, ngân hàng/câu hỏi, người dùng, môn/chủ đề/lớp/học phần/ghi danh) | PASS (`target/ux5-ui.log`, `target/ux5-catalog.log`). |
| Hồi quy Anti-Cheat 7A–7E.5 (autosave, heartbeat, cảnh báo, fullscreen, xác nhận nộp), Real-time Dashboard 7F.3C, Tomcat restart, 10/10 bố cục Edge 390/1280 px | PASS (`target/ux5-full.log`). |
| **NOT RUN** | Kiểm thử tải nhiều người dùng đồng thời trên môi trường triển khai thật, kiểm thử trực tiếp trên `online_exam_dev`, kiểm thử screen-reader phần mềm (NVDA/JAWS) ngoài kiểm tra thuộc tính ARIA/keyboard tự động, và các hạng mục 7F.4 / webcam / AI (ngoài phạm vi UX.4–UX.5). |

## 7F.4 — Performance & Security Validation (29/11/2026)

Nhánh `feature/exam-proctoring`, thực hiện toàn bộ kiểm thử tải, SQL `EXPLAIN ANALYZE`, đo độ trễ phát hiện timeout heartbeat, kiểm thử bảo mật và reverse proxy HTTPS/WSS trên môi trường MySQL 9.6 cô lập (`127.0.0.1:13368`) và Tomcat 10.1.61 (`127.0.0.1:18086`), không đụng `online_exam_dev`, `.env` hay migration V1–V11.

### 1. Nút thắt phát hiện từ Baseline (`target/7f4-baseline.log`) và tối ưu thực hiện

1. **Chưa có JDBC Connection Pool (`ConnectionFactory.java`, `JdbcDeployment.java`):** Baseline mở mới `+4.766` kết nối TCP MySQL trong 55 giây ở mức 100 SV (`MaxUsed=117`). → Bổ sung pool nội bộ tách riêng Write Pool (mặc định 48, cấu hình qua `ONLINE_EXAM_DB_POOL_MAX`) và Read Pool (32) cho Dashboard/WS/read-only auth, chạy `SET SESSION time_zone = '+00:00'` một lần/kết nối vật lý và đóng sạch trong `JdbcDeployment.contextDestroyed`.
2. **Khóa ghi toàn đề `FOR UPDATE` trên bảng `exams` (`AttemptDao.java`, `ProctoringEventDao.java`, `ViolationReviewDao.java`):** Mọi thao tác `start`, `take`, `save`, `heartbeat`, `events`, `submit` của 100 SV bị tuần tự hóa trên cùng 1 dòng `exams`, gây `+923` `Innodb_row_lock_waits` và `start`/`take` p95 lên `14,8–15,9 giây`. → Đổi sang `FOR UPDATE OF a FOR SHARE OF e` và `FOR SHARE` trên bảng dùng chung (giữ nguyên khóa độc quyền theo từng `exam_attempts` và từng sinh viên qua `AuthDao.active`, vẫn chặn mọi thao tác sửa/đóng đề của giảng viên).
3. **`AuthenticationFilter.eventSlots = Semaphore(4)` không chờ (`AuthenticationFilter.java`):** Gây `78` / `106` / `376` lỗi `429` (22% tỷ lệ lỗi) khi 30–100 SV gửi heartbeat/sự kiện đồng thời. → Nâng lên `Semaphore(64, true)` với thời gian chờ có cận trên `3 giây` (giữ nguyên hạn mức 120 req/phút/phiên, 30 sự kiện/lượt và trần payload 1024 byte).
4. **N+1 query ở `AttemptService.paper()` và insert rời rạc ở `snapshot()`/`grade()` (`AttemptDao.java`, `AttemptService.java`):** `paper()` chạy 21 truy vấn cho 20 câu; `snapshot()` chạy ~120 câu SQL tuần tự; `grade()` chạy 20 `INSERT` rời rạc. → Gom `allOptions` (21 → 2 truy vấn, `13,58 ms` → `1,40 ms`), multi-row `INSERT` cho `snapshot()` (120 → 3 truy vấn) và `grade()` (22 → 3 truy vấn).
5. **WebSocket fan-out, `revalidate()` 2 kết nối/frame & khóa đọc ở `AuthenticationService` (`DashboardSocket.java`, `DashboardSockets.java`, `DashboardDao.java`, `AuthenticationService.java`, `AuthDao.java`):** Baseline bị `19` lần ngắt `1013` và `ws_delivery p95 = 4.587 ms`. → Gộp kiểm tra phiên+vai trò+quyền sở hữu vào 1 truy vấn `DashboardDao.authorized(...)` trên Read Pool, tách `currentReadOnly` cho Dashboard GET, debounce `AuthDao.touch` 10 giây, nâng `DashboardSockets.delivery` lên 8 worker cố định / queue 1024, `flush` 200 ms gửi `deliverBatch`, queue socket 128 frame có gộp hint thừa, đồng thời bổ sung chặn **binary WebSocket frame (`1003 CANNOT_ACCEPT`)**.
6. **3 lỗi Full Table Scan (`type=ALL`) trong truy vấn Dashboard (`dashboard/base.sql`, `dashboard/events.sql`):** `EXPLAIN` phát hiện quét toàn bảng `attempt_sessions`, `proctoring_warnings` và `proctoring_events`. → Dùng `STRAIGHT_JOIN` đi từ `attempt` qua `ix_attempt_sessions_1`, `ix_warning_rule`, `uq_proctoring_events_1` (không đổi schema/migration).
7. **Chu kỳ quét heartbeat timeout 30 giây (`AttemptExpiry.java`, `AttemptContactService.java`):** Gây trễ bổ sung trung vị `28.766 ms` dù `AttemptSessionDao.pending` chỉ tốn `<1 ms`. → Giảm chu kỳ quét xuống `2 giây` và xả tối đa 10 lô/nhịp, **giữ nguyên hoàn toàn ngưỡng timeout 90 giây**.

### 2. So sánh hiệu năng Trước / Sau (`target/7f4-baseline.log` vs `target/7f4-final.log`)

| Mức tải | Chỉ số | Baseline (trước) | Final (sau) | Cải thiện |
| --- | --- | ---: | ---: | --- |
| **30 SV + 1 GV** (`30SV_1T`) | Throughput / Lỗi (`5xx`/`429`) | 16,1 req/s · `0`/`104` | **79,7 req/s · `0`/`0`** | **+395%**, 0 lỗi |
| | `start` / `take` / `save` / `submit` p95 | 7188 / 7882 / 1693 / 2052 ms | **210 / 153 / 35 / 76 ms** | **27×–51×** |
| | `dash_summary` / `participants` / `ws_delivery` p95 | 2008 / 2013 / 2621 ms | **65 / 67 / 207 ms** | **13×–31×** |
| | `close1013` / `RowLockWaits` / `NewConns` | 2 / +223 / +714 | **0 / +1 / +15** | Hết overflow & lock |
| **50 SV + 3 GV** (`50SV_3T`) | Throughput / Lỗi (`5xx`/`429`) | 34,3 req/s · `0`/`167` (`5 netErr`) | **151,1 req/s · `0`/`0`** | **+340%**, 0 lỗi |
| | `start` / `take` / `save` / `submit` p95 | 5152 / 4892 / 2555 / 1555 ms | **28 / 16 / 19 / 69 ms** | **22×–305×** |
| | `dash_summary` / `participants` / `ws_delivery` p95 | 1399 / 1566 / 6803 ms | **24 / 28 / 158 ms** | **43×–58×** |
| | `close1013` / `RowLockWaits` / `NewConns` | 0 / +340 / +1422 | **0 / +8 / +5** | -98% lock & conn |
| **100 SV + 5 GV (5 phòng)** (`100SV_5T_MULTI`) | Throughput / Lỗi (`5xx`/`429`) | 44,8 req/s · `0`/`363` (`1 netErr`) | **244,6 req/s · `0`/`0`** | **+446%**, 0 lỗi |
| | `start` / `take` / `save` / `submit` p95 | 6385 / 6693 / 3681 / 3806 ms | **22 / 14 / 18 / 158 ms** | **24×–478×** |
| | `dash_summary` / `participants` / `ws_delivery` p95 | 1787 / 1898 / 9308 ms | **19 / 19 / 152 ms** | **61×–100×** |
| | `close1013` / `RowLockWaits` | 7 / +761 | **0 / +15** | Hết overflow |
| **100 SV + 5 WS (1 phòng)** (`100SV_5WS_SINGLE`) | Throughput / Lỗi (`5xx`/`429`) | 30,6 req/s · `0`/`376` (`5 netErr`) | **247,1 req/s · `0`/`0`** | **+707%**, 0 lỗi |
| | `start` / `take` / `save` / `heartbeat` / `submit` p95 | 15862 / 14824 / 9107 / 4069 / 5894 ms | **25 / 14 / 18 / 12 / 125 ms** | **47×–1059×** |
| | `dash_summary` / `participants` / `events` p95 | 832 / 888 / 625 ms | **22 / 28 / 32 ms** | **20×–38×** |
| | `ws_delivery` p50 / p95 / max (3.196 frame → 91 REST) | 1784 / 4587 / 5814 ms | **2 / 155 / 226 ms** | **30×** |
| | `dash_e2e` p50 / p95 (commit → debounce → REST) | 3155 / 5479 ms | **607 / 1035 ms** | **5,3×** (trần debounce 1s) |
| | `close1013` / `MaxUsed` / `NewConns` / `RowLockWaits` | 19 / 117 / +4766 / +923 | **0 / 60 / +2 / +45** | 0 overflow, -95% lock |
| | Tài nguyên Tomcat cuối mức 100 SV | Heap 54 MB, RSS 316 MB, GC +479 ms | **Heap 50/4024 MB, RSS 236 MB, GC +13 ms, CPU 12,0%** | Ổn định, không rò rỉ |
| **Heartbeat Timeout Lag** (sau mốc 90 giây) | Độ trễ bổ sung DB / WS (3 mẫu) | Trung vị `28.766 ms` (max `28.771 ms`) | **Trung vị `613 / 614 ms`** (min `561`, max `1796 ms`) | **47× nhanh hơn** |

*(Ghi chú trung thực: trong lượt `100SV_5WS_SINGLE` cuối, `dash_e2e p95 = 1035 ms` do client chủ động áp dụng trần debounce `MAX_WAIT_MS = 1000 ms` trong cơn burst liên tục 247 req/s cộng ~25 ms REST; `dash_e2e p50 = 607 ms` và `ws_delivery p95 = 155 ms`. Dưới tải disk I/O nền cao của Windows với `innodb_flush_log_at_trx_commit=1`, độ trễ cục bộ có thể biến thiên theo tốc độ `FlushFileBuffers` của ổ đĩa máy chủ.)*

### 3. Kết quả SQL `EXPLAIN ANALYZE` (100 SV hoạt động) & Đề xuất Index mới (chờ duyệt, chưa tạo migration)

- `Dashboard summary`: `2,53 ms` thực thi (9,04 ms gồm plan); `participants` mặc định: `4,25 ms`; `participants` có lọc+cảnh báo: `3,81 ms`; `events`: `7,84 ms`; `AttemptSessionDao.pending`: `0,86 ms`.
- **Đề xuất 4 index cho quy mô dữ liệu lịch sử lớn (>100.000 dòng, chờ phê duyệt trước khi viết migration V12):**
  1. `CREATE INDEX ix_attempt_sessions_open ON attempt_sessions (closed_at, close_reason, last_seen_at)` — tránh `PRIMARY` index scan ở `AttemptSessionDao.pending` khi bảng có nhiều phiên đã đóng.
  2. `CREATE INDEX ix_proctoring_events_attempt_time_id ON proctoring_events (attempt_id, server_received_at DESC, id DESC)` — loại bỏ `Using filesort` ở subquery sự kiện mới nhất của `participants.sql`.
  3. `CREATE INDEX ix_violation_reviews_event_attempt_time ON violation_reviews (related_event_id, attempt_id, reviewed_at DESC, id DESC)` — loại bỏ `Using filesort` ở subquery `reviewStatus` của `events.sql`.
  4. `CREATE INDEX ix_exam_attempts_exam_status ON exam_attempts (exam_id, status, id)` — tăng tốc truy vấn Dashboard và bộ quét hết hạn trên bảng `exam_attempts` lớn.

### 4. Nghiệm thu Bảo mật, HTTPS/WSS và Hồi quy toàn hệ thống

**7F.4 — COMPLETED, 29/11/2026.** Build cuối `.\mvnw.cmd -o clean package` PASS (`111` file Java, release 21). Toàn bộ 4 bộ kiểm thử trên chính bản WAR cuối cùng đều kết thúc với **exit code 0**:

| Hạng mục | Log / Runner | Kết quả |
| --- | --- | --- |
| Tải 30 / 50 / 100 SV (đa phòng & đơn phòng) + `EXPLAIN` + Heartbeat Lag | `scripts/verify-7f4.ps1 -Label final` (`target/7f4-final.log`) | **PASS.** 0 lỗi `5xx`/`429`, 0 `close1013`, 100% toàn vẹn MySQL (0 mất lượt, 0 cảnh báo trùng, 0 lệch điểm, 0 rò rỉ chéo đề). |
| Bảo mật 10/10 (Origin, `X-Forwarded-*` spoofing, query param, Auth/RBAC/IDOR, CSRF 7 mutation, SQLi/XSS/413, WS malformed/duplicate key/>1KiB/binary `1003`/flood 60/phút, giới hạn 8 tab/GV, rollback 0 WS hint, replay race, login 429, logout đóng WS, quét log/response không lộ secret) | `Verify7F4.java` (`target/7f4-final.log`) | **PASS 10/10.** |
| HTTPS/WSS qua reverse proxy TLS cục bộ (`https://127.0.0.1:18443` → Tomcat `18086`) + Edge thật | `scripts/verify-7f4-https.mjs` (`target/7f4-final.log`) | **PASS.** Từ chối Origin giả `403` dù có `X-Forwarded-Host`; Edge tự chọn `wss://127.0.0.1:18443/...` và vào trạng thái `Real-time đang hoạt động`. |
| Hồi quy toàn hệ thống (7A–7E.5, UX.1, 7F.1–7F.3C, `saturate`, `revocation wins`, webapp reload, Tomcat restart, 10/10 Edge 390/1280) | `scripts/verify-enforcement.ps1` (`target/7f4-reg-full.log`) | **PASS.** `heartbeat-timeout` giảm từ `18.396 ms` → `2.317 ms`; `Dashboard REST` `5–8 ms`; `WS max latency` `20–161 ms`. |
| Hồi quy UX.1–UX.5 và 6 suite backend tài khoản/danh mục | `-ExamUiOnly` (`target/7f4-final-ui.log`), `-CatalogRegression` (`target/7f4-final-catalog.log`) | **PASS.** |
| **NOT RUN / Giới hạn** | — | Triển khai đa node Tomcat (WS registry nằm trong 1 JVM), soak test nhiều giờ >500 SV, mạng vật lý mất gói/độ trễ WAN, Nginx/Apache TLS production thật (đã kiểm thử qua Node TLS proxy cục bộ), và kiểm thử trên `online_exam_dev`. |


## 7D.1 · Webcam cục bộ (29/11/2026)

Đã triển khai ba chế độ theo đề nháp, lưu tại chỗ qua UX.1 và cố định khi công bố. Snapshot cũ mặc định OFF. Preflight chờ khung hình video thực nhận trước khi bật nút bắt đầu ở chế độ REQUIRED. Trang làm bài sử dụng cùng module, tách riêng tài nguyên camera khỏi xử lý bài thi. Thiết kế, giới hạn của xác nhận phía client và cách chạy bộ test nằm ở [hợp đồng webcam](webcam-proctoring-contract.md).

Các file triển khai gồm ExamServlet, ExamService, ExamDao, AttemptServlet, AttemptService, AttemptDao, exam/detail.jsp, attempt/start.jsp, attempt/take.jsp, attempt/webcam.jspf và assets/js/webcam.js. Kịch bản nghiệm thu chuyên biệt nằm trong scripts/VerifyAttempts.java và scripts/verify-attempt-browser.mjs.

| Kiểm tra | Kết quả |
| --- | --- |
| Maven clean package, đóng gói lại sau khi bảo vệ việc khôi phục stream bất đồng bộ | PASS |
| Edge + Tomcat + MySQL cô lập, chuyển OFF → OPTIONAL → REQUIRED qua AJAX và công bố; đọc lại snapshot, từ chối cấp lượt mới thiếu xác nhận, snapshot cũ không render module | PASS |
| Edge với camera giả: từ chối/cấp quyền, nhận khung hình, vào bài, reload, track ended, thử lại, giải phóng track trước khi nộp, 390/1280 px | PASS |
| Lỗi thiếu thiết bị và camera bận bằng DOMException mô phỏng | PASS |
| Camera giả trên loopback HTTP với ứng dụng thật và HTTPS với module độc lập, chứng thư thử nghiệm | PASS |
| Hồi quy autosave, heartbeat, fullscreen, cảnh báo, forced submission, Dashboard WebSocket, khởi động lại Tomcat và responsive | PASS |
| Camera vật lý, webcam trên thiết bị di động thật, toàn bộ ứng dụng sau reverse proxy HTTPS production | NOT RUN |
| Quan sát trực tiếp track của một camera đang mở đúng thời điểm hết giờ hoặc forced submission | NOT RUN; bộ hồi quy đã kiểm tra các luồng kết thúc độc lập |

Log trong target/webcam-device.log và target/webcam-regression.log. 7D.2 mới có đề xuất Face Detector chạy tại trình duyệt và nguyên tắc đếm thời gian bất thường; chưa tải mô hình hoặc lưu bằng chứng.

## 7D.2 — Phát hiện số khuôn mặt tại trình duyệt (2026-11-29)

Đã nghiệm thu tự động trên Edge, Tomcat và MySQL cô lập. Giảng viên có thể lưu riêng hai quy tắc trên đề nháp bằng AJAX. Ngưỡng mặc định là 5 giây cho NO_FACE và 3 giây cho MULTIPLE_FACES, giới hạn phía server là 1–120 giây. Snapshot cũ mặc định tắt cả hai quy tắc.

Các thay đổi nằm ở ExamServlet, ExamService, ExamDao, AttemptService, AttemptDao, exam/detail.jsp, attempt/take.jsp, attempt/webcam.jspf, webcam.js, face-monitor.js, face-worker.js và assets/vendor/mediapipe/. Bộ thử gồm scripts/VerifyAttempts.java, scripts/verify-attempt-browser.mjs và scripts/fixtures/astronaut.png. Phiên bản, nguồn tài nguyên, hợp đồng sự kiện và hướng dẫn chạy nằm trong [hợp đồng webcam](webcam-proctoring-contract.md).

| Hạng mục | Kết quả thực tế |
|---|---|
| Maven clean package và đóng gói lại WAR sau điều chỉnh tương thích | PASS |
| Ba chế độ webcam, lưu AJAX, kiểm tra ngưỡng, công bố, snapshot cũ, OFF và OPTIONAL chưa bật camera | PASS trên Tomcat/MySQL cô lập |
| Model thật trên Edge, lần lượt ảnh trống, một mặt, hai mặt, ảnh tối và che một phần | PASS cho ba ca đếm chuẩn. Hai biến thể cuối đều trả về 1 trên ảnh mẫu NASA |
| Ngưỡng liên tục, chống phát lặp và trở lại bình thường | PASS bằng chuỗi số đếm và thời điểm giả lập |
| Reload, gián đoạn, thử lại, tải model thất bại, giải phóng khi chuyển sang nộp bài, responsive 390/1280 | PASS trên Edge với camera giả lập |
| Hết giờ và forced submission | PASS kiểm tra giải phóng bằng sự kiện vòng đời giả lập. Bộ hồi quy độc lập kiểm tra nghiệp vụ kết thúc lượt |
| Autosave, heartbeat, anti-cheat, Dashboard WebSocket và khởi động lại Tomcat | PASS bộ hồi quy. Autosave khi AI đang chạy mất 142 ms trong lần đo |
| Camera qua HTTPS | PASS cho preview trong fixture TLS cục bộ. Chạy toàn bộ bài thi qua HTTPS và dùng camera vật lý: NOT RUN |

Trên 22 khung hình camera giả lập, tốc độ quan sát 3,63 FPS và thời gian suy luận trung bình 13,5 ms. Nhóm tiến trình Edge thử nghiệm dùng 756,9 MiB bộ nhớ private và CPU tương đương 75% một lõi. Số liệu bao gồm trình duyệt cùng bộ dựng hình phần mềm. Độ trễ riêng của năm khung hình ảnh mẫu lần lượt là 11, 17, 5, 6 và 7 ms. Chưa đo đối chứng khi tắt AI hoặc đánh giá độ chính xác trên người dùng thực tế.

Nhật ký cục bộ: target/face-device.log và target/face-regression.log. Phạm vi kết thúc tại tín hiệu DOM cục bộ của 7D.2.

## 7D.3 · Sự kiện webcam, Dashboard và xem xét

Ngày 29/11/2026. Endpoint hiện có tiếp nhận tín hiệu webcam theo snapshot. Dashboard đọc trạng thái gần nhất, thời điểm báo cáo và tổng số sự kiện AI của từng lượt qua REST sau thông báo WebSocket post-commit. Giảng viên có thể xem lịch sử và bác bỏ nghi vấn bằng FALSE_POSITIVE. Tín hiệu AI có nguồn BROWSER và mức INFO. Phần lưu ảnh chờ phê duyệt kho lưu trữ, giới hạn ảnh và chính sách xóa theo đề xuất trong hợp đồng webcam.

Thành phần thay đổi gồm ProctoringService, ProctoringEventDao, dashboard/participants.sql, proctoring-dashboard.js, browser-proctoring.js, webcam.js, face-monitor.js, webcam.jspf, events.jsp. Các kịch bản ở VerifyAttempts.java, verify-attempt-browser.mjs và verify-dashboard-realtime.mjs. Chi tiết API và quyền riêng tư ghi trong [hợp đồng webcam](webcam-proctoring-contract.md) và [hợp đồng Dashboard](dashboard-websocket-contract.md).

- PASS Maven clean package và package lại WAR. UX.1–UX.5 và hồi quy danh mục kết thúc với mã 0.
- PASS các ca intake, idempotency, quota, ownership, rollback, heartbeat, autosave, điểm và cưỡng chế. PASS Dashboard Edge live và bảo toàn bộ lọc. Trong lần chạy full, bước đồng bộ test khi Tomcat reload đã hết thời gian chờ. Đã tăng thời gian chờ marker dành riêng cho reload.
- PASS 7F.4 theo các kết quả integrity 30/50/100 sinh viên, kiểm tra bảo mật và HTTPS/WSS loopback. Với 100 sinh viên, 5 dashboard trong cùng đề, REST participants p50/p95 là 1288/3689 ms trong lần đo này.
- NOT RUN camera vật lý. NOT RUN upload, tải và xóa ảnh vì đang chờ quyết định lưu trữ. Số đo tải trên là số đo dashboard tổng thể.
- PASS bộ webcam chuyên biệt chạy riêng trên Edge, Tomcat thật và MySQL scratch (target/7d3-isolated.log, exit 0). Kiểm tra báo cáo sai policy, UUID trùng, hai mã AI được lưu, không sinh cảnh báo, từ chối sau khi đóng lượt và dashboard cập nhật bảng cùng số đếm không điều hướng. Ca kiểm tra vận chuyển hai mã dùng DOM event mô phỏng; detector MediaPipe thật được kiểm tra riêng trên ảnh có nhãn, kết quả 0/1/2 mặt và 1/1 trên hai biến thể tối/che một phần. Camera giả lập đạt 3,69 FPS, trung bình 64,8 ms/suy luận trên 32 khung hình, autosave 210 ms. Preview, reload, thu hồi stream/worker và giao diện 390/1280 đạt. Hai lần chạy trước đó từng gặp camera thử ngắt và HTTP 503 khi đăng nhập trong lúc chạy tải.
- PASS lần chạy lại toàn bộ hồi quy với marker mới (target/7d3-full-final.log, exit 0). Edge xử lý đăng xuất và reload webapp, Tomcat khởi động lại giữ trạng thái và điểm; các màn hình kiểm tra đạt ở 390/1280 px. Phần sự kiện, review và dashboard đã nghiệm thu. Ảnh bằng chứng tiếp tục chờ phê duyệt.

## 7D.3B · Tối ưu hiệu năng Dashboard & Lưu ảnh bằng chứng (29–30/11/2026)

Tiếp quản phần triển khai đang dở của Codex trên nhánh `feature/exam-proctoring` (giữ nguyên toàn bộ nền tảng 7D.3 và phần khung 7D.3B của Codex gồm `EvidenceServlet`, `EvidenceDao`, `EvidenceService`, opt-in `$.webcam.photo`, `browser-proctoring.js`, `webcam.jspf`, `exam/detail.jsp`, `review-detail.jsp`), tiếp tục điều tra nguyên nhân gốc rễ độ trễ Dashboard ở mức 100 sinh viên và hoàn thiện các điểm còn thiếu của lưu ảnh bằng chứng. Không sửa `.env`, không sửa hoặc tạo mới migration (`V1`–`V11`), không ghi lên `online_exam_dev`.

### 1. Điều tra nguyên nhân gốc rễ độ trễ Dashboard (bằng profiling `jstack`, `PROCESSLIST`, `GLOBAL STATUS`, `EXPLAIN ANALYZE` và `PhysicalDisk`)

- **Kết luận về webcam:** Truy vấn webcam **không phải** nguyên nhân chính gây p95 `3.202–4.201 ms` ở bài 7F.4. Trên đề thi 7F.4 (`webcam.mode=OFF`), `camera_rows` đã bị MySQL ngắn mạch `Impossible WHERE` (`0,036 ms`); ngay cả khi bật `webcam.mode=REQUIRED` với 1.500 sự kiện cho 100 SV, nhánh webcam cũ chỉ chiếm `8,44 ms` (và đã được tối ưu xuống `0,75 ms` trong `EXPLAIN ANALYZE`).
- **4 nguyên nhân thực sự được chứng minh bằng số liệu:**
  1. **Quá tải concurrency vào MySQL + `AttemptDao.allOptions` 9 bảng:** cấu hình pool mặc định `48 Write / 32 Read` đẩy `Threads_running` lên `50–54` trên máy 12 luồng, gây nghẽn mutex InnoDB (`Innodb_row_lock_time = 20,9 giây`), đồng thời `21–31` luồng bị kẹt ở trạng thái `statistics` của optimizer do `AttemptDao.allOptions` join 9 bảng không `STRAIGHT_JOIN` (có cả bảng `questions` không dùng). Ngoài ra `AuthenticationService.current` mở giao dịch ghi + `FOR UPDATE` trên mọi yêu cầu sinh viên dù `touch` đã debounce 10 giây, `AttemptService.paper` giữ Write Pool + `FOR UPDATE` dù chỉ đọc, và `AttemptService.save` tải toàn bộ 20–50 câu của lượt chỉ để lọc 1 câu.
  2. **Nghẽn monitor lock & bão `revalidate()` trên `DashboardSocket`:** `jstack` ghi nhận `6/8` luồng `delivery` cùng luồng `health` bị `BLOCKED` trên `synchronized DashboardSocket` khi hàng trăm sự kiện `ATTEMPT_STARTED`/`PROCTORING_EVENT_CREATED`/`ATTEMPT_SUBMITTED` gọi `deliver()` riêng lẻ tạo ~2.000 truy vấn `dao.authorized()` trực tiếp lên Read Pool.
  3. **Kế hoạch SQL Dashboard chưa tối ưu:** `events.sql` chạy subquery `violation_reviews` trên toàn bộ 1.500 dòng trước `LIMIT 21` (`137 ms`); `base.sql` tính `ROW_NUMBER() priority` ngay cả cho `participants`/`events` không dùng và chạy `LEFT JOIN login_sessions` cả cho phiên đã đóng; `participants.sql` dùng 3 window function tạo 3 bảng tạm cho `camera_rows` và lặp subquery `ev` 63 lần cho 21 dòng; `ConnectionFactory` gửi thêm các lệnh `SET TRANSACTION`/`SELECT @@transaction_isolation` ở mỗi vòng mượn/trả.
  4. **Yếu tố phần cứng cục bộ trên Windows:** đo `PhysicalDisk` xác nhận ổ NVMe QLC (`SOLIDIGM SSDPFINW512GZL`, còn ~15,8 GB trống) khi đầy SLC cache dưới `innodb_flush_log_at_trx_commit=1` bị tăng độ trễ ghi từ `0,08–0,20 ms` lên `30–46 ms` mỗi lần `FlushFileBuffers()`, làm tăng độ trễ toàn cục trong các lượt chạy liên tiếp kéo dài.

### 2. Tối ưu đã triển khai & Hoàn thiện lưu ảnh bằng chứng 7D.3B

- **Hiệu năng Dashboard & tải 100 SV:** tối ưu `ConnectionFactory` (Write Pool mặc định `16–24` theo lõi, Read Pool `12–24`, cache trạng thái `readOnly`/`isolation`/`autoCommit`), `AuthenticationService.current` + `AuthDao.activeShared` (`FOR SHARE` trên Read Pool, chỉ mở Write transaction khi `touch` quá 10 giây — vẫn bảo toàn tuần tự hóa thu hồi phiên trả `302`), `AttemptDao` (`allOptions` dùng `STRAIGHT_JOIN` bỏ `questions`, thêm `question()` 1 dòng cho `save()` và `readDetail()`/`windows(..., false)` cho `paper()` trên Read Pool), `dashboard/*.sql` (`base.sql`, `summary.sql`, `participants.sql`, `events.sql`), `DashboardService` (in-flight single-flight theo `(owner, view, query)`, không cache sau khi hoàn tất), `DashboardSockets` (flush `100 ms`, tách `pendingDistinct` không gộp sự kiện proctoring nhưng dùng chung 1 `revalidate()`/`deliverBatch`, chu kỳ `health` 5 giây).
- **Hoàn thiện 7D.3B Evidence Storage (kế thừa và bổ sung trên code của Codex):**
  - `EvidenceServlet.java`: hỗ trợ biến môi trường `ONLINE_EXAM_EVIDENCE_DIR` (chặn tuyệt đối thư mục nằm trong webroot, mặc định `<catalina.base>/private/online-exam-evidence`), dùng `ConnectionFactory.lazyFromEnvironment()` để tách Read/Write Pool, bổ sung `Content-Disposition: inline` cùng `Cache-Control: private, no-store` và `X-Content-Type-Options: nosniff`.
  - `EvidenceService.java`: bổ sung kiểm tra path containment chuẩn hóa trong `file()`, **xóa ngay tệp vừa ghi khi giao dịch DB lỗi/rollback** (0 tệp mồ côi tức thì), chuyển `read()` sang Read Pool (`activeReadOnly`), và xử lý `sweep()` **độc lập theo từng bản ghi hết hạn** (chỉ ghi `deleted_at` sau khi xóa tệp thành công; lỗi I/O tạm thời giữ `deleted_at IS NULL` để retry ở nhịp sau mà không hủy công việc của các bản ghi khác).
  - `scripts/VerifyAttempts.java`: bổ sung kiểm tra 0 tệp mồ côi ngay sau trigger rollback `503`, kiểm tra header bảo mật `GET /teacher/proctoring/evidence`, kiểm tra giao diện `review-detail.jsp` hiển thị liên kết `Xem ảnh` và trạng thái `Đã hết hạn`, và mô phỏng lỗi xóa tệp tạm thời (`dos:readonly`) xác minh `deleted_at IS NULL` trước khi retry thành công.

### 3. So sánh hiệu năng Trước / Sau (7F.4 trên MySQL 9.6 cô lập, Tomcat 10.1.61)

| Chỉ số (`EXPLAIN ANALYZE` 100 SV, 1.500 sự kiện) | Trước tối ưu (bàn giao) | Sau tối ưu (WAR cuối) | Cải thiện |
| --- | ---: | ---: | --- |
| `participants.sql` (webcam OFF) | `33,5 ms` | **`7,1 ms`** (`3,92 ms` trên tập 7F.4) | **4,7×** |
| `participants.sql` (webcam REQUIRED, 1.500 events) | `35,0 ms` (`camera_rows: 8,44 ms`) | **`5,79 ms`** (`camera_counts: 0,75 ms`) | **6,0×** (nhánh webcam **11,3×**) |
| `summary.sql` (100 SV) | `18,9 ms` | **`2,42 ms`** | **7,8×** |
| `events.sql` (100 SV, 1.500 events) | `137,0 ms` | **`7,32 ms`** (`2,76 ms` trên tập 7F.4) | **18,7×** |

| Mức tải 7F.4 | Chỉ số chính | Trước tối ưu (`7d3b-before` / `after` / `diag-handoff`) | Sau tối ưu — không nghẽn SSD (`target/7d3b-7f4-final.log`) | Sau tối ưu — có áp lực SSD QLC (`target/7d3b-7f4-verified.log`) |
| --- | --- | ---: | ---: | ---: |
| **30 SV + 1 GV** | `dash_participants` p95 / lỗi | `1.739 / 2.137 / 155 ms` · 0 lỗi | **`69 ms`** · 0 lỗi | **`66 ms`** · 0 lỗi |
| **50 SV + 3 GV** | `dash_participants` p95 / throughput | `4.467 / 1.530 / 38 ms` | **`25 ms`** · `153,8 req/s` | **`38 ms`** · `148,5 req/s` |
| **100 SV + 5 GV (5 phòng)** | `dash_participants` p95 / throughput | `3.252 / 2.284 / 1.536 ms` (`59–82 req/s`) | **`20 ms`** · **`257,7 req/s`** | **`249 ms`** (p50 `37 ms`) · `187,8 req/s` |
| **100 SV + 5 WS (1 phòng)** | `dash_participants` p50 / p95 | `596/4.201` → `440/3.202` → `1.325/3.675 ms` | **`12 / 20 ms`** (**-99,5%**) | **`205 / 931 ms`** (**-75%**) |
| | `dash_summary` / `dash_events` p95 | `1.966–2.376` / `2.322–3.093 ms` | **`15 / 16 ms`** | **`414 / 814 ms`** |
| | `ws_delivery` p95 / `dash_e2e` p95 | `426–782` / `6.216–13.168 ms` | **`97 / 746 ms`** | **`246 / 1.518 ms`** |
| | Throughput / Lỗi (`5xx`/`429`/`1013`) | `54–69 req/s` · `0/0/0` | **`270,0 req/s` · `0/0/0`** | **`112,3 req/s` · `0/0/0`** |
| **Heartbeat Timeout Lag** | Trung vị DB / WS sau mốc 90 giây | `517–563 / 563–593 ms` | **`471 / 557 ms`** | **`500 / 500 ms`** |

### 4. Kết quả nghiệm thu 7D.3B trên bản WAR cuối (`target/online-exam.war`)

**7D.3B — COMPLETED (30/11/2026).** Toàn bộ build và 5 bộ kiểm thử trên bản WAR cuối đều kết thúc với **exit code 0**:

- **Build & cú pháp:** `.\mvnw.cmd -o clean package` (`BUILD SUCCESS`, 114 lớp, Java release 21), `node --check` PASS toàn bộ `assets/js/*.js`.
- **Webcam & Lưu ảnh bằng chứng 7D.1–7D.3B (`target/7d3b-evidence-verified.log`, exit 0):** PASS opt-in mặc định tắt, bật/đóng băng snapshot, thông báo sinh viên, MediaPipe detector thật trên Edge (`0/1/2/1/1`, autosave `131 ms`, `3,70 FPS`, trung bình `10,28 ms`/khung), upload JPEG thật từ Edge, từ chối khi tắt opt-in (`409`), CSRF sai (`403`), không phải JPEG (`400`), quá 200 KiB (`413`), rollback 0 file mồ côi giữ nguyên sự kiện (`503`), 1 ảnh/phút đồng thời (`204`/`429`), retry cùng UUID (`204`), đọc ảnh riêng tư + header bảo mật (`200`/`no-store`/`nosniff`), IDOR/student (`403`/`404`), `review-detail.jsp` (`Xem ảnh` / `Đã hết hạn`), hết hạn 7 ngày + retry khi lỗi xóa (`dos:readonly`) + dọn tệp mồ côi, hạn mức 30 ảnh trọn lượt (`429`), path traversal (`400`) và bền vững ảnh qua khởi động lại Tomcat.
- **Tải, bảo mật và HTTPS/WSS 7F.4 (`target/7d3b-7f4-final.log`, `target/7d3b-7f4-verified.log`, exit 0):** PASS toàn vẹn dữ liệu 30/50/100 SV, 10/10 kiểm tra bảo mật (4.1–4.10) và reverse proxy HTTPS/WSS trên Edge.
- **Hồi quy UX.1–UX.5 (`target/7d3b-ux-verified.log`, exit 0):** PASS toàn bộ.
- **Hồi quy danh mục & vai trò (`target/7d3b-catalog-verified.log`, exit 0):** PASS 6/6 suite.
- **Hồi quy toàn hệ thống (`target/7d3b-full-final.log`, exit 0):** PASS 7A–7E.5, UX.1, 7E.3, Real-time Dashboard 7F.1–7F.3C (bao gồm `ownership-revoked` và `revocation wins pending enforcement`), WebSocket reload/logout, Tomcat restart và 10/10 bố cục Edge 390/1280 px.
- **NOT RUN / Giới hạn:** chưa kiểm thử trên camera vật lý thật (dùng fake video device của Edge), chưa chạy trực tiếp trên `online_exam_dev` hay triển khai Linux/Nginx thật, và chưa tạo migration mới (đề xuất duy nhất chờ duyệt nếu cần ở giai đoạn sau là `UNIQUE(event_id)` trên `proctoring_evidence`). Phạm vi dừng tại 7D.3B, chưa chuyển sang 7D.4 hay 7G.

## 7D.4 · Webcam Validation — PARTIAL

[Biên bản kiểm thử webcam](webcam-validation-7d4.md) ghi kết quả Edge với MediaPipe thật, tải JPEG đồng thời và giới hạn của mẫu thử. Dashboard vượt mục tiêu p95 khi 100 sinh viên cùng đề. Kiểm thử camera vật lý còn chờ thực hiện.

### Kiểm tra lại hiệu năng trên WAR cuối

**PARTIAL.** Đã tách xử lý JPEG và đồng bộ file khỏi khoảng giữ khóa JDBC trong EvidenceService. Kiểm tra lại quyền, lượt, event và quota trước khi commit metadata. Các tải OFF, chỉ event và event + JPEG dùng MySQL cô lập và pool mặc định; thử pool 48 không cải thiện ổn định. Tại 100 sinh viên cùng đề, hai lượt JPEG trên WAR cuối đạt participants p95 46–47 ms, nhưng lượt đối chứng lặp lại lên 2882 ms, E2E 8484 ms và autosave 1001 ms. Tính toàn vẹn dữ liệu và mục tiêu độ trễ được nghiệm thu riêng. Camera vật lý chờ người dùng kiểm tra. Xem [bảng đo và giới hạn suy luận](webcam-validation-7d4.md).

WAR E957 trước vòng ổn định đã PASS Maven, webcam, catalog và full regression. Hai lần chạy suite UX riêng từng timeout ở UX.2.

**Nghiệm thu cuối 7D.4 — PARTIAL.** WAR A48C đã PASS build, UX.1–UX.5 trên Edge, upload/cleanup, thu hồi phiên và hết hạn giữa hai transaction, giữ ảnh qua restart. Đã sửa race giữa bộ quét file tạm quá một giờ và transaction công bố metadata. Bốn lượt tải mới–cũ–cũ–mới đều PASS toàn vẹn ở cả bốn tầng. WAR mới vẫn FAIL mục tiêu độ trễ với 100 sinh viên cùng đề: participants p95 1370 và 1040 ms, E2E 3290 và 2250 ms. Chưa quy được nguyên nhân gốc cho hạ tầng. Camera vật lý NOT RUN, chờ người dùng nghiệm thu. [Biên bản và đường dẫn log](webcam-validation-7d4.md)

## 7D.5A · WebRTC theo yêu cầu

Đã triển khai policy live trên đề DRAFT, thông báo trước thi, viewer từng sinh viên trên Dashboard và signaling Jakarta WebSocket riêng. Tối đa bốn cặp đang xem cho mỗi giảng viên trong một JVM. Sinh viên chia sẻ clone của track video hiện có và thấy chỉ báo khi giảng viên xem. Server tự kiểm tra lại cặp đang ghép và giải phóng slot sau khi kết thúc lượt, mất quyền hoặc mất liên lạc.

**PASS trên loopback HTTPS/WSS** với hai profile Edge, media thật từ camera giả 320×240 ở 8 FPS, hai lần bắt đầu xem sau 4213/2407 ms. Đã xác nhận start/stop/reconnect, một lần mở camera, giới hạn slot, role/ownership/session, timeout, AI và JPEG, autosave, heartbeat và submit. Camera vật lý và tồn đọng độ trễ 7D.4 chờ 7G; 7D.4 vẫn PARTIAL. TURN/WAN và bốn video thật cùng lúc chưa chạy. [Contract, file thay đổi, số đo và giới hạn nghiệm thu](webrtc-live-contract.md)

Hồi quy Dashboard và lượt thi trên WAR cuối cũng PASS, gồm cập nhật qua WS, logout/reload, điểm sau restart và 10/10 bố cục Edge. Bằng chứng tại `target/7d5a-dashboard-regression.log`.

## 7D.5B · Multi-Camera Dashboard (30/11/2026)

Tiếp quản nền tảng 7D.5A đã PASS trên nhánh `feature/exam-proctoring` (HEAD đầu kỳ `3da766f`), hoàn thiện giao diện giảng viên giám sát nhiều camera sinh viên trực tiếp mà không viết lại giao thức signaling hay thay đổi chính sách bảo mật/quyền riêng tư. Trạng thái **7D.4 giữ nguyên `PARTIAL`**.

### 1. Thay đổi triển khai

- **Backend REST & CloseReason (`DashboardQuery.java`, `DashboardServlet.java`, `DashboardDao.java`, `dashboard/summary.sql`, `dashboard/participants-camera.sql`, `LiveCameraSocket.java`):**
  - Bổ sung `liveCameraEnabled`, `webcamMode` và `readyCameraCount` vào JSON `summary.sql` (ngắn mạch khi đề tắt webcam, không tăng số truy vấn JDBC).
  - Bổ sung tham số lọc `camera` (`READY`, `AI_ALERT`, `ISSUE`) và `sort=ai` (`faceEventCount DESC, latestFaceAt DESC`) cho `participants` thông qua `participants-camera.sql` (giữ nguyên `participants.sql` cho các truy vấn mặc định và giữ chặn `400` với tham số không hợp lệ).
  - Bổ sung mã lý do đóng phiên (`CAMERA_UNAVAILABLE`, `QUOTA_EXCEEDED`, `STREAM_BUSY`, `UNAUTHORIZED`) trên `CloseReason` của `LiveCameraSocket` mà không thay đổi bất kỳ thông điệp signaling hay quy tắc phân quyền nào.
- **Giao diện & Quản lý đa luồng WebRTC (`proctoring/dashboard.jsp`, `assets/css/proctoring-dashboard.css`, `assets/js/live-camera.js`, `assets/js/proctoring-dashboard.js`):**
  - Bổ sung thanh tab `Tổng quan & Lượt thi` / `Camera trực tiếp` đồng bộ hệ màu Fluent 2 / Indigo (`#5B5FC7`), bộ đếm **Camera sẵn sàng** và **Đang xem trực tiếp (`X / 4`)**, nút `Dừng tất cả`, thanh tìm kiếm/lọc/ưu tiên bất thường AI và phân trang `8 / 12 / 24` ô/trang.
  - Mở rộng chiều viewer phía giảng viên trong `live-camera.js` (`window.liveCamera`, giữ nguyên 100% logic chia sẻ/chỉ báo phía sinh viên) hỗ trợ tối đa **4 luồng WebRTC đồng thời**, hiển thị đầy đủ 6 trạng thái (`Chưa xem`, `Đang kết nối`, `Đang xem`, `Mất kết nối`, `Camera không khả dụng`, `Lỗi`), thao tác `Xem camera` / `Dừng xem` / `Xem lại` và khung **Phóng lớn (`#camera-spotlight`)** gắn chung `MediaStream` hiện có (`0` peer mới).
  - Triển khai đối chiếu DOM theo khóa tại chỗ (`cameraCards`) khi nhận invalidation từ Dashboard WebSocket: cập nhật tức thì số bất thường AI, trạng thái thi/kết nối/camera mà không ngắt video đang xem hợp lệ, không reset bộ lọc, focus hay vị trí cuộn; tự giải phóng luồng khi dừng xem, đổi trang, rời tab Camera, đổi đề, lượt thi kết thúc hoặc mất phiên/quyền.

### 2. Nghiệm thu 7D.5B (`target/online-exam.war`, SHA-256 `CB87DF94F389B9655CE43C14385D39ADD2C13412837C0B45809A9EF91CA39104`)

| Hạng mục kiểm thử | Log / Bằng chứng | Kết quả |
| --- | --- | --- |
| Build offline & kiểm tra cú pháp JS | `.\mvnw.cmd -o package`, `node --check` | **PASS** (Java release 21, `BUILD SUCCESS`, 0 lỗi cú pháp). |
| 4 luồng WebRTC thật đồng thời & từ chối luồng thứ 5 | `scripts/verify-multicamera-7d5b.mjs`, `target/verify-7d5b-live.log` | **PASS** (5 sinh viên mở camera giả qua HTTPS/WSS `18445`; 4 luồng giải mã video thật đồng thời với `0` audio track và hiện thông báo quan sát đúng 4 sinh viên; luồng thứ 5 bị khóa/từ chối `Lỗi`, dừng 1 luồng giải phóng slot cho sinh viên thứ 5 xem thành công). |
| Tìm kiếm, lọc, phân trang, ưu tiên AI & phóng lớn không tạo peer mới | `scripts/verify-multicamera-7d5b.mjs`, `VerifyAttempts.java` | **PASS** (`sort=ai` xếp `MC003` 2 AI → `MC005` 1 AI lên đầu; lọc `q`, `AI_ALERT`, phân trang `8` ô/trang; phóng lớn chia sẻ đúng `MediaStream` với `0` `RTCPeerConnection`/socket mới). |
| Partial DOM Update khi đang xem, thu hồi luồng & tương thích AI/Evidence/thi | `scripts/verify-multicamera-7d5b.mjs`, `target/verify-7d5b-live.log` | **PASS** (sinh viên đang phát live thực hiện autosave, heartbeat, sự kiện `NO_FACE` và upload JPEG Evidence `204` → thẻ cập nhật `1 sự kiện AI` tại chỗ, giữ nguyên 4 phần tử `<video>` đang chạy và focus ô tìm kiếm; ngắt kết nối báo `Mất kết nối` + `Xem lại`; đổi trang, rời tab, đổi đề giải phóng về `0 / 4`). |
| Responsive Edge 390 / 1280 px & ảnh chụp giao diện | `target/screenshots-7d5b/*.png` | **PASS** (`0` tràn ngang ở cả `390×844` và `1280×900`). |
| Hồi quy 7D.1–7D.5A, 7A–7E.5, UX.1 và Real-time Dashboard 7F.1–7F.3C | `target/verify-7d5b-webcam-reg.log`, `target/verify-7d5b-full-reg.log` | **PASS** (exit 0 toàn bộ: MediaPipe AI, Evidence qua restart Tomcat, RBAC/quota/timeout signaling, Dashboard WS reload/logout, chấm điểm qua restart và 10/10 bố cục 390/1280 px). |
| Môi trường ngoài phạm vi local loopback | — | **NOT RUN** camera vật lý thật, mạng WAN/NAT và TURN relay thực tế, triển khai nhiều node Tomcat / SFU (dừng đúng phạm vi 7D.5B; 7D.4 giữ nguyên `PARTIAL`). |

## 7D.5C · Live Proctoring Validation

Build và hồi quy Dashboard/lượt thi PASS. WebRTC loopback HTTPS/WSS phát 1, 2 và 4 video trong 60 giây mỗi mức. Bốn luồng đạt 7,62 FPS và 82–83 Kbps/luồng, mất 0/3408 gói RTP. Năm yêu cầu đồng thời qua hai tab cùng giảng viên cho đúng bốn luồng. Đã kiểm tra media cleanup, quyền, vòng đời và tương thích AI/Evidence/autosave/heartbeat. Camera vật lý, mất đường media độc lập và WAN/NAT/TURN thực tế NOT RUN. 7D.4 giữ PARTIAL. [Số đo, bằng chứng và checklist](webrtc-live-contract.md)

## Exam UI · Focus Mode và Warning Popup (trước 7G.1)

Thêm cửa sổ thi cùng nguồn có tên theo đề, fallback cùng tab khi popup bị chặn, resume theo lượt server và yêu cầu fullscreen từ nút bắt đầu hoặc tiếp tục. Trang trong cửa sổ dùng bố cục tập trung. Warning chính thức dùng một dialog với thông tin claim của server, nút xác nhận và lối quay lại toàn màn hình. Lựa chọn chưa gửi có thể phục hồi trên trình duyệt và cần sinh viên bấm Lưu. [Contract giao diện và cảnh báo](anti-cheat-configuration.md)

Các file chính gồm AttemptServlet và AttemptService cho workspace và route thi. Các JSP attempt/start, workspace, take, confirm, history và exam/header hỗ trợ bố cục. exam-window.js, attempt-focus.css, attempt-warnings.js, browser-proctoring.js, attempt.js, attempt-contact.js và webcam.js nối hành vi của trang với vòng đời hiện có. ProctoringWarningDao, ProctoringWarningServlet và ProctoringService trả dữ liệu popup từ claim. VerifyAttempts.java và verify-attempt-browser.mjs chạy fixture Edge/MySQL cô lập.

| Nghiệm thu | Kết quả |
|---|---|
| Maven offline và Edge trên WAR cuối 54695B1DD7725B84137BDD35CAF4AEF53DA8DD41430F6E371238B11867D66A75 | PASS, exit 0. Popup có tên, kích hoạt hai lần vẫn cùng cửa sổ, Fullscreen API thực trong Edge giữ qua POST/303 và reload trong khung. Modal vừa 390/1280 px, giữ focus, có hiệu ứng và tắt hiệu ứng với reduced motion. |
| Đóng cửa sổ và fallback | PASS. Mô phỏng trình duyệt chặn popup bằng kết quả window.open rỗng. Tab hiện tại mở lại đúng lượt. Đáp án đã lưu còn trên server; lựa chọn mới chưa gửi được khôi phục và có thể lưu lại. |
| Cảnh báo và chấm điểm | PASS. MySQL ghi một lượt, đúng hai sự kiện thoát fullscreen và ba cảnh báo, gồm một lần ẩn trang mô phỏng. Buộc nộp trừ 1 điểm theo snapshot, kết quả 1 điểm; submit thường và timeout đều chấm và chuyển sang lịch sử trong bố cục thi. |
| Hồi quy nền, AI/Evidence và Live Camera | PASS cả ba suite trên WAR trước các chỉnh sửa cuối về phục hồi và chống tín hiệu lúc đóng trang. Bao gồm nhiều phiên, claim/ACK, restart, 10/10 bố cục, Evidence JPEG và bốn luồng WebRTC. Các ca thay đổi cuối chạy lại trên WAR chốt. |
| Trình duyệt/môi trường ngoài fixture | NOT RUN thanh công cụ và popup blocker thật trên desktop có giao diện, phím Esc vật lý, camera thật, trình duyệt ngoài Edge. Việc mở popup, giữ fullscreen và lưu bản nháp tùy khả năng/chính sách trình duyệt. |

Bằng chứng cục bộ gồm target/exam-focus-final.log, target/exam-focus-final-build.log, target/exam-focus-regression-status.txt và bộ ảnh before/after ở target/screenshots-exam-focus. Dừng trước 7G.1.

### Theo dõi cửa sổ cảnh báo và chuẩn hóa múi giờ

Trang thi kiểm tra cảnh báo khi quay lại tab hoặc vừa gửi sự kiện chuyển tab/thoát toàn màn hình được server chấp nhận. Cảnh báo đã tồn tại vẫn giao được qua claim khi lượt còn hoạt động dù mốc legacy thay đổi. Review phân biệt sự kiện nguồn và cảnh báo liên kết. Các mốc giao diện JSP và Dashboard dùng UTC+7, bao gồm cả giờ client và giờ server. Phân công và lọc sự kiện theo giờ nhập trên giao diện chuyển thành UTC tại servlet. Database, deadline và hợp đồng API cũ tiếp tục dùng UTC.

Popup giữ cảnh báo đến thao tác xác nhận. Client gửi ACK sau khi sinh viên bấm nút và giữ modal nếu mạng lỗi. Bộ lọc Ngân hàng và Chủ đề ở Nội dung đề có gợi ý theo nguồn câu hỏi hợp lệ. Tên mẫu seed hiển thị là Chính sách giảng viên; đề chưa chọn mẫu hiển thị Không áp dụng mẫu.

## My Profile & Account UI

Tiếp quản `ProfileServlet`, `AccountProfileService`, `AccountProfileDao`, `AccountProfile`, `AvatarUrls` và phần mở rộng `AuthUser`/`AuthDao`/`AuthenticationService`. Giao diện gồm `profile.jsp`, `account.jsp`, `app-shell-start.jspf`, `app.css`, `ui.js` và `async-form.js`. Các route hồ sơ cùng luồng xác thực hiện có và dùng các cột `users` hiện hành. [Hợp đồng và cách chạy](account-profile-contract.md)

Log bàn giao `target/verify-profile.log` dừng ở lỗi JDBC `Public Key Retrieval is not allowed`. Runner đã tắt TLS và dùng mật khẩu root rỗng, trong khi bộ nạp cấu hình JDBC bỏ qua giá trị rỗng. Sửa `scripts/verify-profile.ps1` để xác minh cổng và datadir, dùng TLS MySQL, cấp tài khoản JDBC riêng cho schema scratch và giữ log Tomcat theo lần chạy. Bổ sung ca kiểm thử trong `scripts/VerifyProfile.java` và `scripts/verify-profile-browser.mjs`. Các lần chạy sử dụng cùng WAR SHA-256 `81A42C0FCCA49A621324B0A5C5B18629F720801D018ADD26CB44FFFC35D33242`.

| Nghiệm thu | Kết quả |
|---|---|
| Build và hồi quy auth | PASS. Maven offline package, `VerifyAuth` cho luồng lỗi, xoay/thu hồi/hết hạn phiên, vai trò và giới hạn đăng nhập. Kiểm tra cú pháp JS của runner, `ui.js` và `async-form.js`. |
| Hồ sơ ba vai trò | PASS. ADMIN, TEACHER, STUDENT vào từ sidebar và topbar, sửa qua AJAX, tải ảnh HTTPS, đồng bộ tên/ảnh với trang tài khoản mà không đăng nhập lại. STUDENT kiểm tra ảnh lỗi và gỡ ảnh về chữ viết tắt. Edge headless 390/1280 CSS px không tràn ngang, kiểm tra menu mobile mở và đóng bằng Escape. |
| Quyền và bảo mật | PASS. Khách chuyển về đăng nhập; POST sai CSRF và truy cập sai vai trò nhận 403. ID ngoài phiên không đổi hồ sơ được xem, POST thêm trường bị từ chối. Tên chứa HTML được escape, Edge chặn inline script theo CSP. URL avatar không hợp lệ bị từ chối, máy chủ ảnh scratch quan sát request từ trình duyệt không kèm Referer. Kiểm tra source xác nhận luồng avatar phía server chỉ kiểm tra cú pháp và lưu URL. |
| Cập nhật đồng thời | PASS. Hai phiên ghi cùng `updated_at` nhận một HTTP 204 và một HTTP 409 trên MySQL. |
| Đăng nhập, đổi mật khẩu và persistence | PASS. Email vẫn là định danh đăng nhập, mã người dùng bị từ chối. Đổi mật khẩu giữ phiên hiện tại và thu hồi phiên còn lại. Khởi động lại Tomcat giữ thông tin đã cập nhật, URL avatar và mật khẩu mới của fixture; mật khẩu cũ của STUDENT bị từ chối. |
| Môi trường ngoài fixture | NOT RUN. DEV, production, thiết bị di động thật, Edge có giao diện và trình duyệt khác. |

`verify-profile.ps1` cuối exit 0. Bằng chứng gồm `target/verify-profile-expanded.log`, `target/profile-final-build.log`, `target/profile-final-auth.log`, `target/profile-final-js.log`, `target/profile-mysql-ed9f45f0/tomcat/logs/stderr.log` và sáu ảnh trong `target/screenshots-profile`. Hai cổng scratch đã đóng sau khi chạy. Dừng sau My Profile & Account UI, trước 7G.1.

## Account Registration, Email Verification & Password Recovery · trước 7G.1

V12 đã được phê duyệt. Ba bảng mới lưu hồ sơ chờ, challenge OTP và quota. Tái sử dụng trạng thái email của `users`, token reset và bản ghi `login_sessions`. ADMIN chỉ tạo STUDENT sau khi xác nhận email và đối soát mã sinh viên/lớp, trong cùng transaction với vai trò, liên kết lớp và audit. Tài khoản cũ ACTIVE có vai trò đăng nhập có thể phục hồi qua hộp thư đã lưu. Reset giữ nguyên `email_verified_at`. [DDL, index, retention và quy trình SMTP](account-registration-contract.md)

`AccountLifecycleServlet`, `AccountLifecycleService` và `AccountLifecycleDao` triển khai MVC. `AccountOtpMail` dùng Angus Mail và hai mẫu MIME tiếng Việt. Các JSP account-lifecycle và admin/registrations, liên kết login/sidebar, `password-visibility.js`, `account-lifecycle.js` và CSS dùng Fluent 2 / Indigo hiện tại. Reset thu hồi session trong transaction và đóng Dashboard/WebRTC signaling sau commit.

Runner `verify-profile.ps1 -AccountLifecycle` phục hồi schema V1–V11 trong MySQL scratch, chạy VerifyProfile trước khi thêm V12, kiểm tra dữ liệu cũ sau restart và dùng SMTP sink loopback cho bộ `VerifyAccountLifecycle` và Edge. `VerifyAccountOtpMail` kiểm tra lớp transport riêng. Các lần chạy trung gian đã phát hiện cú pháp switch expression trong JSP vượt mức Java của Jasper và các lỗi dữ liệu/quyền của fixture rollback. Đã thay cú pháp JSP và sửa fixture trên scratch.

WAR cuối được dựng mới trong `target/account-v12-clean-build/target` với SHA-256 `AFCFF8061E50AFB3F2E2F937817BF462319F5A5BBD2CC7D7FA0FBB7FDD137D9C`. Build này loại bỏ nhiễu `target/classes` do IDE sinh. Runner nhận `-ArtifactDirectory` và dùng WAR cùng thư viện/lớp đã đóng gói của đúng bản build. Hash WAR đã kiểm tra khớp bản Tomcat triển khai.

| Nghiệm thu | Kết quả |
|---|---|
| V12 và hồi quy thích ứng | PASS. V1–V11 có dữ liệu được nâng lên V12. VerifyAuth và My Profile đủ ba vai trò, gồm lưu và đọc sau restart. |
| Đăng ký và ADMIN | PASS. OTP đúng/sai/hết hạn/gửi lại, chỉ một request xác thực đồng thời thành công, hạn 5 sai, quota email, RBAC, CSRF, IDOR, mass assignment, XSS và tham số SQL. Duyệt/từ chối có audit. Chặn trùng email/mã và duyệt đồng thời. Lỗi audit làm rollback việc tạo tài khoản và lớp. |
| Khôi phục mật khẩu và dữ liệu thi | PASS. Phản hồi chung cho tài khoản hợp lệ, không tồn tại, bị khóa hoặc ngừng hoạt động. Kiểm tra SMTP lỗi, quota IP, quyền reset hết hạn, một lần, ràng buộc phiên và rollback. Giữ trạng thái xác minh của tài khoản cũ. Thu hồi mọi phiên cũ, đóng Dashboard WebSocket và cặp signaling khi reset. Lượt thi và hàng đáp án fixture giữ nguyên. |
| Edge và WebRTC | PASS. Edge headless 390/1280 CSS px chạy đăng ký, dán OTP, cooldown, chờ duyệt, ADMIN duyệt và reset rồi đăng nhập lại. Trong ca video thật từ camera giả qua loopback, reset đóng peer nhận, dừng track clone và giữ nguồn camera của sinh viên. |
| SMTP và retention | PASS. Hai mẫu MIME tiếng Việt, từ chối DATA, timeout và STARTTLS bắt buộc trên sink. Dọn challenge, grant và hồ sơ hết hạn trên MySQL scratch, giữ audit. |
| Môi trường vận hành | NOT RUN. Gmail/SMTP thật, DEV, production HTTPS/WSS qua proxy, camera vật lý và thiết bị di động thật. |

Bằng chứng gồm `target/account-v12-build.log`, `target/account-v12-auth.log`, `target/account-v12-smtp.log`, `target/account-v12-verified.log` và 16 ảnh trong `target/screenshots-account-v12`. Lần chạy cuối exit 0. V12 chỉ chạy trên MySQL scratch. 7D.4 giữ PARTIAL. Dừng trước 7G.1.

### Production OTP · 02/12/2026

- Production ghi nhận một POST đăng ký lúc 21:02:41 (UTC+7), sau đó Tomcat ghi lỗi gửi và MySQL đánh dấu challenge `FAILED`. Log cũ không giữ mã SMTP nên không xác định được lỗi cụ thể. Cấu hình SMTP khớp Local và Gmail AUTH đã trả `235 2.7.0`.
- Bổ sung mã tra cứu, trạng thái nghiệp vụ và mã SMTP đã lọc vào log. Trang đăng ký hiển thị lỗi ngay dưới ô email, hướng dẫn kiểm tra thư rác, khôi phục mật khẩu và liên hệ ADMIN. Trạng thái hồ sơ chỉ hiện trong phiên đã xác thực. Thông báo gửi dùng điều kiện chung để bảo vệ thông tin tài khoản.
- PASS build, SMTP sink nhận thư và mô phỏng lỗi DATA/timeout, hồi quy Account Lifecycle và Edge 390/1280. Bằng chứng trong `target/otp-delivery-final-build.log`, `target/otp-delivery-final-lifecycle.log` và `target/screenshots-account-v12`.
- PASS triển khai qua Admission Gate. HTTPS 200, V15, gate mở, backup `/var/backups/online-exam/20261202T142129Z-94669c6120e44aca934fec4844e2766f`. WAR `target/otp-delivery-final/online-exam.war`, SHA-256 `4FF96BA3890B325AF6EDB14A4875D41596DA3C95E5338D9B2DD5C8B6DBA7413B`.
- PASS gửi và nhận trên Gmail thật. Gmail trả `250` sau DATA cho đúng một OTP đăng ký và một OTP quên mật khẩu lúc 21:22:22 (UTC+7). MySQL ghi cả hai `READY`, người dùng xác nhận đã nhận cả hai thư. Ca kiểm thử Production dừng sau bước gửi OTP.

### Account Lifecycle V12 · kích hoạt DEV local

Launcher cũ chỉ chuyển đường dẫn `.env` cho JDBC, còn tính năng tài khoản đọc biến môi trường Tomcat. `.env` chưa có cờ Account Lifecycle. `scripts/run-local.ps1` hiện nạp các biến Account Lifecycle, giữ ưu tiên của biến đã có trong tiến trình và build sạch trong `.local/tomcat-vscode/build`. Task VS Code tiếp tục gọi launcher hiện có. `.env.example` có mẫu Gmail STARTTLS và `.env` vẫn được Git bỏ qua.

`online_exam_dev` đã có V12. Backup `.local/backups/dev-v12-20261130-224916/online_exam_dev.sql` có SHA-256 lưu cạnh dump. Phục hồi thử trên MySQL scratch khớp số dòng của cả 40 bảng và định nghĩa ba bảng V12 khớp DDL trong repo. Không áp lại migration và không chạy seed. Số dòng DEV sau restart và smoke test vẫn khớp baseline backup.

Tomcat local cổng 18080 đã triển khai WAR mới. Login có hai liên kết đúng vị trí và nút mắt có nhãn trợ năng. GET login, register và forgot-password trả 200. POST gửi OTP với placeholder Gmail trả 503 kèm thông báo cấu hình, trước khi ghi hồ sơ hay OTP. Kiểm tra Edge 390/1280 trên DEV có ảnh ở `target/screenshots-account-local-dev`. GET route ADMIN khi chưa đăng nhập chuyển về login. Luồng ADMIN đã đăng nhập PASS trên fixture dùng cùng WAR (`target/account-v12-local-regression-final.log`). Nghiệm thu trực tiếp phía ADMIN đã đăng nhập trên DEV và gửi Gmail thật ở trạng thái NOT RUN.

## Question Media · LOCAL và Amazon S3 trước 7G.1

`QuestionMedia` chọn backend ghi theo cấu hình và đọc theo namespace của khóa. `QuestionMediaS3` dùng AWS SDK 2.x, DefaultCredentialsProvider, SSE-S3 và Presigned GET. `QuestionBankService` kiểm tra quyền và stamp trước/sau khi upload. Upload diễn ra ngoài JDBC. Khi ghi thất bại, khóa mới chỉ được xóa sau khi xác nhận không có tham chiếu. Với commit không chắc chắn, giữ object để đối soát. `QuestionMediaResponse` cấp chữ ký từ endpoint có phân quyền; `question-media.js` dùng lại endpoint này để gia hạn nguồn phát. V3 đủ cột metadata nên không cần V13. [Contract lưu trữ và deploy EC2](question-media-storage.md)

Build sạch thành công trong `target/question-media-war-aa75c9ae`, WAR SHA-256 `E405C97FF3CD379B4F366142F1EF69B03AFA5363F03C06DEC61854D9F2D9B820`. `verify-enforcement.ps1` nhận thư mục WAR và chạy trên MySQL scratch cổng 13367, Tomcat cổng 18085. Runner lượt thi thêm `SocketPublisherFixture` vào bản sao triển khai. Đối chiếu SHA-256 từng entry xác nhận toàn bộ nội dung của WAR gốc khớp bản sao. Hồ sơ Edge dùng dữ liệu fixture.

| Nghiệm thu | Kết quả và bằng chứng |
|---|---|
| S3 thật và đọc LOCAL cũ | PASS. Upload PNG/WAV vào prefix fixture riêng. Kiểm tra metadata, xem trước, giữ khóa khi sửa nháp, phiên bản gắn với đề/lượt, quyền sinh viên và từ chối khi lượt đã nộp. Edge 390/1280 px giải mã media. Range trả 206, URL ký hết hạn bị S3 từ chối, endpoint cấp URL mới và giữ vị trí tua. Runner đã xóa đúng hai object của lần chạy. `target/question-media-s3-verified.log`. |
| LOCAL và rollback | PASS. PNG/WAV, xem trước và lượt thi trong Edge 390/1280 px. Từ chối ảnh sai chữ ký. Trigger lỗi ghi metadata làm rollback phiên bản và metadata, sau đó hai file do request tạo được dọn. `target/question-media-local.log`. |
| Lỗi cấu hình S3 | PASS. Thiếu bucket trả 503 có hướng dẫn thử lại, không lưu phiên bản/metadata và không chuyển sang LOCAL. `target/question-media-unavailable.log`. |
| Ngân hàng câu hỏi và đề thi | PASS. Ownership, question version, giữ lịch sử có tham chiếu, đề công bố, lịch thi UTC và cập nhật đồng thời. `target/question-media-catalog.log`, `target/question-media-exams.log`. |
| Bộ lượt thi đầy đủ | PASS. Phiên độc lập, lưu/thử lại, heartbeat, quyền, hết giờ, chấm điểm, rollback, WebSocket Dashboard và giữ kết quả sau restart. Năm trang lượt thi đạt kiểm tra bố cục Edge ở 390/1280 px. `target/question-media-attempts.log`. |
| Môi trường vận hành | NOT RUN. IAM Role trên EC2 thật, DEV, thiết bị vật lý, gián đoạn mạng S3 và mất xác nhận commit; JPEG/MP3 chưa được đưa qua luồng browser fixture. |

Ảnh trang thi thu trong `target/screenshots-question-media`. Giữ nguyên `.env`, schema V1–V12, dữ liệu DEV và các phần lưu Evidence, WebRTC, Avatar, Account Lifecycle. Dừng trước 7G.1.

## Exam UI · Preview webcam nổi

Trang làm bài giữ nguyên video nguồn trong panel cố định, mặc định ở góc dưới phải. Kéo bằng chuột hoặc cảm ứng, thả để neo mép trên/dưới. Vùng cuộn dành riêng chỗ cho panel. Thu gọn giữ trạng thái và các khung hình cho AI. Đề REQUIRED chỉ có nút thử lại, không hiện nút tắt trong lượt. Preflight giữ chức năng kiểm tra camera riêng. [Contract webcam](webcam-proctoring-contract.md)

Ảnh Edge 390/1280 px từ WAR trước và sau sửa nằm trong `target/screenshots-webcam-floating`. Build sạch ở `target/floating-webcam-final-build.log`. WAR kiểm thử và WAR triển khai DEV cổng 18080 có 427 entry trùng nội dung. Kiểm thử dùng camera giả lập và DB cô lập. Camera vật lý, cảm ứng trên thiết bị thật và production WAN/TURN ở trạng thái NOT RUN.

Edge PASS cuộn, kéo chuột/cảm ứng giả lập, thu gọn/mở rộng, fullscreen và lớp modal của Warning Popup. MediaPipe vẫn nhận khung hình khi thu gọn. Kiểm tra autosave, heartbeat, JPEG Evidence qua restart và giải phóng camera/Worker khi hết giờ, buộc nộp và logout PASS trong `target/floating-webcam-device-verified.log`. Live Camera qua loopback HTTPS/WSS xác nhận chỉ báo vẫn hiện, số peer và số lần xin camera giữ nguyên khi thu gọn trong `target/floating-webcam-live-verified.log`.

### Header ghim và lưới câu hỏi

Header hiển thị tên đề, đồng hồ hiện có, tiến độ, trạng thái kết nối và fullscreen, cảnh báo từ server cùng nút nộp. Lưới ghim bên trái ở desktop và mở khi cần trên màn hình hẹp. Trang lấy chiều cao header làm offset khi đi tới câu. Chỉ lựa chọn hiện tại đã được server xác nhận mới có trạng thái đã lưu. Bản nháp khôi phục vẫn chờ xác nhận. Thông tin giám sát chuyển sang phần thu gọn, còn sự kiện và cảnh báo tiếp tục theo policy hiện có. Panel webcam giữ nguồn hình và vùng tránh chồng lấp. [Contract Focus Mode](anti-cheat-configuration.md#focus-mode-và-cảnh-báo-trong-trang-thi)

Ảnh Edge trước và sau ở `target/screenshots-exam-compact`. 7D.4 giữ PARTIAL, chưa triển khai 7G.1.

Build sạch PASS trong `target/exam-compact-delivery-build.log`. Edge trên MySQL/Tomcat cô lập PASS ở 390/768/1280 px với đề 1 và 100 câu, gồm cuộn, chọn câu cuối, lưu lỗi, khôi phục bản nháp, thử lưu lại, giữ đáp án sau reload và heartbeat nối lại. Nộp bài thường thành công và thao tác lưới không sinh sự kiện chuyển tab, mất focus hoặc thoát fullscreen. `target/exam-compact-delivery-compact.log`.

Hồi quy cùng WAR PASS cho fullscreen, Warning Popup, hết giờ, buộc nộp/chấm điểm, ảnh và âm thanh LOCAL, camera giả lập, MediaPipe, Evidence và Live Camera qua HTTPS/WSS loopback. Log trong `target/exam-compact-delivery-{focus,media,webcam,live}.log`. S3 thật, camera vật lý và TURN production ở trạng thái NOT RUN trong lượt UI này.

Kiểm tra chỉ đọc ngay trước restart phát hiện 0 lượt thi còn hiệu lực. DEV cổng 18080 phục vụ WAR có đủ 428 entry trùng bản nghiệm thu và trả HTTP 200. `target/exam-compact-dev-verification.log`.

### Kiểm tra runtime và phiên bản asset trên Edge

Trước sửa, HTTP ở DEV trả CSS/JS đúng MIME và nội dung trùng WAR, không có thư mục bung WAR cạnh deployment. Tệp tĩnh dùng URL không có revision và phản hồi có `Last-Modified`. Tái hiện có kiểm soát bằng cách phục vụ CSS/JS trước lần cải tiến tại các URL cũ cho JSP mới. Edge cho thấy webcam và navigator là `static`, header ra khỏi viewport sau cuộn, chú thích không có flex và banner cũ quay lại. Bằng chứng trong `target/exam-runtime-dev-before-assets.log` và `target/exam-runtime-baseline.log`. Cache của phiên Edge người dùng chưa được quan sát trực tiếp.

`ExamAssets` tạo revision theo nội dung CSS/JS (`?v=084d2e569f6372ca772a0887`) và các JSP dùng URL theo context. Webcam truyền revision tới Face Monitor và Worker. CSS lưới bỏ chiều rộng tối thiểu kế thừa gây thanh cuộn ngang trong panel (`gridOverflow = 0`). Webcam phân biệt chờ quyền với chờ khung hình; timeout 10 giây kết thúc trạng thái chờ quyền, giải phóng track và cho thử lại. [Contract trang thi](anti-cheat-configuration.md) · [Contract webcam](webcam-proctoring-contract.md)

Build sạch trong `target/exam-runtime-delivery-build.log` tạo `target/exam-runtime-delivery-war/online-exam.war` (SHA-256 `447078D58DFFE3ACF134BE33B6383B3CFED48A707573417B5EBE6942067BC196`, 392 entry). Đối chiếu trước/sau tại 390 và 1280 px (đầu trang và sau cuộn) nằm trong `target/screenshots-exam-runtime`.

| Hạng mục nghiệm thu | Kết quả và bằng chứng |
|---|---|
| Edge headless & headful (390/768/1280 px, cache cũ, reload, logout/login) | PASS. Tài liệu HTML trả `Cache-Control: no-store` và `Content-Security-Policy: frame-ancestors 'self'`; toàn bộ CSS/JS/Worker trang thi tải với `?v=084d2e569f6372ca772a0887` đúng MIME `text/css`, `text/javascript`. Computed styles đạt `header: sticky`, `nav: sticky`, `camera: fixed`, `keyDisplay: flex`, `gridOverflow: 0` cả đầu trang và sau cuộn. Cache trình duyệt chứa tệp cũ (`max-age=3600`) bị bỏ qua khi tải URL có revision. `target/exam-runtime-delivery-runtime.log`, `target/exam-runtime-headful.log`. |
| Hồi quy Compact UI, Focus Mode, nộp bài và chấm điểm | PASS. Đề 1 và 100 câu ở 390/768/1280 px, trạng thái lưu/lỗi/khôi phục bản nháp, heartbeat nối lại, cửa sổ thi có tên, fullscreen qua POST/reload, Warning Popup không chồng lấp webcam, hết giờ, buộc nộp và nộp thường, giờ UTC+7. `target/exam-runtime-delivery-compact.log`, `target/exam-runtime-delivery-focus.log`. |
| Question Media LOCAL và Amazon S3 trên UI mới | PASS. Giải mã ảnh PNG và âm thanh WAV từ LOCAL và S3 thật (`QUESTION_MEDIA_STORAGE=S3`, bucket fixture `dut-online-exam-media`), HTTP `206` Range, gia hạn Presigned URL giữ vị trí tua, chặn truy cập sau khi nộp bài và tự dọn đúng 2 object fixture của lần chạy. Ảnh 390/1280 px cập nhật trong `target/screenshots-question-media`, log `target/exam-runtime-delivery-media.log`, `target/exam-runtime-delivery-s3.log`. |
| Camera giả lập, MediaPipe AI, Evidence và WebRTC Live Camera | PASS. Xin quyền chờ, từ chối, hết hạn khung hình và thử lại giải mã `640×480`; MediaPipe Worker chạy cùng revision; ảnh JPEG Evidence giữ qua restart Tomcat; giải phóng camera/Worker khi hết giờ, buộc nộp và logout; 7D.5A/7D.5B xem đồng thời 4 luồng và thu gọn panel vẫn giữ stream/chỉ báo/peer. `target/exam-runtime-delivery-webcam.log`, `target/exam-runtime-delivery-live.log`. |
| Triển khai DEV cổng 18080 và kiểm tra cache cũ | PASS. Kiểm tra chỉ đọc trên `online_exam_dev` xác nhận `0` lượt thi `IN_PROGRESS` trước khi restart. `scripts/run-local.ps1` (khớp VS Code Task `Ctrl+Shift+B`) triển khai `.local/tomcat-vscode/webapps/online-exam.war` (SHA-256 `5D2075CAE480F07104DE08BC448BAD99D384218E0DF521DBA6E2A650F9E441E8`, 392/392 entry khớp tuyệt đối WAR nghiệm thu, không bung thư mục). Toàn bộ 14 asset `?v=084d2e569f6372ca772a0887` trả HTTP 200 khớp byte với workspace; Edge có cache cũ tải từ `http://127.0.0.1:18080` đạt đầy đủ computed styles. `target/exam-runtime-dev-http.log`, `target/exam-runtime-dev-after-assets.log`. |
| Phần cứng và môi trường ngoài phạm vi | NOT RUN. Camera vật lý thật (7D.4 giữ `PARTIAL`), cảm ứng trên thiết bị di động thật và mạng WAN/HTTPS/TURN production. |

7D.4 giữ nguyên `PARTIAL`. Dừng trước 7G.1.

### Xác nhận kết quả lưu câu hỏi trên DEV

Edge tái hiện lỗi trên cổng 18080. POST multipart JPEG với `X-Partial-Update: crud-form` bị hủy (`net::ERR_ABORTED`). Ảnh giao diện cảnh báo được ghi lúc 13:19:17.209, thời điểm tạo phiên bản fixture trong giao dịch ghi là 13:19:24.563 (UTC+7). Các POST được nhận trong thời hạn vẫn trả HTTP 204 và `X-CRUD-Location`. Cùng WAR sau sửa, giữ phản hồi 204 tại Edge DevTools tái tạo `TimeoutError` sau 30.003 giây. Trình duyệt tra cứu kết quả bằng GET, nhận 204, mở trang chi tiết và hiện thông báo thành công.

Form gắn mã lần lưu và ghi mã trong audit sẵn có. Kiểm tra lại bằng GET và chặn replay trong transaction. Không phát lại POST tự động. Trường hợp commit chưa xác định tiếp tục giữ object để đối soát. Validation và rollback đã xác định giữ form và trả lỗi. [Contract và trạng thái HTTP](question-media-storage.md)

Build qua launcher và triển khai DEV cổng 18080 PASS. Edge trên DEV PASS cho tạo không media, JPEG, WAV, PNG + WAV, thay ảnh bản nháp giữ phiên bản cũ, lỗi validation giữ form, double-click, lỗi mạng sau commit và timeout 30 giây. Hai POST cùng mã trả đúng bản ghi cũ. JDBC fault injection nối DB DEV và S3 thật PASS cho rollback metadata và mất phản hồi COMMIT khi đối chiếu receipt, số bản ghi và object. Hồi quy catalog và UX.2–UX.5 chạy MySQL cô lập. Bằng chứng trong `target/question-save-*.log`, ảnh thành công `target/question-save-after-combined.png` và `target/question-save-after-timeout.png`. Fixture có tài khoản/ngân hàng riêng. Chỉ dọn hàng và object thuộc các fixture đó. Giữ nguyên câu hỏi #28, attachment #1, schema, `.env` và TTL cấp URL ký.

### Exam UI · Full Viewport Layout & Visual Polish

Khảo sát số đo baseline (`target/exam-viewport-before.log`) chỉ ra ba nguyên nhân khiến giao diện thi hẹp và cắt sớm vùng cuộn: `.exam-focus .page-content` giới hạn `max-width: 1120px` để trống 800 px ngang ở màn 1920 px; `.page-content:has(.exam-camera)` đặt `margin-bottom: var(--camera-space)` làm chiều cao vùng cuộn chính giảm còn 569/900 px ở 1280×900 và 749/1080 px ở 1920×1080; cột điều hướng 161 px thiếu thanh tiến độ và camera nổi mặc định góc dưới phải.

Bản cải tiến giữ nguyên toàn bộ nghiệp vụ thi, Anti-Cheat, AI, Evidence và WebRTC, chỉ tinh chỉnh lớp giao diện:
- **Full Viewport Single-Scroll (`100dvh`):** bỏ `max-width` nhỏ và `margin-bottom` trên `main.page-content:has([data-exam-header])`, đạt `clientHeight = innerHeight` (844 px ở 390×844, 900 px ở 768/1280×900, 1080 px ở 1920×1080), một thanh cuộn chính sát mép phải cửa sổ.
- **Sticky Header & Popover giám sát:** ghim sát đỉnh (`top: 0`), phân nhóm rõ tiêu đề/tiến độ, trạng thái kết nối có chấm màu, số cảnh báo, nút toàn màn hình, popover thông tin giám sát thu gọn, đồng hồ đếm ngược và nút nộp bài luôn hiển thị.
- **Question Navigator (228–256 px trên desktop):** hiển thị tiêu đề, phần trăm và thanh tiến độ lưu bài, lưới 5 cột kích thước đồng nhất, giới hạn chiều cao cuộn riêng cho `.q-nav` với đề 100 câu (`clientHeight = 370 px / scrollHeight = 808 px` ở 1280×900), chú thích 4 trạng thái tách rời không dính chữ và giữ trạng thái câu đang xem độc lập với trạng thái lưu.
- **Floating Webcam & Thẻ câu hỏi:** mặc định đặt ở góc dưới bên trái cùng cột sidebar trên desktop (`overlapsQuestions = false`, `overlapsNav = false`) và góc dưới phải dạng gọn trên mobile; chỉ thêm đệm cuộn cho `.exam-questions` khi panel giao nhau ngang với cột câu hỏi. Trạng thái Camera/AI rút gọn thành chip; chân thẻ câu hỏi thu gọn trạng thái autosave và làm nổi nút thử lại khi `pending`/`failed`.

Build sạch trong `target/exam-viewport-build.log` tạo `target/exam-viewport-war/online-exam.war` (SHA-256 `FA6455EDB51D309C91D1377C005873F2FDCEB8510E256985C9EC2573EDEDD149`, 392 entry, revision `?v=f80dc640d829b87ef8d74b76`). Ảnh đối chiếu trước/sau tại 390, 768, 1280, 1920 px và đề 100 câu lưu trong `target/screenshots-exam-viewport`. Toàn bộ 8 bộ kiểm thử tự động (`target/exam-viewport-suite-{viewport,runtime,compact,focus,media-local,media-s3,webcam,live}.log`) đều PASS. Kiểm tra chỉ đọc `online_exam_dev` xác nhận `0` lượt `IN_PROGRESS` trước khi triển khai `.local/tomcat-vscode/webapps/online-exam.war` (SHA-256 `ABAA6925168C574DB6F71418828C9F9339D65F32BC9C597DC867B98D4D36800C`, 392/392 entry khớp tuyệt đối) lên cổng `18080`; kiểm tra HTTP 14 asset mới và trình duyệt có cache cũ trên `18080` đều PASS (`target/exam-viewport-dev-http.log`, `target/exam-viewport-dev-replay.log`). Camera vật lý, thiết bị di động thật và WAN/TURN production ở trạng thái `NOT RUN`; 7D.4 giữ nguyên `PARTIAL`; dừng trước 7G.1.
### Exam Focus Mode · Trở lại toàn màn hình từ cảnh báo

Với đề yêu cầu toàn màn hình, nút xác nhận `FULLSCREEN_EXIT` gọi Fullscreen API ngay trong thao tác bấm. Popup chỉ gửi xác nhận sau khi phần tử thi đã vào fullscreen. Nếu trình duyệt từ chối, popup giữ nguyên và cho thử lại. Khi sinh viên đã vào lại fullscreen, nút gửi xác nhận trực tiếp. Buộc nộp tiếp tục được ưu tiên theo phản hồi máy chủ.

- **PASS** · Build WAR và Edge có giao diện ở 390/1280/1920 px. Fullscreen API thực xác nhận lần yêu cầu bị từ chối, lần thử lại thành công, và xác nhận khi đã fullscreen. Ba lần thoát tạo đúng ba cảnh báo, lần cuối buộc nộp theo policy. Cảnh báo thông thường trên đề không yêu cầu fullscreen, nộp thường, hết giờ, đáp án đã lưu và đồng hồ đều đạt. Camera giả lập vẫn giải mã khung hình, MediaPipe tiếp tục chạy trên cùng nguồn camera. Log `target/fullscreen-recovery-final-build.log`, `target/fullscreen-recovery-verified-edge.log` và ảnh `target/screenshots-fullscreen-recovery`.
- **PASS** · Hồi quy riêng trên cùng WAR kiểm tra bốn luồng WebRTC đồng thời, Evidence JPEG, heartbeat, autosave và cleanup. Log `target/fullscreen-recovery-verified-live.log`.
- **PASS** · Kiểm tra chỉ đọc xác nhận 0 lượt thi đang hoạt động trước khi khởi động lại DEV tại cổng 18080 bằng `scripts/run-local.ps1`. WAR triển khai khớp 392/392 tệp trong WAR nghiệm thu và ứng dụng trả HTTP 200 cùng JavaScript mới. Log `target/fullscreen-recovery-dev-verification.log`.
- **NOT RUN** · Phím Esc vật lý, camera vật lý và WebRTC đang phát đúng lúc bấm khôi phục. Lệnh Escape qua CDP không thoát fullscreen trên Edge, nên kịch bản kiểm thử thoát bằng `document.exitFullscreen()` thật. Dừng trước 7G.1.

### Danh sách lịch thi và lượt thi của sinh viên

Lịch thi mặc định hiển thị bài đang mở, sắp xếp theo thời điểm mở giảm dần. Lượt thi & Kết quả mặc định hiển thị mọi trạng thái, theo thời điểm nộp hoặc bắt đầu giảm dần. Cả hai danh sách tìm theo tên bài có hoặc không dấu, gợi ý tên từ dữ liệu của sinh viên theo bộ lọc đã áp dụng và phân trang 9 mục. Cảnh báo trùng lịch vẫn xét toàn bộ lịch được phân công. Bộ lọc kết quả được áp dụng sau khi tính lượt được chọn theo policy.

Build và kiểm thử cô lập đạt với 12 lịch/lượt thi, đủ dữ liệu qua trang thứ hai. Edge 390/1280 px kiểm tra bố cục, danh sách gợi ý, giữ từ khóa khi phân trang và mở chi tiết. Kiểm thử HTTP xác nhận phạm vi sinh viên, lọc trạng thái và giữ nguyên kết quả đã công bố. Bằng chứng trong `target/student-exam-lists-build.log`, `target/student-exam-lists-verified.log` và `target/screenshots-student-exam-lists`.

Triển khai DEV chờ lượt thi đang hoạt động kết thúc. Kiểm tra chỉ đọc phát hiện 1 lượt đang thi, Tomcat vẫn phục vụ WAR hiện tại tại cổng 18080. Bằng chứng trong `target/student-exam-lists-dev-guard.log`.

### Anti-Cheat · Nhắc nhở từ webcam

Hai sự kiện AI đủ ngưỡng có popup hổ phách riêng. Popup dùng cùng luồng điều phối với cảnh báo đỏ, không tạo warning hoặc ACK trên máy chủ. Review hiển thị nhãn AI và kỹ thuật bên cạnh mã sự kiện. Cách tính điểm, snapshot, Evidence và signaling giữ nguyên. Xem [ma trận audit](anti-cheat-warning-audit.md) để đối chiếu từng sự kiện và đề xuất policy AI cần phê duyệt.

Build WAR SHA-256 `4FE2D9DB372CEABABE1D84877937A11427B4D3901578D089964A3CD938F1DDDC`. Edge headless với camera giả lập và MediaPipe thật đạt popup 390/768/1280/1920, không lặp cùng đợt, không đổi bộ đếm, và đối chiếu không có warning liên kết sự kiện AI trong MySQL. Evidence, Dashboard, Review và dọn camera/Worker khi hết giờ, buộc nộp và logout đạt. Lần thử bộ camera trong Edge có giao diện dừng ở bước nhận khung hình sau khi vào thi. Log `target/warning-audit-webcam.log`, `target/warning-audit-webcam-retry.log`, `target/warning-audit-coordination.log`; ảnh trong `target/screenshots-warning-audit`.

Hồi quy viewport 1/20/100 câu, media LOCAL/S3 và WebRTC 4 luồng đồng thời đạt trên WAR này. S3 dọn đúng hai object fixture. DEV xác nhận 0 lượt hoạt động trước khi triển khai qua launcher tại cổng 18080. Hai WAR khớp 396/396 tệp và HTTP trả asset nhắc nhở mới. Bằng chứng trong `target/warning-audit-viewport.log`, `target/warning-audit-media-local.log`, `target/warning-audit-media-s3.log`, `target/warning-audit-live.log` và `target/warning-audit-dev-verification.log`. 7D.4 giữ PARTIAL. Dừng trước 7G.1.

Focus Mode trên Edge headless đạt khôi phục fullscreen bằng API thật, đúng ba warning cho ba lần thoát và đúng buộc nộp/điểm trừ; nộp thường, hết giờ và cảnh báo thường cũng đạt. Nghiệm thu cửa sổ Edge có giao diện chưa đạt do timeout khi chờ popup hoặc AI. Xem các log `target/warning-audit-focus*.log`.

### Đồng nhất cảnh báo Anti-Cheat

Chuyển tab và thoát fullscreen chia sẻ bộ đếm từ MySQL. Máy chủ giữ bản ghi của cả hai detector và gộp cảnh báo chồng lấn theo cửa sổ tương quan trong [contract](anti-cheat-warning-audit.md). Claim hết hạn cần lấy lại, còn việc gửi ACK lặp với token đã xác nhận không thay đổi trạng thái. Bổ sung sự kiện cắt trong vùng câu hỏi để xem xét và yêu cầu khôi phục webcam rõ hơn khi đề bắt buộc camera. Giữ nguyên snapshot đã công bố, cảnh báo AI mức nhắc nhở và quy tắc chấm điểm. Không cần migration.

WAR nghiệm thu SHA-256 `6B48E999D7822B36A35DD65760FE70B87DB0835594DFFCB87886EA3F3EE0D22B`. Kịch bản MySQL cô lập đạt với hai detector chồng lấn chỉ tạo một warning, sự kiện độc lập vẫn được tính, cùng token ACK không cập nhật lần nữa, đúng ngưỡng buộc nộp và điểm trừ, Dashboard và Review cùng dữ liệu. Log `target/unified-final-unified.log`. Focus Mode trên Edge có giao diện đạt sau khi runner tắt occlusion nền của Chromium; lần trước ghi nhận cửa sổ `hidden` dù có focus. Thử fullscreen sử dụng API thật; phím Esc vật lý chưa chạy. Log `target/unified-final-headful.log` và đối chứng trước khi chỉnh runner `target/unified-warning-after.log`.

Edge headless, webcam giả lập với MediaPipe thật, autosave, Evidence qua restart và WebRTC 4 luồng đạt trên cùng WAR. API nghiệm thu mất focus, copy/cut, quy tắc AI bật/tắt và paste tắt. Thao tác clipboard trực tiếp và camera vật lý chưa nghiệm thu. DEV triển khai sau khi xác nhận 0 lượt thi hoạt động, WAR khớp 396/396 tệp với bản nghiệm thu. Bằng chứng trong `target/unified-final-headless.log`, `target/unified-final-webcam.log`, `target/unified-final-live.log` và `target/unified-warning-dev-verification.log`. 7D.4 giữ PARTIAL. Dừng trước 7G.1.

Media LOCAL và S3 thật đạt trên cùng WAR, gồm giải mã ảnh/âm thanh, làm mới URL có thời hạn trong lúc tua và dọn đúng hai object fixture S3. Log `target/unified-final-media-local.log` và `target/unified-final-media-s3.log`.

### Cấu hình chế độ riêng cho sáu quy tắc cảnh báo

Đề nháp có thể lưu Tắt, Chỉ nhắc nhở hoặc Tính cảnh báo chính thức cho mất focus, copy, cut, paste, không thấy mặt và nhiều mặt. V13 nối sáu mã vào enum của bảng cảnh báo. `warning_modes` dùng JSON snapshot hiện có và chỉ có hiệu lực khi được lưu trong đề nháp. Đề đã công bố tiếp tục hành vi cũ. Giữ nguyên cảnh báo lỗi kỹ thuật và luồng khôi phục fullscreen.

Build WAR SHA-256 `F094F6340EBDE054B451A78A53EFEC84110E943A8768AE4232C35F3DB3E96C30`. Nghiệm thu HTTP/MySQL cô lập đạt lưu và công bố từ TEACHER, đủ 18 tổ hợp, retry, claim popup, thông tin trang STUDENT và bộ đếm Dashboard. Kịch bản mất focus + không thấy mặt + cắt tạo đúng ba cảnh báo, buộc nộp đúng ngưỡng và trừ một điểm theo fixture. Tín hiệu kỹ thuật trong cùng lượt tạo không cảnh báo. Log `target/policy-modes-ready-verified.log`. Không chạy lại nghiệm thu toàn bộ. Giữ 7D.4 PARTIAL, dừng trước 7G.1.

Backup DEV trước V13 tại `.local/backups/dev-v13-20261201-215102/online_exam_dev.sql`. Kiểm tra dấu hoàn tất dump, SHA-256, enum sau migration và số dòng của đề, lượt thi, cảnh báo. Log `target/policy-modes-migration.log`.

WAR cuối đã triển khai trên DEV cổng 18080 sau khi xác nhận 0 lượt thi hoạt động. Khớp 399/399 tệp với WAR nghiệm thu, HTTP 200 cho trang chính và JavaScript nhắc nhở. Log `target/policy-modes-ready-dev-verification.log`.

### Database Optimization V14

V14 thêm 12 index cho tra cứu lượt đến hạn, sự kiện và phiên giám sát, retention, và khóa chống trùng notification. Phiên bản đáp án và dấu sửa được lưu trên các bảng tương ứng. Sửa hai lỗi SQL của cleanup gồm thiếu khoảng trắng trước `NOT EXISTS` và phép format đọc ký tự wildcard trong predicate audit. Runner xác minh một hàng V13 còn nguyên sau DDL, Scheduler thực sự xóa đúng một fixture đủ hạn và callback dừng chạy khi Tomcat nhận lệnh shutdown.

Cleanup mặc định chạy sau 60 giây, mỗi 60 phút, 500 hàng/batch, tối đa 20 batch mỗi truy vấn. Retention mặc định audit thường/quan trọng 30/180 ngày, phiên đăng nhập hết hiệu lực 24 giờ, phiên thi kết thúc 7 ngày, notification đã/chưa đọc 7/30 ngày, token OTP/reset 24 giờ sau hết hạn và rate limit/draft theo thời điểm purge. Các predicate bảo toàn phiên thi hoạt động, FK sự kiện/notification và rate limit còn hiệu lực.

Nghiệm thu cô lập đạt tám kiểm tra EXPLAIN, autosave đồng thời, logout thu hồi phiên, chống trùng event/warning/notification, retention OTP và audit, FK và vòng đời Scheduler. Xóa 129 hàng fixture trong bộ Java, ngoài một hàng probe do Scheduler xóa. Log `target/v14-delivery-verified.log` và `target/v14-scratch-tomcat.log`.

DEV có 0 lượt đang thi. Backup trước DDL tại `.local/backups/dev-v14-20261201-233840/online_exam_dev.sql`, có SHA-256. Kiểm tra xác nhận 12 index V14 và số hàng đối chiếu giữ nguyên qua DDL. Cleanup xóa 84 phiên đăng nhập (123 → 39) và 2 phiên thi cũ (24 → 22), không còn hàng đủ hạn sau đợt dọn. Bảo toàn 25 lượt thi, 112 đáp án, 156 sự kiện, 43 cảnh báo và 8 minh chứng. Log `target/v14-dev-migration.log` và `target/v14-dev-cleanup.log`.

WAR nghiệm thu SHA-256 `2E75DEF4FBF188C1A4F2D4AFDA1CD932D4BB6E1668288F726A2676BD400A243F`. DEV cổng 18080 khớp 407/407 tệp, trả HTTP 200 và khởi tạo Scheduler theo các giá trị trên. Log `target/v14-dev-verification.log`. Chưa thử phục hồi bản backup DEV và chưa triển khai AWS. 7D.4 vẫn PARTIAL.

## Anti-Cheat mở rộng · V15 · 02/12/2026

Tái sử dụng Warning Popup, heartbeat, bộ đếm và Dashboard WebSocket cho bốn quy tắc phím tắt, tải lại, nhiều cửa sổ cùng phiên và nhiều phiên đăng nhập. Tải lại mặc định chỉ nhắc trên đề công bố mới. Giảng viên có thể bật cảnh báo và chọn ngưỡng. Lease 90 giây phân quyền trên MySQL, chặn client phụ trước khi tải nội dung thi. Đề đã công bố giữ nguyên snapshot. Xem [contract và danh sách tệp](extended-anti-cheat-contract.md).

- **PASS** · Maven Wrapper clean package, MySQL scratch V1–V15, Edge headful Ctrl+P sử dụng sự kiện tin cậy, chặn cửa sổ thứ hai, autosave và giữ đáp án/deadline sau ba lần reload thật. Tính cảnh báo tải lại đúng từ lần ba. Server xác minh claim đồng thời, chặn client phụ lưu/nộp, nhận chuyển quyền sau hết hạn, không cộng nhầm mất mạng. Cảnh báo thứ tư của fixture buộc nộp và chấm 2 điểm gốc, trừ 1 điểm. Edge 390/1280 đạt cho popup và form giảng viên. Dashboard hiển thị sự kiện mới, giữ đúng thứ tự mới nhất/cũ nhất. Xác minh đề công bố mới chỉ nhắc khi tải lại và tắt phím tắt mặc định. Log `target/extended-final-edge.log`, ảnh `target/extended-proctoring-screenshots`.
- **PASS** · DEV V14 → V15. Backup được kiểm tra marker và SHA-256 ở `.local/backups/dev-v15-20261202-140947/online_exam_dev.sql`. Không có lượt thi hoạt động trước khi restart. Số lượng đề/lượt/đáp án/sự kiện/cảnh báo/thông báo/phiên/audit là `14/30/133/186/53/53/31/15`, khớp trước/sau DDL. Launcher `scripts/run-local.ps1` triển khai cổng 18080, 414/414 entry khớp WAR kiểm thử và asset trả đúng MIME. Log `target/extended-dev-migration.log` và `target/extended-final-dev-verification.log`.
- **PASS** · Hồi quy Focus Mode và Fullscreen API trên Edge headless, nộp thường/hết giờ/buộc nộp, ảnh JPEG và WebRTC bốn luồng video với camera giả lập, hồi quy LOCAL đã kiểm tra ảnh được giải mã và HTTP Range âm thanh trong cửa sổ có quyền, Profile và Account Lifecycle bằng MySQL cô lập, Edge và SMTP sink. Các log `target/extended-focus.log`, `target/extended-live.log`, `target/extended-media-local.log`, `target/extended-account-final.log`. Runner Profile được đồng bộ với quy định V14 về audit và áp dụng V13–V15 trước bước Account Lifecycle.
- **PASS** · Trên WAR cuối, tab phụ bị chặn trước khi tải mã webcam, AI Worker và Live Camera. Tab chính vẫn autosave, heartbeat, tạo JPEG bằng MediaPipe, phát video đã giải mã qua WebRTC/HTTPS/WSS và nộp bài thường từ hộp thoại. Cửa sổ đóng phiên video sau nộp. Log `target/extended-guarded-live.log`.
- **NOT RUN** · Toàn bộ ma trận phím tắt vật lý, crash hoặc restart Tomcat giữa lượt đang giữ quyền, camera vật lý, S3 thật và baseline 100 học viên / 5 Dashboard. Quyền hết hạn và client cũ bị từ chối đã được kiểm tra bằng cách đặt giờ hết hạn trong MySQL cô lập. Giữ 7D.4 PARTIAL.

## Evidence S3 · 02/12/2026

Đã thêm chế độ LOCAL/S3, phục vụ ảnh qua endpoint giảng viên hiện có và giữ tương thích tên file LOCAL. Luồng S3 đóng JDBC trước mỗi thao tác mạng, kiểm tra lại policy/hạn mức khi công bố metadata và dùng journal bền vững để đối soát PUT/commit không xác định. Không cần migration schema cho Evidence. [Hợp đồng và hướng dẫn bàn giao](evidence-s3-storage.md).

Trạng thái PARTIAL. Build WAR và hồi quy MySQL/SDK loopback PASS. Dry-run DEV xác minh 11 ảnh READY, không đổi storage key. Media câu hỏi PNG/WAV PASS trên AWS thật. PutObject Evidence DEV bị HTTP 403. Quyền EC2 và migration production NOT RUN.

Nghiệm thu lại sau khi cấp quyền DEV · **PASS**. JPEG mẫu Put/Get/SHA-256/Delete thành công trên S3 thật. Edge có giao diện với camera giả lập và DB cô lập xác nhận JPEG mở từ Dashboard, đối chiếu metadata và điểm 2/−1/1 sau một cảnh báo AI buộc nộp. DEV 18080 chạy WAR S3 đã đối chiếu 418/418 tệp, schema đã có V15 và 11 ảnh LOCAL vẫn READY khi dry-run. DDL V15 và DDL ngược đạt trên MySQL 8.0.46 với hai bảng mẫu và trên MySQL 9.6 với bản sao schema đầy đủ. Production chưa thao tác. [Runbook production](evidence-s3-production-runbook.md) · [Kiểm thử và WAR](evidence-s3-storage.md#nghiệm-thu-lại-sau-khi-cấp-quyền-dev).

## V16 · Phân trang câu hỏi và chính sách Audio · 04/12/2026

**PASS** trên WAR cuối và đã triển khai Production. Sửa fixture camera để runner kiểm AI với một khuôn mặt thật do MediaPipe nhận diện từ ảnh mẫu. Đã kiểm thứ tự AI, Camera READY, Live Camera, Evidence, Fullscreen/Focus Mode, buộc nộp, Audio S3 và nâng cấp MySQL 8.0.46. Backup V15 đã xác minh; dry-run rollback WAR V15 trên schema V16 đạt. Hai đề TOEIC 17 và 18 giữ nguyên policy và mỗi đề đủ 100 câu. Camera vật lý, mạng thật và phiên STUDENT trên Production ghi **USER TEST PENDING**. [Nghiệm thu và thông tin Production](exam-experience-v16.md#production--04122026-utc7).
