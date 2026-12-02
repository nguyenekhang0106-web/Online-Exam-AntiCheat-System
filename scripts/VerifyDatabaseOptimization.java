import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import vn.edu.onlineexam.dao.ExamAssignmentDao.Scope;
import vn.edu.onlineexam.dao.NotificationDao;
import vn.edu.onlineexam.dao.ProctoringWarningDao;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.model.QuestionCatalog.Answer;
import vn.edu.onlineexam.model.QuestionCatalog.Draft;
import vn.edu.onlineexam.model.QuestionCatalog.Module;
import vn.edu.onlineexam.model.SubjectPage;
import vn.edu.onlineexam.model.UserDirectory.Profile;
import vn.edu.onlineexam.model.WarningRule;
import vn.edu.onlineexam.service.AccountProfileService;
import vn.edu.onlineexam.service.AttemptContactService;
import vn.edu.onlineexam.service.AttemptService;
import vn.edu.onlineexam.service.ClassManagementService;
import vn.edu.onlineexam.service.DatabaseCleanupService;
import vn.edu.onlineexam.service.EnrollmentManagementService;
import vn.edu.onlineexam.service.ExamService;
import vn.edu.onlineexam.service.JdbcUnitOfWork;
import vn.edu.onlineexam.service.OfferingManagementService;
import vn.edu.onlineexam.service.ProctoringService;
import vn.edu.onlineexam.service.QuestionBankService;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.service.SubjectManagementService;
import vn.edu.onlineexam.service.UserManagementService;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.PasswordHasher;

/**
 * Fast, targeted verification of V14 indexes, EXPLAIN plans, audit_logs write reduction,
 * autosave answer revisions, immediate logout revocation, duplicate write protection,
 * and 60-minute batch retention cleanup on an isolated scratch MySQL + Tomcat instance.
 */
