import java.net.URI;
import java.sql.*;
import java.util.concurrent.*;
import vn.edu.onlineexam.util.PasswordHasher;

/** Targeted fixture for the SQL gate. Use a cloned role_test schema with teacher 2 and question version 1. */
class VerifyAdmissionGate {
    static final String ATTEMPTS = "student/attempts";
    static final String OWNER = "20261202T010000Z-0123456789abcdef0123456789abcdef";
    static final URI DIRECT = URI.create("http://127.0.0.1:18085/online-exam/");
    static final URI PROXY = URI.create("http://127.0.0.1:18445/online-exam/");

    static void check(boolean value, String label) {
        AcceptAuth.require(value, label);
    }

    static String email(int n) {
        return "gate-student-" + n + "@example.invalid";
    }

    static long scalar(Connection db, String query) throws SQLException {
        try (var executor = db.createStatement(); var data = executor.executeQuery(query)) {
            check(data.next(), "missing fixture query result");
            return data.getLong(1);
        }
    }

    static void sql(Connection db, String command, Object... values) throws SQLException {
        try (var request = db.prepareStatement(command)) {
            for (int i = 0; i < values.length; i++) request.setObject(i + 1, values[i]);
            request.executeUpdate();
        }
    }

    static String start(AcceptAuth client, int n) throws Exception {
        return "csrf=" + AcceptAuth.csrf(client.send("student/account", null).body())
            + "&action=start&exam=" + (9420 + n) + "&previous=0";
    }

    static void awaitLocks(Connection db) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        do {
            if (scalar(db, """
                SELECT COUNT(DISTINCT engine_transaction_id) FROM performance_schema.data_locks
                WHERE object_schema='online_exam_admission_ops' AND object_name='ops_exam_admission_gate'
                AND lock_type='RECORD' AND lock_mode LIKE 'S%' AND lock_status='GRANTED'
                """) == 2) return;
            Thread.sleep(40);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Two HTTP starts did not both reach the post-insert hold");
    }

    static void fixtures(Connection root) throws SQLException {
        String password = PasswordHasher.hash(VerifyRoles.password.toCharArray());
        for (int n = 1; n <= 3; n++) {
            long id = 9420 + n;
            sql(root, "INSERT INTO users(id,full_name,email,password_hash) VALUES(?,'Gate student',?,?)", id, email(n), password);
            sql(root, "INSERT INTO user_roles(user_id,role_id,assigned_at) SELECT ?,id,UTC_TIMESTAMP(3) FROM roles WHERE role_code='STUDENT'", id);
            sql(root, """
                INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,max_attempts,pass_percentage,policy_snapshot_json)
                VALUES(?,1,2,'Admission gate fixture','PUBLISHED',25,2,50,JSON_OBJECT())
                """, id);
            sql(root, "INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,2,1)", id);
            sql(root, """
                INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by)
                VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)
                """, id, id);
        }
        sql(root, """
            CREATE TRIGGER fixture_pause_attempt AFTER INSERT ON exam_attempts FOR EACH ROW
            BEGIN
              IF NEW.exam_id IN (9421,9422) THEN
                DO GET_LOCK(CONCAT('fixture-attempt-',NEW.exam_id),20);
                DO RELEASE_LOCK(CONCAT('fixture-attempt-',NEW.exam_id));
              END IF;
            END
            """);
    }

