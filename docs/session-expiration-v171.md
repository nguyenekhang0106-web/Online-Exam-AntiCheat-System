# V17.1 · Phiên đăng nhập và đăng xuất

## Hành vi

- Cả hai form trong app shell gửi POST /logout kèm CSRF. Khi hợp lệ, ứng dụng thu hồi phiên DB, đóng kết nối Dashboard và Live Camera theo sessionRef, hủy HttpSession, xóa JSESSIONID theo context path và chuyển trình duyệt về login. GET /logout chuyển hướng cố định và không thu hồi phiên hợp lệ.
- Trên V17, Edge và HTTP trực tiếp đều cho GET /logout 405 và POST không có cookie 403. Servlet chủ động trả 405 cho GET. Filter từ chối POST bị mất phiên tại bước CSRF. Không có trace từ lần gặp lỗi ban đầu để xác định nguồn phát sinh GET.
- Trang riêng tư dùng private, no-store. Điều hướng mất phiên chuyển về login?expired=1. Fetch, XHR, heartbeat và kiểm tra phiên dùng 401. Lỗi phân quyền hoặc CSRF của phiên hợp lệ giữ 403.
- GET /session/status dùng phiên hiện có và xác minh tài khoản, vai trò, thời hạn và thu hồi bằng currentReadOnly. Trả 204 với X-Login-View là mã ngẫu nhiên phân biệt lần đăng nhập, không cấp quyền truy cập. Không gửi sessionRef cho trình duyệt. Không lưu credential trong localStorage.
- Trình duyệt có thể làm mới thời gian truy cập HttpSession khi gửi probe. Vì vậy filter so sánh thêm activityAt với maxInactiveInterval. Probe không cập nhật activityAt hoặc last_seen_at. Giữ giới hạn 30 phút không hoạt động và 8 giờ tuyệt đối trong DB. Các tác vụ nghiệp vụ hợp lệ vẫn tuân theo cơ chế hoạt động hiện có.
- session-watch.js kiểm tra khi focus, hiển thị lại, trở về từ bfcache và mỗi 60 giây khi trang hiển thị. BroadcastChannel yêu cầu các tab kiểm tra lại khi trang login được tải. Chỉ máy chủ quyết định phiên còn hiệu lực. Mất mạng không phải bằng chứng hết phiên.
- Khi phiên hết hiệu lực, phát attempt:terminal, dừng audio và chuyển cửa sổ trên cùng về login. Không POST nộp bài. Sau đăng nhập lại, tiếp tục lượt hợp lệ qua lịch thi. Chỉ đáp án đã lưu được bảo đảm. Deadline và chính sách tiếp tục áp dụng.

## Nghiệm thu

Dùng JDK 21+, các điều kiện fixture trong [V17](exam-experience-v17.md) và hai lệnh sau từ thư mục gốc.

~~~powershell
.\mvnw.cmd "-Donlineexam.buildDirectory=target/v171-war" clean package
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-v17.ps1 -SessionOnly
~~~

Fixture chạy MySQL, Tomcat và Edge riêng trên loopback. Kiểm tra cả ba vai trò, cookie, CSRF, Back, tab thứ hai, thay mật khẩu, hết phiên do idle, 401, khôi phục câu 6 sau khi đã lưu 5 câu và dùng một lượt nghe. Không mở lượt thi Production. Thử nghiệm vật lý và phiên thật của đề 23 cần người dùng xác nhận.

Triển khai theo [runbook AWS](AWS-DEPLOYMENT.md) bằng WAR tương thích V17, không migration. Sau triển khai kiểm tra HTTPS, status, phiên hết hạn và logout. Nếu cần phục hồi, chỉ dùng backup WAR tương thích chính sách V17.