public final class VerifyDatabaseOptimization {
    private static final String PWD = "OptVerifyPwd#2026";
    private static final Pattern CSRF_PAT = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"");

    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("DB OPTIMIZATION CHECK FAILED: " + label);
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static void sql(Connection c, String statement, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(statement)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }

    static long scalar(Connection c, String query, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(query)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (var rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static String explainTree(Connection c, String query, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("EXPLAIN FORMAT=TREE " + query)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (var rs = ps.executeQuery()) {
                var sb = new StringBuilder();
                while (rs.next()) sb.append(rs.getString(1)).append('\n');
                return sb.toString();
            }
        }
    }

    static final class HttpSessionClient {
        final URI base;
        final HttpClient http;

        HttpSessionClient(URI base, int ipOctet) throws Exception {
            this.base = base;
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

        HttpResponse<String> post(String path, String form) throws Exception {
            return http.send(HttpRequest.newBuilder(base.resolve(path))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(form))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        String csrf(String path) throws Exception {
            var m = CSRF_PAT.matcher(get(path).body());
            check(m.find(), "Missing CSRF token on " + path);
            return m.group(1);
        }
    }

    public static void main(String[] args) throws Exception {
        String dbUrl = System.getenv("DB_URL");
        check(dbUrl != null && dbUrl.contains("opt_test_"), "Isolated scratch DB_URL required");
        int port = Integer.parseInt(args[0]);
        URI base = URI.create("http://127.0.0.1:" + port + "/online-exam/");
        var factory = ConnectionFactory.fromEnvironment();
        var jdbc = new JdbcUnitOfWork(factory);

        try (Connection c = factory.open()) {
            // 1. Seed base roles & admin account
            sql(c, "INSERT INTO roles(id,role_code,role_name) VALUES (1,'ADMIN','Quản trị'),(2,'TEACHER','Giảng viên'),(3,'STUDENT','Sinh viên')");
            String hash = PasswordHasher.hash(PWD.toCharArray());
            sql(c, "INSERT INTO users(id,user_code,full_name,email,password_hash,status,email_verified_at) VALUES (1,'ADM01','Admin One','admin@test.local',?,'ACTIVE',UTC_TIMESTAMP(3))", hash);
            sql(c, "INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES (1,1,UTC_TIMESTAMP(3))");
            String adminSession = "a".repeat(64);
            sql(c, "INSERT INTO login_sessions(user_id,session_hash,last_seen_at,expires_at) VALUES (1,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 8 HOUR)", adminSession);

            var adminActor = new AuthUser(1L, Set.of("ADMIN"), "Admin One", null);
            var userSvc = new UserManagementService(jdbc);
            long teacherId = userSvc.create(adminActor, new Profile("Teacher One", "teacher@test.local", "GV01", "0901111111"), PWD.toCharArray(), PWD.toCharArray(), "TEACHER");
            long studentId = userSvc.create(adminActor, new Profile("Student One", "student@test.local", "SV01", "0902222222"), PWD.toCharArray(), PWD.toCharArray(), "STUDENT");

            // Security logs (USER_CREATE, ROLE_GRANT_*) ARE written; routine profile updates are NOT
            long securityAudits = scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('USER_CREATE','ROLE_GRANT_TEACHER','ROLE_GRANT_STUDENT')");
            check(securityAudits == 4, "Security user/role creation logs must be recorded");
            var studentDetail = userSvc.detail(adminActor, studentId);
            userSvc.update(adminActor, studentId, new Profile("Student One Updated", "student@test.local", "SV01", "0902222333"), studentDetail.version().toString());
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code='USER_PROFILE_UPDATE'") == 0, "Routine admin profile update must not bloat audit_logs");

            String teacherSession = "b".repeat(64);
            String studentSession = "c".repeat(64);
            sql(c, "INSERT INTO login_sessions(user_id,session_hash,last_seen_at,expires_at) VALUES (?, ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)+INTERVAL 8 HOUR)", teacherId, teacherSession);
            sql(c, "INSERT INTO login_sessions(user_id,session_hash,last_seen_at,expires_at) VALUES (?, ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)+INTERVAL 8 HOUR)", studentId, studentSession);

            var studentActor = new AuthUser(studentId, Set.of("STUDENT"), "Student One Updated", null);
            var profileSvc = new AccountProfileService(jdbc);
            var viewedProfile = profileSvc.view(studentActor, "STUDENT");
            profileSvc.updateProfile(studentActor, studentSession, "Student One Self", "0909999999", "https://example.com/avatar.png", false, viewedProfile.version().toString());
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('USER_SELF_PROFILE_UPDATE','USER_AVATAR_CLEAR')") == 0,
                    "Routine self profile update must not bloat audit_logs");

            // 2. Verify Academic & Question Bank CRUD uses version_stamp without routine audit_logs writes
            var subjectSvc = new SubjectManagementService(jdbc);
            long subjectId = subjectSvc.create(adminActor, adminSession, new SubjectPage.Input("IT101", "Cơ sở dữ liệu", "Môn học test"));
            var subBefore = subjectSvc.detail(adminActor, SubjectPage.Scope.ADMIN, subjectId);
            subjectSvc.change(adminActor, adminSession, subjectId, subBefore.getUpdatedAt(), new SubjectPage.Input("IT101", "Cơ sở dữ liệu nâng cao", "Updated"), false);
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('SUBJECT_CREATE','SUBJECT_UPDATE')") == 0, "Subject create/update skipped in audit_logs");

            long archiveSubId = subjectSvc.create(adminActor, adminSession, new SubjectPage.Input("IT102", "Môn lưu trữ", null));
            var archiveSubBefore = subjectSvc.detail(adminActor, SubjectPage.Scope.ADMIN, archiveSubId);
            subjectSvc.change(adminActor, adminSession, archiveSubId, archiveSubBefore.getUpdatedAt(), null, true);
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code='SUBJECT_ARCHIVE' AND target_id=?", archiveSubId) == 1, "Subject archive kept as normal audit log");

            var classSvc = new ClassManagementService(jdbc);
            long classId = classSvc.save(adminActor, adminSession, null, null, "22TCLC1", "Lớp CNTT 1", "2025-2026");
            var clsBefore = classSvc.detail(adminActor, SubjectPage.Scope.ADMIN, classId);
            classSvc.membership(adminActor, adminSession, classId, clsBefore.getUpdatedAt(), studentId, "join");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('CLASS_CREATE','CLASS_UPDATE','CLASS_JOIN')") == 0, "Routine class create/join skipped in audit_logs");

            var offeringSvc = new OfferingManagementService(jdbc);
            long offeringId = offeringSvc.create(adminActor, adminSession, subjectId, classId, teacherId, "2025-2026", "1");
            var offeringRow = offeringSvc.detail(adminActor, SubjectPage.Scope.ADMIN, offeringId);
            check(offeringRow.version() == 1L, "Offering initial version_stamp = 1");
            offeringSvc.change(adminActor, adminSession, offeringId, offeringRow.version(), teacherId, false);
            check(offeringSvc.detail(adminActor, SubjectPage.Scope.ADMIN, offeringId).version() == 2L, "Offering version_stamp incremented on assign");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('OFFERING_CREATE','OFFERING_ASSIGN')") == 0, "Routine offering CRUD skipped in audit_logs");

            var enrollSvc = new EnrollmentManagementService(jdbc);
            enrollSvc.change(adminActor, adminSession, offeringId, studentId, "ENROLLED");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code='ENROLLED'") == 0, "Routine enrollment create skipped in audit_logs");

            var teacherActor = new AuthUser(teacherId, Set.of("TEACHER"), "Teacher One", null);
            var teacherAccess = new Access(teacherActor, "TEACHER", teacherSession);
            var qbSvc = new QuestionBankService(jdbc);
            long topicId = qbSvc.topic(teacherAccess, 0, 0, subjectId, null, "SQL", "Tối ưu SQL", 1);
            long topicStamp = ((Number) qbSvc.detail(teacherAccess, Module.topics, topicId).row().get("stamp")).longValue();
            check(topicStamp == 1L, "Topic initial version_stamp = 1");
            qbSvc.topic(teacherAccess, topicId, topicStamp, subjectId, null, "SQL", "Tối ưu SQL & Index", 1);
            check(((Number) qbSvc.detail(teacherAccess, Module.topics, topicId).row().get("stamp")).longValue() == 2L, "Topic version_stamp incremented");

            long bankId = qbSvc.bank(teacherAccess, 0, 0, subjectId, "Ngân hàng CSDL", "Test", "PRIVATE");
            String saveKey = "save-" + UUID.randomUUID();
            var draft = new Draft(bankId, topicId, "SINGLE_CHOICE", "MEDIUM", "Chỉ mục nào tối ưu truy vấn khoảng?", null,
                    new BigDecimal("5.00"), List.of(new Answer("B-Tree Index", true), new Answer("Full Scan", false)));
            long q1 = qbSvc.question(teacherAccess, 0, 0, draft, null, null, null, saveKey);
            long q1Replay = qbSvc.question(teacherAccess, 0, 0, draft, null, null, null, saveKey);
            check(q1 == q1Replay, "Question saveKey idempotency preserved via question_versions");
            long q1Stamp = ((Number) qbSvc.detail(teacherAccess, Module.questions, q1).row().get("stamp")).longValue();
            qbSvc.transition(teacherAccess, q1, q1Stamp, "PUBLISHED");

            var draft2 = new Draft(bankId, topicId, "MULTIPLE_CHOICE", "MEDIUM", "Chọn các bảng cần giữ nguyên lịch sử thi:", null,
                    new BigDecimal("5.00"), List.of(new Answer("exam_attempts", true), new Answer("attempt_answers", true), new Answer("expired OTP", false)));
            long q2 = qbSvc.question(teacherAccess, 0, 0, draft2);
            long q2Stamp = ((Number) qbSvc.detail(teacherAccess, Module.questions, q2).row().get("stamp")).longValue();
            qbSvc.transition(teacherAccess, q2, q2Stamp, "PUBLISHED");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('TOPIC_CREATE','TOPIC_UPDATE','BANK_CREATE','BANK_UPDATE','QUESTION_CREATE','QUESTION_REVISE')") == 0,
                    "Question bank routine CRUD skipped in audit_logs");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code='QUESTION_PUBLISHED'") == 2, "Question publication kept as audit log");

            // 3. Draft exam CRUD skips audit_logs while EXAM_PUBLISHED & EXAM_ASSIGN ARE audited
            var examSvc = new ExamService(jdbc);
            var cfg = new ExamService.Config("Đề kiểm tra tối ưu DB", 30, 3, new BigDecimal("50.00"), "Hướng dẫn", false, false,
                    "HIGHEST", "IMMEDIATE", "NEVER", null, "FIXED", null);
            long examId = examSvc.create(teacherAccess, subjectId, cfg);
            var detail = examSvc.detail(teacherAccess, examId, "", "", "");
            long stamp = ((Number) detail.exam().get("stamp")).longValue();
            check(stamp == 1L, "Draft exam initial stamp = 1");
            long v1 = ((Number) qbSvc.detail(teacherAccess, Module.questions, q1).row().get("version_id")).longValue();
            long v2 = ((Number) qbSvc.detail(teacherAccess, Module.questions, q2).row().get("version_id")).longValue();
            stamp = examSvc.item(teacherAccess, examId, stamp, "add", v1, 1, new BigDecimal("5.00"));
            stamp = examSvc.item(teacherAccess, examId, stamp, "add", v2, 2, new BigDecimal("5.00"));
            stamp = examSvc.enforcement(teacherAccess, examId, stamp, true, 2, new BigDecimal("2.00"),
                    Map.of(WarningRule.WINDOW_BLUR, WarningRule.Mode.OFFICIAL, WarningRule.PASTE_ATTEMPT, WarningRule.Mode.OFFICIAL));
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('EXAM_CREATE','EXAM_EDIT','EXAM_ITEM_ADD','EXAM_ENFORCEMENT')") == 0,
                    "Draft exam edits skipped in audit_logs");

            // Stale stamp must be rejected
            boolean staleExamRejected = false;
            try {
                examSvc.transition(teacherAccess, examId, stamp - 1, "PUBLISHED");
            } catch (IllegalStateException expected) {
                staleExamRejected = true;
            }
            check(staleExamRejected, "Stale exam version_stamp rejected");

            stamp = examSvc.transition(teacherAccess, examId, stamp, "PUBLISHED");
            var now = LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0);
            stamp = examSvc.assign(teacherAccess, examId, stamp, "assign", Scope.COURSE, offeringId, now.minusMinutes(5), now.plusHours(2), 3, true);
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE target_type='exams' AND target_id=? AND action_code IN ('EXAM_PUBLISHED','EXAM_ASSIGN')", examId) == 2,
                    "Exam publish and assignment must be audited");

            // 4. Autosave (attempt_answers.revision), Heartbeat, Warnings, Duplicate Guards & Grading
            var studentAccess = new Access(studentActor, "STUDENT", studentSession);
            var attemptSvc = new AttemptService(jdbc);
            var contactSvc = new AttemptContactService(jdbc);
            var proctorSvc = new ProctoringService(jdbc);

            long attemptId = attemptSvc.start(studentAccess, examId, 0, false);
            check(scalar(c, "SELECT COUNT(*) FROM exam_attempts WHERE id=? AND grant_scope='COURSE' AND grant_id IS NOT NULL", attemptId) == 1,
                    "grant_scope and grant_id stored on exam_attempts");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE target_type='exam_attempts' AND target_id=? AND action_code='ATTEMPT_START'", attemptId) == 1,
                    "ATTEMPT_START recorded in audit_logs");

            var paper = attemptSvc.paper(studentAccess, attemptId);
            check(paper.items().size() == 2, "Paper has 2 questions");
            long aq1 = ((Number) paper.items().get(0).question().get("id")).longValue();
            long aq2 = ((Number) paper.items().get(1).question().get("id")).longValue();
            check(((Number) paper.items().get(0).question().get("revision")).longValue() == 0L, "Unanswered revision starts at 0");

            long q1CorrectOpt = paper.items().get(0).options().stream()
                    .filter(o -> "B-Tree Index".equals(o.get("option_content")))
                    .mapToLong(o -> ((Number) o.get("id")).longValue()).findFirst().orElseThrow();
            long q1WrongOpt = paper.items().get(0).options().stream()
                    .filter(o -> !"B-Tree Index".equals(o.get("option_content")))
                    .mapToLong(o -> ((Number) o.get("id")).longValue()).findFirst().orElseThrow();
            List<Long> q2CorrectOpts = paper.items().get(1).options().stream()
                    .filter(o -> !"expired OTP".equals(o.get("option_content")))
                    .map(o -> ((Number) o.get("id")).longValue()).toList();

            long rev1 = attemptSvc.save(studentAccess, attemptId, aq1, 0L, Set.of(q1WrongOpt));
            check(rev1 == 1L, "First save sets attempt_answers.revision = 1");
            long revNoOp = attemptSvc.save(studentAccess, attemptId, aq1, rev1, Set.of(q1WrongOpt));
            check(revNoOp == 1L, "Idempotent unchanged save returns existing revision without write");
            long rev2 = attemptSvc.save(studentAccess, attemptId, aq1, rev1, Set.of(q1CorrectOpt));
            check(rev2 == 2L, "Second distinct save increments attempt_answers.revision = 2");

            boolean staleRevisionRejected = false;
            try {
                attemptSvc.save(studentAccess, attemptId, aq1, 0L, Set.of(q1WrongOpt));
            } catch (IllegalStateException expected) {
                staleRevisionRejected = true;
            }
            check(staleRevisionRejected, "Stale answer revision rejected");

            var startSave = new CountDownLatch(1);
            try (var workers = Executors.newFixedThreadPool(2)) {
                var races = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
                for (Set<Long> selection : List.of(Set.of(q1WrongOpt), Set.<Long>of())) {
                    races.add(workers.submit(() -> {
                        if (!startSave.await(5, TimeUnit.SECONDS)) throw new AssertionError("Autosave race did not start");
                        try { return attemptSvc.save(studentAccess, attemptId, aq1, rev2, selection); }
                        catch (IllegalStateException stale) { return -1L; }
                    }));
                }
                startSave.countDown();
                check(Set.of(races.getFirst().get(8, TimeUnit.SECONDS), races.getLast().get(8, TimeUnit.SECONDS)).equals(Set.of(3L, -1L)),
                        "Exactly one concurrent autosave wins a shared revision");
            }
            check(attemptSvc.save(studentAccess, attemptId, aq1, 3L, Set.of(q1CorrectOpt)) == 4L, "Restore correct fixture answer");
            System.out.println("PASS concurrent autosave writes one revision and rejects stale caller");

            long revQ2 = attemptSvc.save(studentAccess, attemptId, aq2, 0L, Set.copyOf(q2CorrectOpts));
            check(revQ2 == 1L, "Multi-choice batch save sets revision = 1");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE action_code='ATTEMPT_SAVE' OR target_type='attempt_questions'") == 0,
                    "Zero ATTEMPT_SAVE rows written to audit_logs");

            contactSvc.heartbeat(attemptId, studentSession);

            // Duplicate proctoring_events, warnings & notifications check
            String evKey = UUID.randomUUID().toString();
            LocalDateTime evTime = LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0);
            var r1 = proctorSvc.receive(studentAccess, attemptId, evKey, "WINDOW_BLUR", evTime);
            var rDup = proctorSvc.receive(studentAccess, attemptId, evKey, "WINDOW_BLUR", evTime);
            check(r1.created() && !r1.forced() && !rDup.created(), "Duplicate proctoring event key deduplicated");
            check(scalar(c, "SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND client_event_id=?", attemptId, evKey) == 1,
                    "Single proctoring_events row stored");
            check(scalar(c, "SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?", attemptId) == 1,
                    "Single proctoring_warnings row stored");
            check(scalar(c, "SELECT COUNT(*) FROM notifications WHERE recipient_id=?", studentId) == 1,
                    "Single warning notification stored");

            // Direct duplicate warning call on same source_event_id must NOT create an orphan notification
            long dupWarn = new ProctoringWarningDao().record(c, attemptId, studentId, "WINDOW_BLUR", evKey, 0, true);
            check(dupWarn == 0 && scalar(c, "SELECT COUNT(*) FROM notifications WHERE recipient_id=?", studentId) == 1,
                    "Duplicate warning attempt creates 0 orphan notifications");

            // Claim & acknowledge warning -> marks notification read_at
            var claimed = proctorSvc.delivery(studentAccess, attemptId, null);
            String claimToken = (String) claimed.get("token");
            check(claimToken != null, "Warning claimed");
            proctorSvc.delivery(studentAccess, attemptId, claimToken);
            check(scalar(c, "SELECT COUNT(*) FROM notifications WHERE recipient_id=? AND read_at IS NOT NULL", studentId) == 1,
                    "Acknowledging warning marks linked notification read_at");

            // NotificationDao general deduplication check
            var notifDao = new NotificationDao();
            long n1 = notifDao.createDeduplicated(c, studentId, "SYSTEM", "Thông báo hệ thống", "Nội dung test trùng", "/student/home", "SYS:1", 60);
            long n2 = notifDao.createDeduplicated(c, studentId, "SYSTEM", "Thông báo hệ thống", "Nội dung test trùng", "/student/home", "SYS:1", 60);
            long n3 = notifDao.createDeduplicated(c, studentId, "SYSTEM", "Thông báo hệ thống", "Nội dung test trùng", "/student/home", null, 60);
            check(n1 == n2 && n1 == n3, "NotificationDao suppresses both key-based and window-based duplicates");

            // Submit attempt and verify grading + ATTEMPT_SUBMIT audit
            attemptSvc.submit(studentAccess, attemptId, false);
            check(scalar(c, "SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED' AND total_score=10.00 AND passed=1", attemptId) == 1,
                    "Submitted attempt graded accurately (10.00 / 10.00)");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE target_type='exam_attempts' AND target_id=? AND action_code='ATTEMPT_SUBMIT'", attemptId) == 1,
                    "ATTEMPT_SUBMIT audited");

            // Start a second attempt that stays IN_PROGRESS so we verify active ATTEMPT_START & active attempt_sessions are NEVER deleted
            long activeAttemptId = attemptSvc.start(studentAccess, examId, attemptId, false);
            contactSvc.heartbeat(activeAttemptId, studentSession);

            // 5. Verify HTTP /login + immediate revocation on /logout
            var httpClient = new HttpSessionClient(base, 45);
            String loginCsrf = httpClient.csrf("login");
            long beforeSessions = scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE user_id=?", studentId);
            var loginRes = httpClient.post("login", "csrf=" + enc(loginCsrf) + "&email=" + enc("student@test.local") + "&password=" + enc(PWD));
            check(loginRes.statusCode() == 302, "HTTP login succeeded");
            check(scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE user_id=?", studentId) == beforeSessions + 1, "New login session created");
            long latestSessionId = scalar(c, "SELECT MAX(id) FROM login_sessions WHERE user_id=?", studentId);
            check(scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE id=? AND revoked_at IS NULL", latestSessionId) == 1, "Session active before logout");

            String homeHtml = httpClient.get("student/account").body();
            var mCsrf = CSRF_PAT.matcher(homeHtml);
            check(mCsrf.find(), "Account page CSRF found");
            var logoutRes = httpClient.post("logout", "csrf=" + enc(mCsrf.group(1)));
            check(logoutRes.statusCode() == 302, "HTTP logout redirected");
            check(scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE id=? AND revoked_at IS NOT NULL", latestSessionId) == 1,
                    "/logout must revoke login_sessions immediately");

            // 6. Verify EXPLAIN plans use V12/V14 indexes (no full table scan on cleanup & hot queries)
            // Seed enough rows so optimizer chooses indexes deterministically
            for (int i = 0; i < 120; i++) {
                String deadHash = String.format("%064x", 10_000 + i);
                sql(c, """
                        INSERT INTO login_sessions(user_id,session_hash,created_at,last_seen_at,expires_at,revoked_at)
                        VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 3 DAY, UTC_TIMESTAMP(3)-INTERVAL 3 DAY,
                                UTC_TIMESTAMP(3)-INTERVAL 2 DAY, UTC_TIMESTAMP(3)-INTERVAL 26 HOUR)
                        """, studentId, deadHash);
            }
            String loginRevokedPlan = explainTree(c,
                    "SELECT id FROM login_sessions WHERE revoked_at IS NOT NULL AND revoked_at <= TIMESTAMPADD(HOUR, -24, UTC_TIMESTAMP(3)) ORDER BY revoked_at, id LIMIT 50");
            check(loginRevokedPlan.contains("ix_login_sessions_2"), "EXPLAIN login_sessions revoked uses ix_login_sessions_2: " + loginRevokedPlan);

            String loginExpiredPlan = explainTree(c,
                    "SELECT id FROM login_sessions WHERE expires_at <= TIMESTAMPADD(HOUR, -24, UTC_TIMESTAMP(3)) ORDER BY expires_at, id LIMIT 50");
            check(loginExpiredPlan.contains("ix_login_sessions_3"), "EXPLAIN login_sessions expired uses ix_login_sessions_3: " + loginExpiredPlan);

            String auditCleanupPlan = explainTree(c,
                    "SELECT id FROM audit_logs WHERE created_at <= TIMESTAMPADD(DAY, -30, UTC_TIMESTAMP(3)) ORDER BY created_at, id LIMIT 50");
            check(auditCleanupPlan.contains("ix_audit_logs_3"), "EXPLAIN audit_logs cleanup uses ix_audit_logs_3: " + auditCleanupPlan);

            String notifReadPlan = explainTree(c,
                    "SELECT n.id FROM notifications n WHERE n.read_at IS NOT NULL AND n.read_at <= TIMESTAMPADD(DAY, -7, UTC_TIMESTAMP(3)) ORDER BY n.read_at, n.id LIMIT 50");
            check(notifReadPlan.contains("ix_notifications_2"), "EXPLAIN notifications read cleanup uses ix_notifications_2: " + notifReadPlan);

            String notifUnreadPlan = explainTree(c,
                    "SELECT n.id FROM notifications n WHERE n.read_at IS NULL AND n.created_at <= TIMESTAMPADD(DAY, -30, UTC_TIMESTAMP(3)) ORDER BY n.created_at, n.id LIMIT 50");
            check(notifUnreadPlan.contains("ix_notifications_2"), "EXPLAIN notifications unread cleanup uses ix_notifications_2: " + notifUnreadPlan);

            String resetPlan = explainTree(c,
                    "SELECT id FROM password_reset_tokens WHERE expires_at <= TIMESTAMPADD(HOUR, -24, UTC_TIMESTAMP(3)) ORDER BY expires_at, id LIMIT 50");
            check(resetPlan.contains("ix_password_reset_tokens_2"), "EXPLAIN password_reset_tokens cleanup uses ix_password_reset_tokens_2: " + resetPlan);

            // Seed historical SUBMITTED attempts & proctoring events for realistic optimizer statistics
            for (int i = 0; i < 30; i++) {
                sql(c, """
                        INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,submitted_at,graded_at,status,submit_reason,total_score,max_score,percentage,passed)
                        VALUES (?, ?, ?, UTC_TIMESTAMP(3)-INTERVAL 5 DAY, UTC_TIMESTAMP(3)-INTERVAL 4 DAY, UTC_TIMESTAMP(3)-INTERVAL 4 DAY,
                                UTC_TIMESTAMP(3)-INTERVAL 4 DAY, 'SUBMITTED', 'STUDENT_SUBMIT', 8.00, 10.00, 80.00, 1)
                        """, examId, studentId, 100 + i);
            }
            for (int i = 0; i < 25; i++) {
                sql(c, "INSERT INTO proctoring_events(attempt_id,client_event_id,event_code,severity,server_received_at,detail_json) VALUES (?,?,'TAB_HIDDEN','INFO',UTC_TIMESTAMP(3),JSON_OBJECT('source','BROWSER'))",
                        attemptId, UUID.randomUUID().toString());
            }
            try (var st = c.createStatement(); var ignored = st.executeQuery("ANALYZE TABLE exam_attempts, proctoring_events, login_sessions, audit_logs, notifications, password_reset_tokens")) {
                while (ignored.next()) { /* consume */ }
            }

            String duePlan = explainTree(c,
                    "SELECT a.id,a.student_id FROM exam_attempts a WHERE a.status='IN_PROGRESS' AND a.deadline_at<=UTC_TIMESTAMP(3) ORDER BY a.id LIMIT 50");
            check(duePlan.contains("ix_exam_attempts_2"), "EXPLAIN overdue attempts uses ix_exam_attempts_2: " + duePlan);

            String eventPlan = explainTree(c,
                    "SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='WINDOW_BLUR'", attemptId);
            check(eventPlan.contains("ix_proctoring_events_3"), "EXPLAIN proctoring_events count uses ix_proctoring_events_3: " + eventPlan);

            // 7. Seed comprehensive retention edge cases & verify multi-batch DatabaseCleanupService
            // 7a. login_sessions: 120 dead >24h (above), 1 revoked 2h ago (must keep!), plus active sessions (must keep!)
            String recentRevokedHash = String.format("%064x", 99_001);
            sql(c, """
                    INSERT INTO login_sessions(user_id,session_hash,created_at,last_seen_at,expires_at,revoked_at)
                    VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 3 HOUR, UTC_TIMESTAMP(3)-INTERVAL 2 HOUR,
                            UTC_TIMESTAMP(3)+INTERVAL 5 HOUR, UTC_TIMESTAMP(3)-INTERVAL 2 HOUR)
                    """, studentId, recentRevokedHash);

            // 7b. attempt_sessions on ENDED attemptId:
            // - oldUnreferencedSession (>8d): MUST DELETE
            // - oldReferencedSession (>8d, referenced by proctoring_events): MUST KEEP (FK!)
            // - recentEndedSession (<2d): MUST KEEP
            // Plus activeAttemptId's open session: MUST KEEP!
            sql(c, "UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 10 DAY, deadline_at=UTC_TIMESTAMP(3)-INTERVAL 9 DAY, last_saved_at=UTC_TIMESTAMP(3)-INTERVAL 9 DAY, submitted_at=UTC_TIMESTAMP(3)-INTERVAL 9 DAY, graded_at=UTC_TIMESTAMP(3)-INTERVAL 9 DAY WHERE id=?", attemptId);
            sql(c, "DELETE FROM attempt_sessions WHERE attempt_id=?", attemptId);
            sql(c, "INSERT INTO attempt_sessions(attempt_id,session_token_hash,opened_at,last_seen_at,closed_at,close_reason) VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 9 DAY, UTC_TIMESTAMP(3)-INTERVAL 9 DAY, UTC_TIMESTAMP(3)-INTERVAL 8 DAY, 'ENDED')",
                    attemptId, String.format("%064x", 88_001));
            long oldUnrefSessionId = scalar(c, "SELECT MAX(id) FROM attempt_sessions");

            sql(c, "INSERT INTO attempt_sessions(attempt_id,session_token_hash,opened_at,last_seen_at,closed_at,close_reason) VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 9 DAY, UTC_TIMESTAMP(3)-INTERVAL 9 DAY, UTC_TIMESTAMP(3)-INTERVAL 8 DAY, 'TIMEOUT')",
                    attemptId, String.format("%064x", 88_002));
            long oldFkSessionId = scalar(c, "SELECT MAX(id) FROM attempt_sessions");
            sql(c, "INSERT INTO proctoring_events(attempt_id,attempt_session_id,event_code,severity,server_received_at,detail_json) VALUES (?,?,'HEARTBEAT_TIMEOUT','INFO',UTC_TIMESTAMP(3)-INTERVAL 8 DAY,JSON_OBJECT('source','DERIVED'))",
                    attemptId, oldFkSessionId);

            sql(c, "INSERT INTO attempt_sessions(attempt_id,session_token_hash,opened_at,last_seen_at,closed_at,close_reason) VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 2 DAY, UTC_TIMESTAMP(3)-INTERVAL 2 DAY, UTC_TIMESTAMP(3)-INTERVAL 2 DAY, 'ENDED')",
                    attemptId, String.format("%064x", 88_003));
            long recentEndedSessionId = scalar(c, "SELECT MAX(id) FROM attempt_sessions");

            // 7c. notifications:
            // - warning-linked notification aged 40d & read 40d ago: MUST KEEP (linked to proctoring_warnings!)
            sql(c, "UPDATE notifications SET created_at=UTC_TIMESTAMP(3)-INTERVAL 40 DAY, read_at=UTC_TIMESTAMP(3)-INTERVAL 40 DAY WHERE id IN (SELECT notification_id FROM proctoring_warnings WHERE attempt_id=?)", attemptId);
            // - unlinked read >8d: MUST DELETE
            sql(c, "INSERT INTO notifications(recipient_id,type,title,body,read_at,created_at) VALUES (?,'INFO','Old Read','Body',UTC_TIMESTAMP(3)-INTERVAL 8 DAY,UTC_TIMESTAMP(3)-INTERVAL 10 DAY)", studentId);
            long oldReadNotif = scalar(c, "SELECT MAX(id) FROM notifications");
            // - unlinked unread >31d: MUST DELETE
            sql(c, "INSERT INTO notifications(recipient_id,type,title,body,read_at,created_at) VALUES (?,'INFO','Old Unread','Body',NULL,UTC_TIMESTAMP(3)-INTERVAL 31 DAY)", studentId);
            long oldUnreadNotif = scalar(c, "SELECT MAX(id) FROM notifications");
            // - unlinked unread 10d: MUST KEEP
            sql(c, "INSERT INTO notifications(recipient_id,type,title,body,read_at,created_at) VALUES (?,'INFO','Recent Unread','Body',NULL,UTC_TIMESTAMP(3)-INTERVAL 10 DAY)", studentId);
            long recentUnreadNotif = scalar(c, "SELECT MAX(id) FROM notifications");

            // 7d. audit_logs:
            // - normal log 31d old: MUST DELETE
            sql(c, "INSERT INTO audit_logs(actor_user_id,action_code,target_type,target_id,created_at) VALUES (1,'SUBJECT_ARCHIVE','SUBJECT',?,UTC_TIMESTAMP(3)-INTERVAL 31 DAY)", archiveSubId);
            long normalOldAudit = scalar(c, "SELECT MAX(id) FROM audit_logs");
            // - critical log 45d old (<180d): MUST KEEP
            sql(c, "INSERT INTO audit_logs(actor_user_id,action_code,target_type,target_id,created_at) VALUES (1,'USER_LOCK','USER',?,UTC_TIMESTAMP(3)-INTERVAL 45 DAY)", studentId);
            long criticalMidAudit = scalar(c, "SELECT MAX(id) FROM audit_logs");
            // - critical log 181d old (>180d): MUST DELETE
            sql(c, "INSERT INTO audit_logs(actor_user_id,action_code,target_type,target_id,created_at) VALUES (1,'USER_UNLOCK','USER',?,UTC_TIMESTAMP(3)-INTERVAL 181 DAY)", studentId);
            long criticalOldAudit = scalar(c, "SELECT MAX(id) FROM audit_logs");
            // - ATTEMPT_START on IN_PROGRESS attempt aged 185d: MUST KEEP while attempt is IN_PROGRESS!
            sql(c, "UPDATE audit_logs SET created_at=UTC_TIMESTAMP(3)-INTERVAL 185 DAY WHERE target_type='exam_attempts' AND target_id=? AND action_code='ATTEMPT_START'", activeAttemptId);

            // 7e. OTP, password_reset_tokens, rate limits, registration drafts:
            byte[] gen = new byte[16];
            byte[] mac32 = new byte[32];
            sql(c, "INSERT INTO account_otp_challenges(purpose,email,generation,flow_mac,otp_mac,state,requested_at,expires_at) VALUES ('REGISTER','old-otp@test.local',?,?,?,'CONSUMED',UTC_TIMESTAMP(3)-INTERVAL 26 HOUR,UTC_TIMESTAMP(3)-INTERVAL 25 HOUR)", gen, mac32, mac32);
            sql(c, "INSERT INTO account_otp_challenges(purpose,email,generation,flow_mac,otp_mac,state,requested_at,expires_at) VALUES ('REGISTER','active-otp@test.local',?,?,?,'READY',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 5 MINUTE)", gen, mac32, mac32);

            byte[] oldRateKey = new byte[32]; oldRateKey[0] = 1;
            byte[] activeRateKey = new byte[32]; activeRateKey[0] = 2;
            sql(c, "INSERT INTO account_otp_rate_limits(purpose,operation,scope,subject_mac,window_start,purge_after,used_count) VALUES ('REGISTER','SEND','IP',?,UTC_TIMESTAMP(3)-INTERVAL 26 HOUR,UTC_TIMESTAMP(3)-INTERVAL 1 HOUR,1)", oldRateKey);
            sql(c, "INSERT INTO account_otp_rate_limits(purpose,operation,scope,subject_mac,window_start,purge_after,used_count) VALUES ('REGISTER','SEND','IP',?,UTC_TIMESTAMP(3)-INTERVAL 10 MINUTE,UTC_TIMESTAMP(3)+INTERVAL 24 HOUR,1)", activeRateKey);

            sql(c, "INSERT INTO password_reset_tokens(user_id,token_hash,created_at,expires_at) VALUES (?, ?, UTC_TIMESTAMP(3)-INTERVAL 26 HOUR, UTC_TIMESTAMP(3)-INTERVAL 25 HOUR)", studentId, String.format("%064x", 77_001));
            sql(c, "INSERT INTO password_reset_tokens(user_id,token_hash,created_at,expires_at) VALUES (?, ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)+INTERVAL 5 MINUTE)", studentId, String.format("%064x", 77_002));

            sql(c, "INSERT INTO student_registration_requests(email,full_name,password_hash,state,created_at,purge_after) VALUES ('expired-reg@test.local','Expired Reg','hash','EMAIL_PENDING',UTC_TIMESTAMP(3)-INTERVAL 26 HOUR,UTC_TIMESTAMP(3)-INTERVAL 1 HOUR)");
            sql(c, "INSERT INTO student_registration_requests(email,full_name,password_hash,state,created_at,purge_after) VALUES ('active-reg@test.local','Active Reg','hash','EMAIL_PENDING',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 24 HOUR)");

            // Record protected business row counts before cleanup
            long beforeAttempts = scalar(c, "SELECT COUNT(*) FROM exam_attempts");
            long beforeQuestions = scalar(c, "SELECT COUNT(*) FROM attempt_questions");
            long beforeAnswers = scalar(c, "SELECT COUNT(*) FROM attempt_answers");
            long beforeChoices = scalar(c, "SELECT COUNT(*) FROM attempt_answer_choices");
            long beforeEvents = scalar(c, "SELECT COUNT(*) FROM proctoring_events");
            long beforeWarnings = scalar(c, "SELECT COUNT(*) FROM proctoring_warnings");

            var testConfig = new DatabaseCleanupService.Config(true, 60, 60, 50, 10, 30, 180, 24, 7, 7, 30, 24);
            var cleanupSvc = new DatabaseCleanupService(jdbc, testConfig);
            var eligibleBefore = cleanupSvc.countEligible();
            check(eligibleBefore.get("login_sessions") == 120L, "120 eligible dead login_sessions counted");
            check(eligibleBefore.get("attempt_sessions") == 1L, "1 eligible unreferenced old attempt_session counted");
            check(eligibleBefore.get("notifications") == 2L, "2 eligible unlinked notifications counted");
            check(eligibleBefore.get("audit_logs_normal") == 1L, "1 eligible normal audit log counted");
            check(eligibleBefore.get("audit_logs_critical") == 1L, "1 eligible critical audit log counted");

            var stats = cleanupSvc.runCleanupCycle();
            System.out.println("Cleanup fixture eligible=" + eligibleBefore + ", deleted=" + stats.deletedByCategory());
            check(!stats.skippedOverlap(), "Cleanup cycle ran without overlap");
            check(stats.deletedByCategory().get("login_sessions") == 120, "Multi-batch deleted all 120 dead login_sessions (batchSize=50)");
            check(stats.deletedByCategory().get("attempt_sessions") == 1, "Deleted 1 old unreferenced attempt_session");
            check(stats.deletedByCategory().get("notifications") == 2, "Deleted 2 expired unlinked notifications");
            check(stats.deletedByCategory().get("audit_logs_normal") == 1, "Deleted 1 >30d normal audit log");
            check(stats.deletedByCategory().get("audit_logs_critical") == 1, "Deleted 1 >180d critical audit log");
            check(stats.deletedByCategory().get("account_otp_challenges") == 1, "Deleted 1 >24h OTP challenge");
            check(stats.deletedByCategory().get("account_otp_rate_limits") == 1, "Deleted 1 >24h OTP rate limit");
            check(stats.deletedByCategory().get("password_reset_tokens") == 1, "Deleted 1 >24h password reset token");
            check(stats.deletedByCategory().get("student_registration_requests") == 1, "Deleted 1 expired registration draft");

            // Verify protected rows are 100% intact!
            check(scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE session_hash=?", recentRevokedHash) == 1, "Revoked <24h login_session preserved");
            check(scalar(c, "SELECT COUNT(*) FROM login_sessions WHERE session_hash IN (?,?,?)", adminSession, teacherSession, studentSession) == 3, "Active login_sessions preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_sessions WHERE id=?", oldUnrefSessionId) == 0, "Old unreferenced attempt_session deleted");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_sessions WHERE id=?", oldFkSessionId) == 1, "FK-referenced attempt_session preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_sessions WHERE id=?", recentEndedSessionId) == 1, "Recent ended attempt_session preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_sessions WHERE attempt_id=?", activeAttemptId) == 1, "Active IN_PROGRESS attempt_session preserved");
            check(scalar(c, "SELECT COUNT(*) FROM notifications WHERE id IN (?,?)", oldReadNotif, oldUnreadNotif) == 0, "Expired unlinked notifications deleted");
            check(scalar(c, "SELECT COUNT(*) FROM notifications WHERE id=?", recentUnreadNotif) == 1, "Recent unread notification preserved");
            check(scalar(c, "SELECT COUNT(*) FROM notifications WHERE id IN (SELECT notification_id FROM proctoring_warnings)") == 1, "Warning-linked notification preserved");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE id IN (?,?)", normalOldAudit, criticalOldAudit) == 0, "Expired audit_logs deleted");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE id=?", criticalMidAudit) == 1, "45d critical audit log preserved (<180d)");
            check(scalar(c, "SELECT COUNT(*) FROM audit_logs WHERE target_type='exam_attempts' AND target_id=? AND action_code='ATTEMPT_START'", activeAttemptId) == 1,
                    "Active IN_PROGRESS ATTEMPT_START preserved even when >180d");
            check(scalar(c, "SELECT COUNT(*) FROM account_otp_challenges WHERE email='active-otp@test.local'") == 1, "Active OTP preserved");
            check(scalar(c, "SELECT COUNT(*) FROM account_otp_rate_limits WHERE subject_mac=?", activeRateKey) == 1, "Active rate limit preserved");
            check(scalar(c, "SELECT COUNT(*) FROM password_reset_tokens WHERE token_hash=?", String.format("%064x", 77_002)) == 1, "Active reset token preserved");
            check(scalar(c, "SELECT COUNT(*) FROM student_registration_requests WHERE email='active-reg@test.local'") == 1, "Active registration draft preserved");

            // Business data preservation assertions
            check(scalar(c, "SELECT COUNT(*) FROM exam_attempts") == beforeAttempts, "All exam_attempts preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_questions") == beforeQuestions, "All attempt_questions preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_answers") == beforeAnswers, "All attempt_answers preserved");
            check(scalar(c, "SELECT COUNT(*) FROM attempt_answer_choices") == beforeChoices, "All attempt_answer_choices preserved");
            check(scalar(c, "SELECT COUNT(*) FROM proctoring_events") == beforeEvents, "All proctoring_events preserved");
            check(scalar(c, "SELECT COUNT(*) FROM proctoring_warnings") == beforeWarnings, "All proctoring_warnings preserved");

            check(examSvc.detail(teacherAccess,examId,"","","").blockReason()!=null,"live attempt disables close");
            try {
                examSvc.transition(teacherAccess,examId,stamp,"CLOSED");
                throw new AssertionError("close must reject a live attempt");
            } catch(IllegalStateException expected) {
                check(scalar(c,"SELECT COUNT(*) FROM exams WHERE id=? AND status='PUBLISHED'",examId)==1,"exam remains published");
            }
            sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,deadline_at=UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE WHERE id=?",activeAttemptId);
            check(examSvc.detail(teacherAccess,examId,"","","").blockReason()==null,"expired attempt and open schedule allow close");
            examSvc.transition(teacherAccess,examId,stamp,"CLOSED");
            attemptSvc.submit(studentAccess,activeAttemptId,true);
            try {
                attemptSvc.start(studentAccess,examId,activeAttemptId,false);
                throw new AssertionError("closed exam accepted another attempt");
            } catch(IllegalStateException expected) {
                check(scalar(c,"SELECT COUNT(*) FROM exam_attempts")==beforeAttempts,"no new attempt after close");
            }
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='AUTO_SUBMITTED' AND graded_at IS NOT NULL",activeAttemptId)==1,"expired attempt still graded after close");
            check(scalar(c,"SELECT COUNT(*) FROM exam_course_assignments WHERE exam_id=? AND closes_at>UTC_TIMESTAMP(3)",examId)==1,"original schedule remains intact");
            System.out.println("PASS close with open schedule, protect live attempt, reject admission, and preserve expired grading");
            verifyCreateExamValidation(base,subjectId,examId);
            System.out.println("PASS VerifyDatabaseOptimization: V14 EXPLAIN indexes, zero ATTEMPT_SAVE/routine CRUD bloat, immediate /logout revocation, duplicate guards, and batch retention cleanup.");
        } finally {
            ConnectionFactory.closeAll();
        }
    }

    static void verifyCreateExamValidation(URI base,long subjectId,long examId)throws Exception{
        var teacher=new HttpSessionClient(base,6);
        check(teacher.post("login","csrf="+enc(teacher.csrf("login"))+"&email="+enc("teacher@test.local")+"&password="+enc(PWD)).statusCode()==302,"Teacher HTTP login");
        String path="teacher/exams";
        var detail=teacher.get(path+"?id="+examId);
        check(detail.statusCode()==200 && detail.body().contains("class=\"exam-section-nav\"")
            && detail.body().contains("id=\"exam-questions\"") && detail.body().contains("id=\"exam-assignments\""),"teacher detail section links and targets");
        String token="csrf="+enc(teacher.csrf(path))+"&action=create";
        String invalid=token+"&subject="+subjectId+"&title="+enc("Tên đề giữ lại")+"&duration=0&attempts=32768&pass=101&mode=RANDOM_PER_ATTEMPT";
        var partial=teacher.http.send(HttpRequest.newBuilder(base.resolve(path))
            .header("Content-Type","application/x-www-form-urlencoded").header("X-Partial-Update","exam-form")
            .POST(HttpRequest.BodyPublishers.ofString(invalid)).build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        check(partial.statusCode()==400 && partial.headers().firstValue("X-Exam-Validation").orElse("").equals("create"),"field validation marker");
        for(String field:List.of("duration","attempts","pass","count"))
            check(partial.body().contains("data-field-error=\""+field+"\""),"server error mapped to "+field);
        var page=teacher.post(path,invalid);
        check(page.statusCode()==400 && page.body().contains("aria-describedby=\"exam-create-error-duration\"")
            && page.body().contains("value=\"Tên đề giữ lại\""),"non-JS full form preserves values and links field errors");
        String valid=token+"&subject="+subjectId+"&title=Validation+fixture&duration=30&attempts=2&pass=50";
        var unavailable=teacher.post(path,valid.replace("&subject="+subjectId+"&","&subject=999999999&"));
        check(unavailable.statusCode()==400 && unavailable.body().contains("id=\"exam-create-error-subject\""),"unavailable subject assigned to field");
        check(teacher.post(path,valid).statusCode()==303,"corrected form creates draft");
        System.out.println("PASS exam creation field validation, preserved full-form inputs, unavailable subject and corrected submit");
    }
}