    static void race(Connection root, String url) throws Exception {
        fixtures(root);
        var a = VerifyRoles.login(email(1));
        var b = VerifyRoles.login(email(2));
        var c = VerifyRoles.login(email(3));
        String first = start(a, 1), second = start(b, 2), third = start(c, 3);
        try (var threads = Executors.newFixedThreadPool(3)) {
            check(scalar(root, "SELECT GET_LOCK('fixture-attempt-9421',0)") == 1, "fixture hold A");
            check(scalar(root, "SELECT GET_LOCK('fixture-attempt-9422',0)") == 1, "fixture hold B");
            try {
                var startA = threads.submit(() -> a.send(ATTEMPTS, first).statusCode());
                var startB = threads.submit(() -> b.send(ATTEMPTS, second).statusCode());
                awaitLocks(root);
                var close = threads.submit(() -> {
                    try (var operator = DriverManager.getConnection(url, "root", "")) {
                        sql(operator, """
                            UPDATE online_exam_admission_ops.ops_exam_admission_gate SET gate_owner=?,closed_at=UTC_TIMESTAMP(3)
                            WHERE singleton=1 AND gate_owner IS NULL
                            """, OWNER);
                    }
                    return true;
                });
                Thread.sleep(300);
                check(!close.isDone(), "deploy closure must wait for two admitted transactions");
                scalar(root, "SELECT RELEASE_LOCK('fixture-attempt-9421')");
                check(startA.get(8, TimeUnit.SECONDS) == 303 && !close.isDone(), "closure still waits for second start");
                scalar(root, "SELECT RELEASE_LOCK('fixture-attempt-9422')");
                check(startB.get(8, TimeUnit.SECONDS) == 303 && close.get(8, TimeUnit.SECONDS), "both prior starts finish");
                check(scalar(root, "SELECT COUNT(*) FROM exam_attempts WHERE exam_id IN (9421,9422) AND status='IN_PROGRESS'") == 2,
                    "deploy count sees both started attempts after gate closure");
            } finally {
                scalar(root, "SELECT RELEASE_LOCK('fixture-attempt-9421')");
                scalar(root, "SELECT RELEASE_LOCK('fixture-attempt-9422')");
            }
        }
        check(c.send(ATTEMPTS, third).statusCode() == 503, "direct HTTP cannot bypass closed gate");
        check(a.send(ATTEMPTS, first).statusCode() == 303, "return to an existing attempt while closed");
        AcceptAuth.base = PROXY;
        var viaCaddy = VerifyRoles.login(email(3));
        var denied = viaCaddy.send(ATTEMPTS, start(viaCaddy, 3));
        check(denied.statusCode() == 503 && denied.body().contains("bảo trì"), "Vietnamese 503 from prebuilt WAR via Caddy");
        AcceptAuth.base = DIRECT;
        for (int n = 1; n <= 2; n++) {
            var student = n == 1 ? a : b;
            long attempt = scalar(root, "SELECT id FROM exam_attempts WHERE exam_id=" + (9420 + n));
            long question = scalar(root, "SELECT id FROM attempt_questions WHERE attempt_id=" + attempt);
            long option = scalar(root, "SELECT MIN(option_id) FROM attempt_option_orders WHERE attempt_question_id=" + question);
            String csrf = "csrf=" + AcceptAuth.csrf(student.send("student/account", null).body());
            check(student.send("student/proctoring/heartbeat", csrf + "&attempt=" + attempt).statusCode() == 204, "heartbeat while closed");
            check(student.send(ATTEMPTS, csrf + "&action=save&id=" + attempt + "&question=" + question
                + "&revision=0&option=" + option).statusCode() == 303, "save while closed");
            check(student.send(ATTEMPTS, csrf + "&action=submit&id=" + attempt).statusCode() == 303, "submit while closed");
        }
        System.out.println("PASS two actual HTTP starts racing gate closure; closed direct HTTP + Vietnamese Caddy 503; existing attempts resume, heartbeat, save and submit");
    }

    static void afterRestart(Connection root) throws Exception {
        var student = VerifyRoles.login(email(3));
        String form = start(student, 3);
        var response = student.send(ATTEMPTS, form);
        check(response.statusCode() == 503 && response.body().contains("Hệ thống đang bảo trì"), "persistent gate and direct Vietnamese app response after Tomcat restart");
        sql(root, "UPDATE online_exam_admission_ops.ops_exam_admission_gate SET gate_owner=NULL,closed_at=NULL WHERE singleton=1 AND gate_owner=?", OWNER);
        check(student.send(ATTEMPTS, form).statusCode() == 303, "new start after reopening");
        System.out.println("PASS gate persists across actual Tomcat restart and WAR swap, then permits start after reopening");
    }

    public static void main(String[] args) throws Exception {
        String url = System.getenv("DB_URL");
        check(url.matches("jdbc:mysql://127[.]0[.]0[.]1:13367/role_test_[a-f0-9]{32}"), "isolated database only");
        AcceptAuth.base = DIRECT;
        try (var root = DriverManager.getConnection(url, "root", "")) {
            check(scalar(root, "SELECT @@port") == 13367 && url.endsWith("/" + root.getCatalog()), "verified fixture DB");
            switch (args[0]) {
                case "race" -> race(root, url);
                case "restart" -> afterRestart(root);
                default -> throw new IllegalArgumentException("Expected race or restart");
            }
        }
    }
}
