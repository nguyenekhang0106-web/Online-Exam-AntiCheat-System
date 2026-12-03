import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import vn.edu.onlineexam.util.ConnectionFactory;

public class VerifyAccountLifecycle {
    private static URI base, sink;
    private static final String PASSWORD = "RegisterFixture#2026";
    private static final String NEW_PASSWORD = "RecoveredFixture#2026";
    private static final String ADMIN = "admin.profile@test.invalid";
    private static final String ADMIN_PASSWORD = "InitProfilePwd#2026-NewAdm#3";
    private static final String TEACHER = "legacy@example.invalid";
    private static final String OLD_TEACHER = "InitProfilePwd#2026-NewTch#2";
    private static final Pattern CSRF = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"");

    private static final class Client {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient http;
        Client(int ip) throws Exception {
            http = HttpClient.newBuilder().cookieHandler(cookies).version(HttpClient.Version.HTTP_1_1)
                    .localAddress(InetAddress.getByName("127.0.0." + ip)).connectTimeout(Duration.ofSeconds(5)).build();
        }
        HttpResponse<String> get(String path) throws Exception {
            return http.send(HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
        HttpResponse<String> post(String path, String body) throws Exception {
            return http.send(HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }
        String csrf(String path) throws Exception {
            var response = get(path);
            check(response.statusCode() == 200, "GET with form: " + path + " returned " + response.statusCode());
            var token = CSRF.matcher(response.body());
            check(token.find(), "CSRF rendered");
            return token.group(1);
        }
        int login(String email, String password) throws Exception {
            return post("login", "csrf=" + csrf("login") + "&email=" + enc(email) + "&password=" + enc(password)).statusCode();
        }
        WebSocket socket(String route, SocketObserver observer) throws Exception {
            return HttpClient.newHttpClient().newWebSocketBuilder().header("Cookie", "JSESSIONID=" + sessionId())
                    .header("Origin", "http://" + base.getRawAuthority()).connectTimeout(Duration.ofSeconds(5))
                    .buildAsync(URI.create("ws://" + base.getRawAuthority() + base.getPath() + route), observer).get(8, TimeUnit.SECONDS);
        }
        String sessionId() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("JSESSIONID"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
        }
    }

    private static final class SocketObserver implements WebSocket.Listener {
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence frame, boolean last) {
            frames.add(frame.toString()); socket.request(1); return null;
        }
        @Override public CompletionStage<?> onClose(WebSocket socket, int code, String reason) { closed.complete(code); return null; }
        @Override public void onError(WebSocket socket, Throwable failure) { closed.completeExceptionally(failure); }
        void expect(String prefix) throws Exception {
            String next = frames.poll(10, TimeUnit.SECONDS);
            check(next != null && next.contains(prefix), "Socket expected " + prefix);
        }
    }

    public static void main(String[] args) throws Exception {
        check(Objects.toString(System.getenv("DB_URL"), "").matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{4,5}/role_test_[0-9a-f]{32}\\?sslMode=REQUIRED")
                && "LOOPBACK_TEST".equals(System.getenv("ACCOUNT_SMTP_SECURITY")), "Dedicated scratch configuration required");
        base = URI.create("http://127.0.0.1:" + Integer.parseInt(args[0]) + "/online-exam/");
        sink = URI.create("http://127.0.0.1:" + Integer.parseInt(args[1]) + "/");
        String studentSession;
        try (var db = ConnectionFactory.fromEnvironment().open()) {
            testRegistration(db);
            studentSession = testReset(db);
            testExpiryAndRetention(db);
            sql(db, "UPDATE account_otp_challenges SET requested_at=UTC_TIMESTAMP(3)-INTERVAL 61 SECOND WHERE purpose='RESET_PASSWORD' AND email=?", TEACHER);
        }
        var browser = new ProcessBuilder("node", "scripts/verify-profile-browser.mjs").inheritIO().redirectInput(ProcessBuilder.Redirect.PIPE).start();
        try (var out = browser.outputWriter()) {
            out.write("{\"base\":\"" + base + "\",\"mode\":\"lifecycle\",\"password\":\"" + ADMIN_PASSWORD
                    + "\",\"studentSession\":\"" + studentSession + "\",\"legacyPassword\":\"" + NEW_PASSWORD
                    + "\",\"screenshotDir\":\"target/screenshots-account-v12\"}");
        }
        if (!browser.waitFor(150, TimeUnit.SECONDS)) { browser.descendants().forEach(ProcessHandle::destroyForcibly); browser.destroyForcibly(); throw new AssertionError("Edge account lifecycle timeout"); }
        check(browser.exitValue() == 0, "Edge account lifecycle");
    }

    private static void testRegistration(Connection db) throws Exception {
        String email = "new.student@example.invalid";
        var student = new Client(65);
        var admin = new Client(66);
        check(admin.login(ADMIN, ADMIN_PASSWORD) == 302, "Legacy ADMIN login before verification");
        var guest = new Client(67);
        check(guest.get("admin/registrations").statusCode() == 302, "Guest ADMIN page redirect");
        check(student.post("register", "action=start").statusCode() == 403, "Guest missing CSRF");
        String csrf = student.csrf("register");
        String fields = signup(csrf, "  NEW.Student@Example.INVALID  ", "<b>Hồ sơ thử</b>");
        var badEmail = student.post("register", signup(csrf, "wrong-email", "Fixture student"));
        check(badEmail.statusCode() == 400 && badEmail.body().contains("aria-invalid=\"true\"")
                && badEmail.body().contains("Email không hợp lệ."), "Invalid email shown inline");
        check(student.post("register", fields + "&role=ADMIN").statusCode() == 400, "Mass assignment denied");
        check(student.post("register", fields + "&email=other%40example.invalid").statusCode() == 400, "Repeated fields denied");
        redirect(student.post("register", fields), "step=otp");
        var otpPage = student.get("register?step=otp").body();
        check(otpPage.contains("Mã tra cứu") && otpPage.contains("Thư rác")
                && otpPage.contains("Nếu yêu cầu đủ điều kiện"), "OTP reference and conditional delivery guidance");
        String code = readyCode(db, email, 1);
        check(count(db, "SELECT COUNT(*) FROM student_registration_requests WHERE email=? AND password_hash LIKE 'pbkdf2-%'", email) == 1, "Pending password hashed immediately");
        check(count(db, "SELECT COUNT(*) FROM users WHERE email=?", email) == 0, "No account before approval");
        check(count(db, "SELECT COUNT(*) FROM account_otp_challenges WHERE email=? AND OCTET_LENGTH(otp_mac)=32", email) == 1, "Only MAC stored");
        redirect(student.post("register", "csrf=" + csrf + "&action=resend"), "step=otp");
        check(mailbox(email).size() == 1, "Resend cooldown");
        var other = new Client(68);
        String otherCsrf = other.csrf("register");
        redirect(other.post("register", signup(otherCsrf, email, "Other flow")), "step=otp");
        check(other.post("register", verify(otherCsrf, code)).statusCode() == 400, "OTP bound to issuing browser session");
        sql(db, "UPDATE account_otp_challenges SET requested_at=UTC_TIMESTAMP(3)-INTERVAL 6 MINUTE,expires_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE email=?", email);
        check(student.post("register", verify(csrf, code)).statusCode() == 400, "Expired OTP denied");
        redirect(student.post("register", "csrf=" + csrf + "&action=resend"), "step=otp");
        String next = readyCode(db, email, 2);
        check(!code.equals(next), "Resend replaces the previous six-digit value");
        String wrong = next.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            check(student.post("register", verify(csrf, i == 0 ? code : wrong)).statusCode() == 400, "Old or wrong OTP rejected");
        }
        check(student.post("register", verify(csrf, next)).statusCode() == 400, "Fifth bad attempt locks the generation");
        sql(db, "UPDATE account_otp_challenges SET requested_at=UTC_TIMESTAMP(3)-INTERVAL 61 SECOND WHERE email=?", email);
        redirect(student.post("register", "csrf=" + csrf + "&action=resend"), "step=otp");
        String finalCode = readyCode(db, email, 3);
        var outcomes = concurrent(() -> student.post("register", verify(csrf, finalCode)),
                                  () -> student.post("register", verify(csrf, finalCode)));
        check(outcomes.stream().filter(r -> location(r).contains("step=pending")).count() == 1, "Concurrent verification consumed once");
        check(student.get("register?step=pending").body().contains("Đã xác thực email"), "Pending approval page");
        check(new Client(69).login(email, PASSWORD) == 401, "Verified pending account cannot log in");
        long id = count(db, "SELECT id FROM student_registration_requests WHERE email=?", email);
        var detail = admin.get("admin/registrations?id=" + id + "&classQuery=CNTT01");
        check(detail.statusCode() == 200 && detail.body().contains("&lt;b&gt;Hồ sơ thử&lt;/b&gt;") && detail.body().contains("CNTT01"), "Escaped admin detail and active class search");
        check(admin.get("admin/registrations?q=" + enc("' OR 1=1 --")).body().contains("Không tìm thấy"), "Bound admin search parameters");
        check(admin.get("admin/registrations?id=999999").statusCode() == 404, "Missing request cleanly rejected");
        String adminCsrf = admin.csrf("admin/registrations?id=" + id);
        String approve = "csrf=" + adminCsrf + "&id=" + id + "&action=approve&classId=1&studentCode=";
        check(admin.post("admin/registrations", approve + "SV2026001").statusCode() == 409, "Existing code cannot be claimed");
        sql(db, "CREATE TRIGGER fixture_rollback BEFORE INSERT ON audit_logs FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rollback'");
        try { check(admin.post("admin/registrations", approve + "NEW001").statusCode() == 503, "Approval handles audit failure"); }
        finally { sql(db, "DROP TRIGGER fixture_rollback"); }
        check(count(db, "SELECT COUNT(*) FROM users WHERE email=?", email) == 0, "Approval rolled back user, role and class on audit failure");
        var decisions = concurrent(() -> admin.post("admin/registrations", approve + "NEW001"),
                                    () -> admin.post("admin/registrations", approve + "NEW001"));
        check(decisions.stream().map(HttpResponse::statusCode).sorted().toList().equals(List.of(303, 409)), "Concurrent approval exactly once");
        check(count(db, """
                SELECT COUNT(*) FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
                JOIN class_students cs ON cs.student_id=u.id WHERE u.email=? AND u.email_verified_at IS NOT NULL
                 AND u.user_code='NEW001' AND r.role_code='STUDENT' AND cs.class_id=1
                """, email) == 1, "Approved verified STUDENT linked to class");
        check(count(db, "SELECT COUNT(*) FROM audit_logs WHERE target_id=? AND action_code='STUDENT_REGISTRATION_APPROVE'", id) == 1, "Approval audited exactly once");
        check(count(db, "SELECT COUNT(*) FROM student_registration_requests WHERE id=? AND password_hash IS NULL", id) == 1, "Draft hash purged on approval");
        var approved = new Client(70);
        check(approved.login(email, PASSWORD) == 302 && approved.get("student/account").statusCode() == 200, "Approved STUDENT can log in");
        check(approved.get("admin/registrations").statusCode() == 403, "STUDENT denied registration queue");
        String studentCsrf = approved.csrf("student/profile");
        check(approved.post("admin/registrations", "csrf=" + studentCsrf + "&id=" + id + "&action=reject").statusCode() == 403, "STUDENT cannot mutate registration");
        check(admin.get("admin/registrations?status=APPROVED&q=NEW001").body().contains(email), "Filter approved by code");

        String rejected = "reject@example.invalid";
        var requester = new Client(71);
        String rCsrf = requester.csrf("register");
        redirect(requester.post("register", signup(rCsrf, rejected, "Hồ sơ từ chối")), "step=otp");
        redirect(requester.post("register", verify(rCsrf, readyCode(db, rejected, 1))), "step=pending");
        long rejectId = count(db, "SELECT id FROM student_registration_requests WHERE email=?", rejected);
        redirect(admin.post("admin/registrations", "csrf=" + adminCsrf + "&action=reject&id=" + rejectId), "id=" + rejectId);
        check(requester.get("register?step=pending").body().contains("Hồ sơ đã bị từ chối")
                && !guest.get("register?step=pending").body().contains("Hồ sơ đã bị từ chối"),
                "Current decision available only to the verified registration session");
        check(admin.get("admin/registrations?status=REJECTED&q=reject").body().contains(rejected), "Filter rejected requests");
        check(count(db, "SELECT COUNT(*) FROM audit_logs WHERE target_id=? AND action_code='STUDENT_REGISTRATION_REJECT'", rejectId) == 1, "Rejection audited");
        check(count(db, "SELECT COUNT(*) FROM users WHERE email=?", rejected) == 0, "Rejected profile cannot create account");
        redirect(newSignup(email, 72), "step=otp");
        check(mailbox(email).size() == 3, "Duplicate approved email sends no new OTP");

        String claimed = "claimed@example.invalid";
        var waiting = new Client(76);
        String waitingCsrf = waiting.csrf("register");
        redirect(waiting.post("register", signup(waitingCsrf, claimed, "Pending fixture")), "step=otp");
        redirect(waiting.post("register", verify(waitingCsrf, readyCode(db, claimed, 1))), "step=pending");
        var waitingAgain = new Client(79);
        redirect(waitingAgain.post("register", signup(waitingAgain.csrf("register"), claimed, "New request")), "step=otp");
        String publicOtpPage = waitingAgain.get("register?step=otp").body();
        check(mailbox(claimed).size() == 1 && publicOtpPage.contains("Nếu yêu cầu đủ điều kiện")
                && !publicOtpPage.contains("Hồ sơ đang chờ nhà trường phê duyệt"), "Pending registration sends no mail or public status");
        long waitingId = count(db, "SELECT id FROM student_registration_requests WHERE email=?", claimed);
        sql(db, "INSERT INTO users(full_name,email,password_hash) SELECT 'Existing fixture',?,password_hash FROM users WHERE id=1", claimed);
        check(admin.post("admin/registrations", "csrf=" + adminCsrf + "&id=" + waitingId + "&action=approve&classId=1&studentCode=OLD001").statusCode() == 409,
                "Existing account created after OTP cannot be overwritten or linked");
        check(count(db, "SELECT COUNT(*) FROM users WHERE email=? AND full_name='Existing fixture' AND user_code IS NULL", claimed) == 1,
                "Approval conflict preserves the occupied account");

        String concurrentEmail = "race@example.invalid";
        var starts = concurrent(() -> newSignup(concurrentEmail, 73), () -> newSignup(concurrentEmail, 74));
        for (var start : starts) redirect(start, "step=otp");
        readyCode(db, concurrentEmail, 1);
        check(count(db, "SELECT COUNT(*) FROM student_registration_requests WHERE email=?", concurrentEmail) == 1
                && mailbox(concurrentEmail).size() == 1, "Concurrent registrations emit one draft and email");
        String rateEmail = "quota@example.invalid";
        var throttled = new Client(75);
        String quotaCsrf = throttled.csrf("register");
        redirect(throttled.post("register", signup(quotaCsrf, rateEmail, "Quota fixture")), "step=otp");
        for (int i = 1; i <= 5; i++) {
            readyCode(db, rateEmail, i);
            sql(db, "UPDATE account_otp_challenges SET requested_at=UTC_TIMESTAMP(3)-INTERVAL 61 SECOND WHERE email=?", rateEmail);
            redirect(throttled.post("register", "csrf=" + quotaCsrf + "&action=resend"), "step=otp");
        }
        check(mailbox(rateEmail).size() == 5, "Hourly email quota prevents sixth email");
        System.out.println("PASS registration OTP, cooldown, expiry, five failures, email quota, concurrent send/verify, CSRF, RBAC, XSS, SQL binding, duplicate email/code, approval rollback and audit");
    }

    private static String testReset(Connection db) throws Exception {
        sql(db, "UPDATE users SET email=? WHERE id=2", TEACHER);
        var oldTeacher = new Client(77);
        var oldTeacher2 = new Client(78);
        var student = new Client(79);
        check(oldTeacher.login(TEACHER, OLD_TEACHER) == 302 && oldTeacher2.login(TEACHER, OLD_TEACHER) == 302, "Legacy teacher multiple sessions");
        check(oldTeacher.get("admin/registrations").statusCode() == 403, "TEACHER cannot access registration queue");
        check(student.login("student.profile@test.invalid", "InitProfilePwd#2026-NewStu#1") == 302, "Student session for peer closure");
        seedExam(db);
        var recovery = new Client(80);
        String csrf = recovery.csrf("forgot-password");
        var unknown = new Client(81);
        var locked = new Client(82);
        var failed = new Client(83);
        var inactive = new Client(84);
        sql(db, "INSERT INTO users(full_name,email,password_hash,status) SELECT 'Fixture locked','locked@example.invalid',password_hash,'LOCKED' FROM users WHERE id=2");
        sql(db, "INSERT INTO users(full_name,email,password_hash,status) SELECT 'Fixture inactive','inactive@example.invalid',password_hash,'INACTIVE' FROM users WHERE id=2");
        sql(db, "INSERT INTO users(full_name,email,password_hash) SELECT 'Fixture fail','fail.smtp@example.invalid',password_hash FROM users WHERE id=2");
        sql(db, "INSERT INTO user_roles(user_id,role_id,assigned_at) SELECT id,3,UTC_TIMESTAMP(3) FROM users WHERE email IN ('locked@example.invalid','inactive@example.invalid','fail.smtp@example.invalid')");
        var legitimate = recovery.post("forgot-password", resetStart(csrf, TEACHER));
        for (var fixture : List.of(Map.entry(unknown, "unknown@example.invalid"), Map.entry(locked, "locked@example.invalid"),
                Map.entry(inactive, "inactive@example.invalid"), Map.entry(failed, "fail.smtp@example.invalid"))) {
            String token = fixture.getKey().csrf("forgot-password");
            var response = fixture.getKey().post("forgot-password", resetStart(token, fixture.getValue()));
            check(response.statusCode() == legitimate.statusCode() && location(response).equals(location(legitimate)), "Generic forgot-password response");
            check(fixture.getKey().get("forgot-password?step=otp").body().contains("Nếu yêu cầu đủ điều kiện"), "Generic OTP page");
        }
        await(() -> count(db, "SELECT COUNT(*) FROM account_otp_challenges WHERE email='fail.smtp@example.invalid' AND state='FAILED' AND otp_mac IS NULL") == 1,
                "Failed SMTP clears only the failed generation");
        check(mailbox("unknown@example.invalid").isEmpty() && mailbox("locked@example.invalid").isEmpty()
                && mailbox("inactive@example.invalid").isEmpty(), "No mail for nonexistent, locked or inactive users");
        var singleIp = new Client(88);
        String rateCsrf = singleIp.csrf("forgot-password");
        long bucketsBefore = count(db, "SELECT COUNT(*) FROM account_otp_rate_limits WHERE purpose='RESET_PASSWORD' AND operation='SEND' AND scope='EMAIL'");
        for (int i = 0; i <= 20; i++) redirect(singleIp.post("forgot-password", resetStart(rateCsrf, "ip" + i + "@example.invalid")), "step=otp");
        check(count(db, "SELECT COUNT(*) FROM account_otp_rate_limits WHERE purpose='RESET_PASSWORD' AND operation='SEND' AND scope='EMAIL'") == bucketsBefore + 20,
                "IP quota applies before creating further email buckets");
        String otp = readyCode(db, TEACHER, 1);
        check(recovery.post("forgot-password", verify(csrf, otp.equals("010101") ? "020202" : "010101")).statusCode() == 400, "Wrong recovery code denied");
        redirect(recovery.post("forgot-password", verify(csrf, otp)), "step=reset");
        check(!location(recovery.post("forgot-password", verify(csrf, otp))).contains("step=reset"), "Recovery OTP replay blocked");
        check(!unknown.get("forgot-password?step=reset").body().contains("Lưu mật khẩu mới"), "Reset grant cannot transfer between sessions");
        check(count(db, "SELECT COUNT(*) FROM password_reset_tokens WHERE user_id=2 AND used_at IS NULL AND LENGTH(token_hash)=64") == 1, "One hashed reset grant");
        var dashboard = new SocketObserver(); var viewer = new SocketObserver(); var camera = new SocketObserver();
        var dashboardWs = oldTeacher.socket("ws/teacher/proctoring/dashboard", dashboard);
        var senderWs = student.socket("ws/live/STUDENT/0/901", camera);
        camera.expect("CONFIG");
        senderWs.sendText("PING", true).get(5, TimeUnit.SECONDS);
        camera.expect("PONG");
        var viewerWs = oldTeacher.socket("ws/live/TEACHER/901/901", viewer);
        try {
            dashboard.expect("CONNECTED"); viewer.expect("CONFIG"); viewer.expect("START");
            String reset = "csrf=" + csrf + "&action=reset&password=" + enc(NEW_PASSWORD) + "&confirmation=" + enc(NEW_PASSWORD);
            sql(db, "CREATE TRIGGER fixture_rollback BEFORE INSERT ON audit_logs FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rollback'");
            try { check(recovery.post("forgot-password", reset).statusCode() == 503, "Reset fails on audit rollback"); }
            finally { sql(db, "DROP TRIGGER fixture_rollback"); }
            check(oldTeacher.get("teacher/profile").statusCode() == 200, "Rollback preserves old login");
            check(count(db, "SELECT COUNT(*) FROM password_reset_tokens WHERE user_id=2 AND used_at IS NULL") == 1, "Rollback preserves one-time grant");
            var responses = concurrent(() -> recovery.post("forgot-password", reset), () -> recovery.post("forgot-password", reset));
            check(responses.stream().filter(r -> r.statusCode() == 303 && location(r).endsWith("/login")).count() == 1, "Concurrent password reset changes password once");
            check(!location(recovery.post("forgot-password", reset)).endsWith("/login"), "Grant replay rejected");
            check(oldTeacher.get("teacher/profile").statusCode() == 302 && oldTeacher2.get("teacher/profile").statusCode() == 302, "All old sessions revoked");
            dashboard.closed.get(10, TimeUnit.SECONDS); viewer.closed.get(10, TimeUnit.SECONDS); camera.closed.get(10, TimeUnit.SECONDS);
        } finally { dashboardWs.abort(); viewerWs.abort(); senderWs.abort(); }
        check(count(db, "SELECT COUNT(*) FROM users WHERE id=2 AND email_verified_at IS NULL") == 1, "Legacy reset does not change verification state");
        check(new Client(85).login(TEACHER, OLD_TEACHER) == 401 && new Client(86).login(TEACHER, NEW_PASSWORD) == 302, "Only new password accepted");
        check(count(db, "SELECT COUNT(*) FROM password_reset_tokens WHERE user_id=2 AND used_at IS NOT NULL") == 1, "Reset marked used");
        check(count(db, "SELECT COUNT(*) FROM audit_logs WHERE target_id=2 AND action_code='USER_PASSWORD_RESET'") == 1, "Reset audit exactly once");
        check(count(db, "SELECT COUNT(*) FROM exam_attempts a JOIN attempt_questions q ON q.attempt_id=a.id JOIN attempt_answers ans ON ans.attempt_question_id=q.id WHERE a.id=901 AND a.status='IN_PROGRESS' AND ans.id=901") == 1,
                "Attempt and saved answer preserved while signaling peers closed");
        System.out.println("PASS generic recovery, IP quota, locked/inactive/missing accounts, SMTP rejection, concurrent one-time grant, rollback, legacy policy, all sessions, Dashboard WS and paired WebRTC signaling closure with attempt and answer intact");
        return student.sessionId();
    }

    private static void testExpiryAndRetention(Connection db) throws Exception {
        String email = "expired@example.invalid";
        sql(db, "INSERT INTO users(full_name,email,password_hash) SELECT 'Fixture expiry',?,password_hash FROM users WHERE id=2", email);
        sql(db, "INSERT INTO user_roles(user_id,role_id,assigned_at) SELECT id,3,UTC_TIMESTAMP(3) FROM users WHERE email=?", email);
        long id = count(db, "SELECT id FROM users WHERE email=?", email);
        var client = new Client(89);
        String token = client.csrf("forgot-password");
        redirect(client.post("forgot-password", resetStart(token, email)), "step=otp");
        redirect(client.post("forgot-password", verify(token, readyCode(db, email, 1))), "step=reset");
        sql(db, "UPDATE password_reset_tokens SET created_at=UTC_TIMESTAMP(3)-INTERVAL 7 MINUTE,expires_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE WHERE user_id=?", id);
        String reset = "csrf=" + token + "&action=reset&password=" + enc(PASSWORD) + "&confirmation=" + enc(PASSWORD);
        check(client.post("forgot-password", reset).statusCode() == 400, "Expired grant rejected");
        check(new Client(90).login(email, NEW_PASSWORD) == 302, "Expired grant leaves existing password working");
        sql(db, "UPDATE password_reset_tokens SET created_at=UTC_TIMESTAMP(3)-INTERVAL 2 DAY,expires_at=UTC_TIMESTAMP(3)-INTERVAL 25 HOUR WHERE user_id=?", id);
        sql(db, "UPDATE account_otp_challenges SET requested_at=UTC_TIMESTAMP(3)-INTERVAL 2 DAY,expires_at=UTC_TIMESTAMP(3)-INTERVAL 25 HOUR WHERE email=?", email);
        sql(db, "UPDATE student_registration_requests SET created_at=UTC_TIMESTAMP(3)-INTERVAL 2 DAY,purge_after=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE email='race@example.invalid'");
        new vn.edu.onlineexam.service.AccountLifecycleService(System.getenv("ACCOUNT_OTP_HMAC_SECRET")).purge();
        check(count(db, "SELECT COUNT(*) FROM password_reset_tokens WHERE user_id=?", id) == 0
                && count(db, "SELECT COUNT(*) FROM account_otp_challenges WHERE email=?", email) == 0
                && count(db, "SELECT COUNT(*) FROM student_registration_requests WHERE email='race@example.invalid'") == 0,
                "Retention removes old grant, challenge and pending draft");
        check(count(db, "SELECT COUNT(*) FROM audit_logs WHERE action_code='STUDENT_REGISTRATION_APPROVE'") == 1, "Retention preserves decision audit");
        System.out.println("PASS reset grant expiry and retention on scratch MySQL");
    }

    private static void seedExam(Connection db) throws SQLException {
        sql(db, "INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(901,1,2,'Reset test','PUBLISHED',25,50,JSON_OBJECT('webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','live',1)))");
        sql(db, "INSERT INTO exam_attempts(id,exam_id,student_id,attempt_no,started_at,deadline_at) VALUES(901,901,3,1,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 20 MINUTE)");
        sql(db, "INSERT INTO attempt_sessions(attempt_id,session_token_hash,opened_at,last_seen_at) SELECT 901,SHA2(CONCAT('901:',session_hash),256),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM login_sessions WHERE user_id=3 AND revoked_at IS NULL ORDER BY id DESC LIMIT 1");
        sql(db, "INSERT INTO question_banks(id,subject_id,owner_id,bank_name) VALUES(901,1,2,'Reset test')");
        sql(db, "INSERT INTO questions(id,bank_id,author_id,question_type,difficulty) VALUES(901,901,2,'SINGLE_CHOICE','EASY')");
        sql(db, "INSERT INTO question_versions(id,question_id,version_no,content,default_points,created_by) VALUES(901,901,1,'Question',1,2)");
        sql(db, "INSERT INTO exam_questions(id,exam_id,question_version_id,fixed_order,points) VALUES(901,901,901,1,1)");
        sql(db, "INSERT INTO attempt_questions(id,attempt_id,exam_question_id,display_order,points_snapshot) VALUES(901,901,901,1,1)");
        sql(db, "INSERT INTO attempt_answers(id,attempt_question_id,last_saved_at) VALUES(901,901,UTC_TIMESTAMP(3))");
    }

    private static HttpResponse<String> newSignup(String email, int ip) throws Exception {
        var client = new Client(ip);
        return client.post("register", signup(client.csrf("register"), email, "Fixture student"));
    }
    private static String signup(String csrf, String email, String name) {
        return "csrf=" + csrf + "&action=start&email=" + enc(email) + "&name=" + enc(name)
                + "&phone=0912345678&password=" + enc(PASSWORD) + "&confirmation=" + enc(PASSWORD);
    }
    private static String resetStart(String csrf, String email) { return "csrf=" + csrf + "&action=start&email=" + enc(email); }
    private static String verify(String csrf, String otp) { return "csrf=" + csrf + "&action=verify&otp=" + otp; }
    private static String readyCode(Connection db, String email, int number) throws Exception {
        await(() -> mailbox(email).size() == number && count(db, "SELECT COUNT(*) FROM account_otp_challenges WHERE email=? AND state='READY'", email) == 1,
                "Expected mail reached scratch sink");
        return mailbox(email).getLast();
    }
    private static List<String> mailbox(String email) throws Exception {
        var response = CONTROL.send(HttpRequest.newBuilder(sink.resolve("?email=" + enc(email))).timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + System.getenv("ACCOUNT_TEST_SINK_TOKEN")).GET().build(), HttpResponse.BodyHandlers.ofString());
        check(response.statusCode() == 200, "Scratch mailbox accessible");
        return response.body().lines().toList();
    }
    private static final HttpClient CONTROL = HttpClient.newHttpClient();
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String location(HttpResponse<String> response) { return response.headers().firstValue("Location").orElse(""); }
    private static void redirect(HttpResponse<String> response, String suffix) {
        check(response.statusCode() == 303 && location(response).endsWith(suffix), "Expected redirect to " + suffix + "; got HTTP " + response.statusCode());
    }
    private static <T> List<T> concurrent(Callable<T> one, Callable<T> two) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return one.call(); });
            var b = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return two.call(); });
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        }
    }
    private static PreparedStatement bind(Connection db, String command, Object... args) throws SQLException {
        var ps = db.prepareStatement(command);
        for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
        return ps;
    }
    private static void sql(Connection db, String command, Object... args) throws SQLException {
        try (var ps = bind(db, command, args)) { ps.executeUpdate(); }
    }
    private static long count(Connection db, String command, Object... args) throws SQLException {
        try (var ps = bind(db, command, args); var rs = ps.executeQuery()) { check(rs.next(), "Scratch row expected"); return rs.getLong(1); }
    }
    private static void await(Callable<Boolean> condition, String label) throws Exception {
        for (int i = 0; i < 60; i++) { if (condition.call()) return; Thread.sleep(200); }
        throw new AssertionError(label);
    }
    private static void check(boolean expected, String label) { if (!expected) throw new AssertionError(label); }
}
