import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.PasswordHasher;

/**
 * Dedicated integration, security, concurrency, browser, and restart-persistence verification
 * for My Profile & Account UI across ADMIN, TEACHER, and STUDENT on isolated scratch MySQL + Tomcat.
 */
public final class VerifyProfile {
    static URI base;
    static final String BASE_PASSWORD = "InitProfilePwd#2026";

    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("PROFILE CHECK FAILED: " + label);
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static final Pattern CSRF_PAT = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"");
    static final Pattern VERSION_PAT = Pattern.compile("name=\"version\" value=\"([^\"]+)\"");

    static String extract(Pattern pat, String html, String name) {
        var m = pat.matcher(html);
        check(m.find(), "Missing " + name + " in HTML");
        return m.group(1);
    }

    static final class Client {
        final HttpClient http;
        Client(int ipOctet) throws Exception {
            var jar = new java.net.CookieManager(null, java.net.CookiePolicy.ACCEPT_ALL);
            this.http = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .cookieHandler(jar)
                    .localAddress(InetAddress.getByName("127.0.0." + ipOctet))
                    .build();
        }

        HttpResponse<String> get(String path) throws Exception {
            return http.send(HttpRequest.newBuilder(base.resolve(path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        HttpResponse<String> post(String path, String form, boolean partial) throws Exception {
            var b = HttpRequest.newBuilder(base.resolve(path))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form));
            if (partial) b.header("X-Partial-Update", "crud-form");
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        int login(String email, String pwd) throws Exception {
            var page = get("login");
            String csrf = extract(CSRF_PAT, page.body(), "login csrf");
            return post("login", "csrf=" + enc(csrf) + "&email=" + enc(email) + "&password=" + enc(pwd), false).statusCode();
        }
    }

    public static void main(String[] args) throws Exception {
        String dbUrl = System.getenv("DB_URL");
        check(dbUrl != null && dbUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{4,5}/role_test_[0-9a-f]{32}\\?sslMode=REQUIRED"),
                "Scratch DB_URL required");
        int port = Integer.parseInt(args[0]);
        base = URI.create("http://127.0.0.1:" + port + "/online-exam/");
        var factory = ConnectionFactory.fromEnvironment();

        if (args.length > 1 && "restart".equals(args[1])) {
            verifyAfterRestart();
            return;
        }

        // 1. Seed isolated scratch database with ADMIN, TEACHER, STUDENT + Academic data (Class, Subject, Offering, Enrollment)
        try (Connection c = factory.open(); var st = c.createStatement()) {
            st.executeUpdate("INSERT INTO roles(id,role_code,role_name) VALUES (1,'ADMIN','Quản trị viên'),(2,'TEACHER','Giảng viên'),(3,'STUDENT','Sinh viên')");
            String hash = PasswordHasher.hash(BASE_PASSWORD.toCharArray());
            try (var ps = c.prepareStatement(
                    "INSERT INTO users(id,user_code,full_name,email,password_hash,phone) VALUES (?,?,?,?,?,?)")) {
                Object[][] rows = {
                    {1L, "AD2026001", "Lê Quản Trị Hệ Thống", "admin.profile@test.invalid", hash, "0900000001"},
                    {2L, "GV2026001", "PGS.TS Nguyễn Hoàng Nam", "teacher.profile@test.invalid", hash, "0900000002"},
                    {3L, "SV2026001", "Trần Thị Minh Ánh", "student.profile@test.invalid", hash, "0900000003"},
                    {4L, "SV2026002", "Phạm Văn Kiểm Bảo Mật", "sec.student@test.invalid", hash, "0900000004"}
                };
                for (var r : rows) {
                    for (int i = 0; i < r.length; i++) ps.setObject(i + 1, r[i]);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            st.executeUpdate("INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES (1,1,UTC_TIMESTAMP(3)),(2,2,UTC_TIMESTAMP(3)),(3,3,UTC_TIMESTAMP(3)),(4,3,UTC_TIMESTAMP(3))");
            st.executeUpdate("INSERT INTO subjects(id,subject_code,subject_name) VALUES (1,'IT101','Lập trình Web An Toàn')");
            st.executeUpdate("INSERT INTO classes(id,class_code,class_name,academic_year) VALUES (1,'CNTT01','Công nghệ thông tin 01','2026-2027')");
            st.executeUpdate("INSERT INTO class_students(class_id,student_id,joined_at,status) VALUES (1,3,UTC_TIMESTAMP(3),'ACTIVE')");
            st.executeUpdate("INSERT INTO course_offerings(id,subject_id,class_id,teacher_id,academic_year,semester,status) VALUES (1,1,1,2,'2026-2027','1','ACTIVE')");
            st.executeUpdate("INSERT INTO course_enrollments(offering_id,student_id,enrolled_at,status) VALUES (1,3,UTC_TIMESTAMP(3),'ENROLLED')");
        }

        // 2. Guest redirects & CSRF enforcement
        Client guest = new Client(60);
        for (String route : List.of("admin/profile", "teacher/profile", "student/profile")) {
            var getRes = guest.get(route);
            check(getRes.statusCode() == 302 && getRes.headers().firstValue("Location").orElse("").endsWith("/login"),
                    "Guest GET redirect for " + route);
            check(guest.post(route, "", true).statusCode() == 403, "Guest POST missing CSRF " + route);
            check(guest.post(route, "csrf=wrong", true).statusCode() == 403, "Guest POST invalid CSRF " + route);
        }
        System.out.println("PASS Profile guest redirects and unauthenticated CSRF rejection");

        // 3. Cross-role RBAC, CSP/Referrer headers, no sensitive leaks, IDOR/Mass-Assignment, Malicious Avatar URLs, XSS & Concurrency
        Client admin = new Client(61);
        Client teacher = new Client(62);
        Client secStudent = new Client(63);
        Client secStudentSession2 = new Client(64);
        check(admin.login("admin.profile@test.invalid", BASE_PASSWORD) == 302, "admin login");
        check(teacher.login("teacher.profile@test.invalid", BASE_PASSWORD) == 302, "teacher login");
        check(secStudent.login("sec.student@test.invalid", BASE_PASSWORD) == 302, "secStudent login #1");
        check(secStudentSession2.login("sec.student@test.invalid", BASE_PASSWORD) == 302, "secStudent login #2");
        check(new Client(65).login("AD2026001", BASE_PASSWORD) == 401, "User code does not replace login email");

        check(secStudent.get("admin/profile").statusCode() == 403, "STUDENT denied /admin/profile");
        check(secStudent.get("teacher/profile").statusCode() == 403, "STUDENT denied /teacher/profile");
        check(teacher.get("admin/profile").statusCode() == 403, "TEACHER denied /admin/profile");
        check(teacher.get("student/profile").statusCode() == 403, "TEACHER denied /student/profile");
        check(admin.get("student/profile").statusCode() == 403, "ADMIN-only denied /student/profile");
        check(admin.get("teacher/profile").statusCode() == 403, "ADMIN-only denied /teacher/profile");

        var stPage = secStudent.get("student/profile");
        check(stPage.statusCode() == 200, "STUDENT /student/profile 200");
        var withTargetId = secStudent.get("student/profile?userId=1");
        check(withTargetId.statusCode() == 200 && withTargetId.body().contains("sec.student@test.invalid")
                && !withTargetId.body().contains("admin.profile@test.invalid"), "Profile GET ignores target ID");
        check(stPage.headers().firstValue("Content-Security-Policy").orElse("").contains("img-src 'self' https:"), "CSP header");
        check("no-referrer".equalsIgnoreCase(stPage.headers().firstValue("Referrer-Policy").orElse("")), "Referrer-Policy no-referrer");
        check("nosniff".equalsIgnoreCase(stPage.headers().firstValue("X-Content-Type-Options").orElse("")), "nosniff");
        check(stPage.headers().firstValue("Cache-Control").orElse("").contains("no-store"), "Cache-Control no-store");
        check(!Pattern.compile("password_hash|pbkdf2-sha256|session_hash|sessionRef", Pattern.CASE_INSENSITIVE)
                .matcher(stPage.body()).find(), "Zero sensitive hash/session disclosure in HTML");

        String csrf = extract(CSRF_PAT, stPage.body(), "profile csrf");
        String ver = extract(VERSION_PAT, stPage.body(), "profile version");

        // CSRF wrong token on authenticated session -> 403
        check(secStudent.post("student/profile", "csrf=bad&action=profile&version=" + enc(ver) + "&name=Test", true).statusCode() == 403,
                "Wrong CSRF rejected 403");

        // IDOR & Mass Assignment attempts -> 400 Bad Request, admin/other rows untouched!
        for (String tampered : List.of(
                "&id=1",
                "&userId=1",
                "&role=ADMIN",
                "&roles=ADMIN",
                "&status=LOCKED",
                "&code=AD2026001",
                "&email=admin.profile@test.invalid",
                "&passwordHash=x")) {
            var res = secStudent.post("student/profile",
                    "csrf=" + enc(csrf) + "&action=profile&version=" + enc(ver) + "&name=Tamper" + tampered, true);
            check(res.statusCode() == 400, "Mass assignment/IDOR field rejected 400: " + tampered + " got " + res.statusCode());
        }

        // Malicious Avatar URLs -> 400 Bad Request
        for (String badUrl : List.of(
                "javascript:alert(1)",
                "JAVASCRIPT:alert(document.cookie)",
                "data:image/svg+xml;base64,PHN2ZyBvbmxvYWQ9YWxlcnQoMSk+PC9zdmc+",
                "vbscript:msgbox(1)",
                "http://example.com/insecure.png",
                "file:///C:/Windows/win.ini",
                "//evil.example/protocol-relative.png",
                "https://user:secret@evil.example/avatar.png",
                "https://evil.example/a.png\"><script>alert(1)</script>",
                "https://evil.example/" + "a".repeat(500))) {
            var res = secStudent.post("student/profile",
                    "csrf=" + enc(csrf) + "&action=profile&version=" + enc(ver)
                    + "&name=SafeName&phone=0901112222&avatarUrl=" + enc(badUrl), true);
            check(res.statusCode() == 400, "Malicious avatar URL rejected 400: " + badUrl + " got " + res.statusCode());
        }
        System.out.println("PASS Profile RBAC, CSP/Referrer headers, IDOR/mass-assignment rejection, and malicious Avatar URL blocking");

        // XSS escaping in full_name + Concurrent Update (Optimistic Locking: 1x204 + 1x409)
        String csrf2 = extract(CSRF_PAT, secStudentSession2.get("student/profile").body(), "csrf2");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return secStudent.post("student/profile",
                        "csrf=" + enc(csrf) + "&action=profile&version=" + enc(ver)
                        + "&name=" + enc("<script>window.__xss=1</script> Phạm Bảo Mật")
                        + "&phone=0909998888&avatarUrl=", true).statusCode();
            }));
            futures.add(pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return secStudentSession2.post("student/profile",
                        "csrf=" + enc(csrf2) + "&action=profile&version=" + enc(ver)
                        + "&name=" + enc("Đồng Thời Cạnh Tranh")
                        + "&phone=0907776666&avatarUrl=", true).statusCode();
            }));
            Set<Integer> codes = Set.of(futures.get(0).get(), futures.get(1).get());
            check(codes.equals(Set.of(204, 409)), "Concurrent profile update expected {204, 409}, got " + codes);
        }

        // Force XSS payload write with fresh version and verify HTML escaping
        String freshVer = extract(VERSION_PAT, secStudent.get("student/profile").body(), "fresh version");
        check(secStudent.post("student/profile",
                "csrf=" + enc(csrf) + "&action=profile&version=" + enc(freshVer)
                + "&name=" + enc("<b>XSS</b> & <script>alert(1)</script>")
                + "&phone=0909998888&avatarUrl=", true).statusCode() == 204, "XSS literal name save");
        String rendered = secStudent.get("student/profile").body();
        check(rendered.contains("&lt;b&gt;XSS&lt;/b&gt; &amp; &lt;script&gt;alert(1)&lt;/script&gt;")
                && !rendered.contains("<script>alert(1)</script>"), "XSS escaped in profile & sidebar");

        // Verify password change revokes other active sessions of the same user while keeping current session active!
        String newSecPwd = "UpdatedSecPwd#2026!";
        check(secStudent.post("student/profile",
                "csrf=" + enc(csrf) + "&action=password&currentPassword=" + enc(BASE_PASSWORD)
                + "&newPassword=" + enc(BASE_PASSWORD) + "&confirmPassword=" + enc(BASE_PASSWORD), true).statusCode() == 400,
                "Same password rejected 400");
        check(secStudent.post("student/profile",
                "csrf=" + enc(csrf) + "&action=password&currentPassword=" + enc(BASE_PASSWORD)
                + "&newPassword=short&confirmPassword=short", true).statusCode() == 400,
                "Short password <12 rejected 400");
        check(secStudent.post("student/profile",
                "csrf=" + enc(csrf) + "&action=password&currentPassword=" + enc(BASE_PASSWORD)
                + "&newPassword=" + enc(newSecPwd) + "&confirmPassword=" + enc(newSecPwd + "x"), true).statusCode() == 400,
                "Mismatched confirm rejected 400");
        check(secStudent.post("student/profile",
                "csrf=" + enc(csrf) + "&action=password&currentPassword=" + enc(BASE_PASSWORD)
                + "&newPassword=" + enc(newSecPwd) + "&confirmPassword=" + enc(newSecPwd), true).statusCode() == 204,
                "Valid password change 204");

        // Current session stays active; second session of same user is immediately revoked (302 -> /login)!
        check(secStudent.get("student/profile").statusCode() == 200, "Current session remains active after password change");
        var revokedRes = secStudentSession2.get("student/profile");
        check(revokedRes.statusCode() == 302 && revokedRes.headers().firstValue("Location").orElse("").endsWith("/login"),
                "Other session of same user revoked on password change");

        // Verify Admin row (id=1) was never modified by any student request
        try (Connection c = factory.open();
             var ps = c.prepareStatement("SELECT full_name, user_code FROM users WHERE id=1");
             var rs = ps.executeQuery()) {
            check(rs.next() && "Lê Quản Trị Hệ Thống".equals(rs.getString(1)) && "AD2026001".equals(rs.getString(2)),
                    "Admin row untouched by student tampering");
        }
        System.out.println("PASS Profile concurrent optimistic locking (204/409), XSS escaping, and multi-session revocation on password change");

        // 4. Launch real headless Edge E2E across STUDENT, TEACHER, and ADMIN (390px & 1280px + Screenshots)
        var proc = new ProcessBuilder("node", "scripts/verify-profile-browser.mjs")
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        try (var out = proc.outputWriter()) {
            out.write("{\"base\":\"" + base + "\",\"password\":\"" + BASE_PASSWORD
                    + "\",\"screenshotDir\":\"target/screenshots-profile\"}");
        }
        if (!proc.waitFor(180, TimeUnit.SECONDS)) {
            var desc = proc.descendants().toList();
            proc.destroyForcibly();
            desc.forEach(ProcessHandle::destroyForcibly);
            throw new AssertionError("verify-profile-browser timeout");
        }
        check(proc.exitValue() == 0, "verify-profile-browser exit 0");

        // Routine profile changes leave no audit entries. Password changes remain auditable.
        try (Connection c = factory.open();
             var st = c.createStatement();
             var rs = st.executeQuery("""
                 SELECT COUNT(DISTINCT CASE WHEN action_code='USER_PASSWORD_CHANGE' THEN action_code END),
                        COUNT(CASE WHEN action_code IN ('USER_SELF_PROFILE_UPDATE','USER_AVATAR_CLEAR') THEN 1 END)
                 FROM audit_logs
                 """)) {
            check(rs.next() && rs.getInt(1) == 1 && rs.getInt(2) == 0, "Only password change creates a profile audit entry");
        }
        System.out.println("PASS My Profile pre-restart suite complete");
    }

    private static void verifyAfterRestart() throws Exception {
        // Verify old password fails (401) and new passwords + updated profiles/avatars survived Tomcat restart!
        Client stu = new Client(71);
        check(stu.login("student.profile@test.invalid", BASE_PASSWORD) == 401, "Old student password rejected after restart");
        check(stu.login("student.profile@test.invalid", BASE_PASSWORD + "-NewStu#1") == 302, "New student password accepted after restart");
        String stuProfile = stu.get("student/profile").body();
        check(stuProfile.contains("Trần Thị Minh Ánh (Đã cập nhật)")
                && stuProfile.contains("0912345678")
                && stuProfile.contains("https://127.0.0.1:"), "Student updated name, phone & HTTPS avatar persisted after restart");

        Client tch = new Client(72);
        check(tch.login("teacher.profile@test.invalid", BASE_PASSWORD + "-NewTch#2") == 302, "New teacher password accepted after restart");
        check(tch.get("teacher/profile").body().contains("PGS.TS Nguyễn Hoàng Nam — Khoa CNTT"),
                "Teacher updated profile persisted after restart");

        Client adm = new Client(73);
        check(adm.login("admin.profile@test.invalid", BASE_PASSWORD + "-NewAdm#3") == 302, "New admin password accepted after restart");
        check(adm.get("admin/profile").body().contains("Lê Quản Trị Hệ Thống Cấp Cao"),
                "Admin updated profile persisted after restart");

        System.out.println("PASS My Profile data, avatar URL, and changed passwords persisted across Tomcat restart");
    }
}
