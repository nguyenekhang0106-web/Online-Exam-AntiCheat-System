package vn.edu.onlineexam.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import vn.edu.onlineexam.util.ConnectionFactory;

/**
 * Batch, short-transaction database retention service backed by V12/V14 indexes.
 * Never deletes active sessions, valid OTP/rate limits, active attempts, answers, results,
 * policy snapshots, warnings, evidence metadata, grade adjustments, or appeals.
 */
public final class DatabaseCleanupService {
    private static final System.Logger LOG = System.getLogger(DatabaseCleanupService.class.getName());

    private static final String CRITICAL_AUDIT_PREDICATE = """
            (action_code IN (
                'USER_CREATE','USER_LOCK','USER_UNLOCK','USER_PASSWORD_CHANGE','USER_PASSWORD_RESET',
                'STUDENT_REGISTRATION_APPROVE','STUDENT_REGISTRATION_REJECT',
                'AUTH_LOGIN_LOCKOUT','SECURITY_ALERT',
                'EXAM_PUBLISHED','EXAM_CLOSED','EXAM_ARCHIVED',
                'EXAM_ASSIGN','EXAM_RESCHEDULE','EXAM_CANCEL',
                'ATTEMPT_START','ATTEMPT_SUBMIT','ATTEMPT_TIMEOUT','ATTEMPT_FORCED_SUBMIT',
                'REVIEW_CREATED','VIOLATION_REVIEW','VIOLATION_INVALIDATE',
                'GRADE_ADJUST','GRADE_ADJUSTMENT','SCORE_UPDATE',
                'APPEAL_CREATE','APPEAL_SUBMIT','APPEAL_REVIEW','APPEAL_RESOLVE','APPEAL_REJECT'
            )
            OR action_code LIKE 'ROLE!_%' ESCAPE '!'
            OR action_code LIKE 'GRADE!_%' ESCAPE '!'
            OR action_code LIKE 'APPEAL!_%' ESCAPE '!'
            OR action_code LIKE 'REVIEW!_%' ESCAPE '!'
            OR target_type IN ('violation_reviews','grade_adjustments','exam_appeals'))
            """;

    private static final String NO_OPEN_ATTEMPT_SESSION = """
            NOT EXISTS (
                SELECT 1 FROM exam_attempts a
                JOIN attempt_sessions s ON s.attempt_id = a.id
                WHERE a.student_id = login_sessions.user_id
                  AND s.closed_at IS NULL
                  AND s.session_token_hash = SHA2(CONCAT(a.id, ':', login_sessions.session_hash), 256)
            )
            """;

    public record Config(
            boolean enabled,
            int intervalMinutes,
            int initialDelaySeconds,
            int batchSize,
            int maxBatchesPerRun,
            int auditDays,
            int auditCriticalDays,
            int loginSessionHours,
            int attemptSessionDays,
            int notificationReadDays,
            int notificationUnreadDays,
            int authTokenHours) {

        public static Config fromEnvironment() {
            Map<String, String> settings = loadSettings();
            boolean enabled = parseBoolean(settings.get("DB_CLEANUP_ENABLED"), true);
            int intervalMinutes = clamp(parseInt(settings.get("DB_CLEANUP_INTERVAL_MINUTES"), 60), 1, 1440);
            int initialDelaySeconds = clamp(parseInt(settings.get("DB_CLEANUP_INITIAL_DELAY_SECONDS"), 60), 1, 3600);
            int batchSize = clamp(parseInt(settings.get("DB_CLEANUP_BATCH_SIZE"), 500), 50, 2000);
            int maxBatches = clamp(parseInt(settings.get("DB_CLEANUP_MAX_BATCHES_PER_RUN"), 20), 1, 200);
            int auditDays = clamp(parseInt(settings.get("DB_RETENTION_AUDIT_DAYS"), 30), 1, 3650);
            int auditCriticalDays = Math.max(
                    auditDays,
                    clamp(parseInt(settings.get("DB_RETENTION_AUDIT_CRITICAL_DAYS"), 180), 1, 3650));
            int loginHours = clamp(parseInt(settings.get("DB_RETENTION_LOGIN_SESSION_HOURS"), 24), 1, 8760);
            int attemptDays = clamp(parseInt(settings.get("DB_RETENTION_ATTEMPT_SESSION_DAYS"), 7), 1, 3650);
            int notifReadDays = clamp(parseInt(settings.get("DB_RETENTION_NOTIFICATION_READ_DAYS"), 7), 1, 3650);
            int notifUnreadDays = clamp(parseInt(settings.get("DB_RETENTION_NOTIFICATION_UNREAD_DAYS"), 30), 1, 3650);
            int authHours = clamp(parseInt(settings.get("DB_RETENTION_AUTH_TOKEN_HOURS"), 24), 1, 8760);
            return new Config(
                    enabled,
                    intervalMinutes,
                    initialDelaySeconds,
                    batchSize,
                    maxBatches,
                    auditDays,
                    auditCriticalDays,
                    loginHours,
                    attemptDays,
                    notifReadDays,
                    notifUnreadDays,
                    authHours);
        }

        private static Map<String, String> loadSettings() {
            Map<String, String> map = new HashMap<>();
            Path envFile = resolveEnvFile();
            if (envFile != null && Files.isRegularFile(envFile)) {
                try {
                    for (String line : Files.readAllLines(envFile)) {
                        if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
                        int split = line.indexOf('=');
                        if (split < 1) continue;
                        String key = line.substring(0, split).strip();
                        if (key.startsWith("DB_CLEANUP_") || key.startsWith("DB_RETENTION_")) {
                            String val = line.substring(split + 1).strip();
                            if (!val.isEmpty()) map.put(key, val);
                        }
                    }
                } catch (IOException | SecurityException ignored) {
                }
            }
            for (var entry : System.getenv().entrySet()) {
                String key = entry.getKey();
                String val = entry.getValue();
                if ((key.startsWith("DB_CLEANUP_") || key.startsWith("DB_RETENTION_"))
                        && val != null && !val.isBlank()) {
                    map.put(key, val.strip());
                }
            }
            return map;
        }

        private static Path resolveEnvFile() {
            String location = System.getProperty("onlineexam.envFile", System.getenv("ONLINE_EXAM_ENV_FILE"));
            try {
                if (location != null && !location.isBlank()) {
                    return Path.of(location);
                }
                Path local = Path.of(".env");
                return Files.isRegularFile(local) ? local : null;
            } catch (InvalidPathException invalid) {
                return null;
            }
        }

        private static boolean parseBoolean(String raw, boolean fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            return switch (raw.strip().toLowerCase(Locale.ROOT)) {
                case "1", "true", "yes", "on" -> true;
                case "0", "false", "no", "off" -> false;
                default -> fallback;
            };
        }

        private static int parseInt(String raw, int fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            try {
                return Integer.parseInt(raw.strip());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }

        private static int clamp(int value, int min, int max) {
            return Math.max(min, Math.min(max, value));
        }
    }

    public record CleanupStats(boolean skippedOverlap, Map<String, Integer> deletedByCategory) {
        public int totalDeleted() {
            return deletedByCategory.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    public static int configuredAuthTokenRetentionHours() {
        return Config.fromEnvironment().authTokenHours();
    }

    private final JdbcUnitOfWork jdbc;
    private final Config config;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean stopping;

    public DatabaseCleanupService(JdbcUnitOfWork jdbc, Config config) {
        this.jdbc = jdbc;
        this.config = config;
    }

    public static DatabaseCleanupService configured() {
        return new DatabaseCleanupService(
                new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment()),
                Config.fromEnvironment());
    }

    public Config config() {
        return config;
    }

    public void requestStop() {
        stopping = true;
    }

    /** Counts rows currently eligible for deletion without modifying any data. */
    public Map<String, Long> countEligible() throws SQLException {
        return jdbc.read(c -> {
            var counts = new LinkedHashMap<String, Long>();
            counts.put("audit_logs_normal", scalar(c,
                    "SELECT COUNT(*) FROM audit_logs WHERE created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3)) AND NOT (" + CRITICAL_AUDIT_PREDICATE + ")",
                    -config.auditDays()));
            counts.put("audit_logs_critical", scalar(c, """
                    SELECT COUNT(*) FROM audit_logs l
                    WHERE l.created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                      AND (""" + CRITICAL_AUDIT_PREDICATE + """
                      )
                      AND NOT (l.target_type = 'exam_attempts' AND l.action_code = 'ATTEMPT_START'
                               AND EXISTS (SELECT 1 FROM exam_attempts a WHERE a.id = l.target_id AND a.status = 'IN_PROGRESS'))
                    """, -config.auditCriticalDays()));
            counts.put("login_sessions", scalar(c, """
                    SELECT COUNT(*) FROM login_sessions
                    WHERE ((revoked_at IS NOT NULL AND revoked_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)))
                        OR (expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))))
                      AND
                    """ + NO_OPEN_ATTEMPT_SESSION,
                    -config.loginSessionHours(), -config.loginSessionHours()));
            counts.put("attempt_sessions", scalar(c, """
                    SELECT COUNT(*) FROM attempt_sessions s
                    JOIN exam_attempts a ON a.id = s.attempt_id
                    WHERE COALESCE(s.closed_at, s.last_seen_at) <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                      AND a.status <> 'IN_PROGRESS'
                      AND a.deadline_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                      AND NOT EXISTS (SELECT 1 FROM proctoring_events pe WHERE pe.attempt_session_id = s.id AND pe.attempt_id = s.attempt_id)
                    """, -config.attemptSessionDays(), -config.attemptSessionDays()));
            counts.put("notifications", scalar(c, """
                    SELECT COUNT(*) FROM notifications n
                    WHERE ((n.read_at IS NOT NULL AND n.read_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3)))
                        OR (n.read_at IS NULL AND n.created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))))
                      AND NOT EXISTS (SELECT 1 FROM proctoring_warnings pw WHERE pw.notification_id = n.id)
                    """, -config.notificationReadDays(), -config.notificationUnreadDays()));
            counts.put("account_otp_challenges", scalar(c,
                    "SELECT COUNT(*) FROM account_otp_challenges WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))",
                    -config.authTokenHours()));
            counts.put("account_otp_rate_limits", scalar(c,
                    "SELECT COUNT(*) FROM account_otp_rate_limits WHERE purge_after <= UTC_TIMESTAMP(3) AND window_start <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))",
                    -(1 + config.authTokenHours())));
            counts.put("password_reset_tokens", scalar(c, """
                    SELECT COUNT(*) FROM password_reset_tokens
                    WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))
                       OR (used_at IS NOT NULL AND used_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)))
                    """, -config.authTokenHours(), -config.authTokenHours()));
            counts.put("student_registration_requests", scalar(c,
                    "SELECT COUNT(*) FROM student_registration_requests WHERE purge_after <= UTC_TIMESTAMP(3)"));
            return counts;
        });
    }

    /** Executes one non-overlapping retention cycle across all managed ephemeral tables. */
    public CleanupStats runCleanupCycle() {
        if (stopping || !running.compareAndSet(false, true)) {
            return new CleanupStats(true, Map.of());
        }
        var deleted = new LinkedHashMap<String, Integer>();
        try {
            deleted.put("login_sessions", runStep("login_sessions", this::purgeLoginSessions));
            deleted.put("attempt_sessions", runStep("attempt_sessions", this::purgeAttemptSessions));
            deleted.put("notifications", runStep("notifications", this::purgeNotifications));
            deleted.put("account_otp_challenges", runStep("account_otp_challenges", this::purgeOtpChallenges));
            deleted.put("account_otp_rate_limits", runStep("account_otp_rate_limits", this::purgeOtpRateLimits));
            deleted.put("password_reset_tokens", runStep("password_reset_tokens", this::purgePasswordResetTokens));
            deleted.put("student_registration_requests", runStep("student_registration_requests", this::purgeRegistrationDrafts));
            deleted.put("audit_logs_normal", runStep("audit_logs_normal", this::purgeNormalAuditLogs));
            deleted.put("audit_logs_critical", runStep("audit_logs_critical", this::purgeCriticalAuditLogs));
            return new CleanupStats(false, Collections.unmodifiableMap(deleted));
        } finally {
            running.set(false);
        }
    }

    /** Purges only account lifecycle OTP/reset/rate-limit/draft tables (used by AccountLifecycleService.purge). */
    public void purgeAuthLifecycleTables() throws SQLException {
        purgeOtpChallenges();
        purgeOtpRateLimits();
        purgeRegistrationDrafts();
        purgePasswordResetTokens();
    }

    @FunctionalInterface
    private interface Step {
        int execute() throws SQLException;
    }

    private int runStep(String label, Step step) {
        if (stopping) return 0;
        try {
            return step.execute();
        } catch (SQLException | RuntimeException ex) {
            LOG.log(System.Logger.Level.WARNING, "Database cleanup step {0} deferred: {1}", label, ex.getMessage());
            return 0;
        }
    }

    private int purgeLoginSessions() throws SQLException {
        int hours = -config.loginSessionHours();
        int revoked = batchDeleteByIds(
                "SELECT id FROM login_sessions WHERE revoked_at IS NOT NULL AND revoked_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) AND "
                        + NO_OPEN_ATTEMPT_SESSION + " ORDER BY revoked_at, id LIMIT ?",
                new Object[]{hours},
                "DELETE FROM login_sessions WHERE id IN (%s) AND revoked_at IS NOT NULL AND revoked_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) AND "
                        + NO_OPEN_ATTEMPT_SESSION,
                new Object[]{hours});
        int expired = batchDeleteByIds(
                "SELECT id FROM login_sessions WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) AND "
                        + NO_OPEN_ATTEMPT_SESSION + " ORDER BY expires_at, id LIMIT ?",
                new Object[]{hours},
                "DELETE FROM login_sessions WHERE id IN (%s) AND expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) AND "
                        + NO_OPEN_ATTEMPT_SESSION,
                new Object[]{hours});
        return revoked + expired;
    }

    private int purgeAttemptSessions() throws SQLException {
        int days = -config.attemptSessionDays();
        String deleteTemplate = """
                DELETE FROM attempt_sessions
                WHERE id IN (%s)
                  AND COALESCE(closed_at, last_seen_at) <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND EXISTS (
                      SELECT 1 FROM exam_attempts a
                      WHERE a.id = attempt_sessions.attempt_id
                        AND a.status <> 'IN_PROGRESS'
                        AND a.deadline_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM proctoring_events pe
                      WHERE pe.attempt_session_id = attempt_sessions.id
                        AND pe.attempt_id = attempt_sessions.attempt_id
                  )
                """;
        int closed = batchDeleteByIds("""
                SELECT s.id FROM attempt_sessions s
                JOIN exam_attempts a ON a.id = s.attempt_id
                WHERE s.closed_at IS NOT NULL
                  AND s.closed_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND a.status <> 'IN_PROGRESS'
                  AND a.deadline_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND NOT EXISTS (
                      SELECT 1 FROM proctoring_events pe
                      WHERE pe.attempt_session_id = s.id AND pe.attempt_id = s.attempt_id
                  )
                ORDER BY s.closed_at, s.id LIMIT ?
                """, new Object[]{days, days}, deleteTemplate, new Object[]{days, days});
        int unclosedEnded = batchDeleteByIds("""
                SELECT s.id FROM attempt_sessions s
                JOIN exam_attempts a ON a.id = s.attempt_id
                WHERE s.closed_at IS NULL
                  AND s.last_seen_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND a.status <> 'IN_PROGRESS'
                  AND a.deadline_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND NOT EXISTS (
                      SELECT 1 FROM proctoring_events pe
                      WHERE pe.attempt_session_id = s.id AND pe.attempt_id = s.attempt_id
                  )
                ORDER BY s.last_seen_at, s.id LIMIT ?
                """, new Object[]{days, days}, deleteTemplate, new Object[]{days, days});
        return closed + unclosedEnded;
    }

    private int purgeNotifications() throws SQLException {
        int readDays = -config.notificationReadDays();
        int unreadDays = -config.notificationUnreadDays();
        String deleteTemplate = """
                DELETE FROM notifications
                WHERE id IN (%s)
                  AND ((read_at IS NOT NULL AND read_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3)))
                    OR (read_at IS NULL AND created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))))
                  AND NOT EXISTS (SELECT 1 FROM proctoring_warnings pw WHERE pw.notification_id = notifications.id)
                """;
        int read = batchDeleteByIds("""
                SELECT n.id FROM notifications n
                WHERE n.read_at IS NOT NULL
                  AND n.read_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND NOT EXISTS (SELECT 1 FROM proctoring_warnings pw WHERE pw.notification_id = n.id)
                ORDER BY n.read_at, n.id LIMIT ?
                """, new Object[]{readDays}, deleteTemplate, new Object[]{readDays, unreadDays});
        int unread = batchDeleteByIds("""
                SELECT n.id FROM notifications n
                WHERE n.read_at IS NULL
                  AND n.created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND NOT EXISTS (SELECT 1 FROM proctoring_warnings pw WHERE pw.notification_id = n.id)
                ORDER BY n.created_at, n.id LIMIT ?
                """, new Object[]{unreadDays}, deleteTemplate, new Object[]{readDays, unreadDays});
        return read + unread;
    }

    private int purgeNormalAuditLogs() throws SQLException {
        int days = -config.auditDays();
        return batchDeleteByIds(
                "SELECT id FROM audit_logs WHERE created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3)) AND NOT ("
                        + CRITICAL_AUDIT_PREDICATE + ") ORDER BY created_at, id LIMIT ?",
                new Object[]{days},
                "DELETE FROM audit_logs WHERE id IN (%s) AND created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3)) AND NOT ("
                        + CRITICAL_AUDIT_PREDICATE + ")",
                new Object[]{days});
    }

    private int purgeCriticalAuditLogs() throws SQLException {
        int days = -config.auditCriticalDays();
        return batchDeleteByIds("""
                SELECT l.id FROM audit_logs l
                WHERE l.created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND (""" + CRITICAL_AUDIT_PREDICATE + """
                  )
                  AND NOT (l.target_type = 'exam_attempts' AND l.action_code = 'ATTEMPT_START'
                           AND EXISTS (SELECT 1 FROM exam_attempts a WHERE a.id = l.target_id AND a.status = 'IN_PROGRESS'))
                ORDER BY l.created_at, l.id LIMIT ?
                """,
                new Object[]{days},
                """
                DELETE FROM audit_logs
                WHERE id IN (%s)
                  AND created_at <= TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP(3))
                  AND NOT (target_type = 'exam_attempts' AND action_code = 'ATTEMPT_START'
                           AND EXISTS (SELECT 1 FROM exam_attempts a WHERE a.id = audit_logs.target_id AND a.status = 'IN_PROGRESS'))
                """,
                new Object[]{days});
    }

    private int purgeOtpChallenges() throws SQLException {
        int hours = -config.authTokenHours();
        return batchDirectDelete(
                "SELECT 1 FROM account_otp_challenges WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) LIMIT 1",
                new Object[]{hours},
                "DELETE FROM account_otp_challenges WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) ORDER BY expires_at LIMIT ?",
                new Object[]{hours});
    }

    private int purgeOtpRateLimits() throws SQLException {
        int windowHours = -(1 + config.authTokenHours());
        return batchDirectDelete(
                "SELECT 1 FROM account_otp_rate_limits WHERE purge_after <= UTC_TIMESTAMP(3) AND window_start <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) LIMIT 1",
                new Object[]{windowHours},
                "DELETE FROM account_otp_rate_limits WHERE purge_after <= UTC_TIMESTAMP(3) AND window_start <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) ORDER BY purge_after LIMIT ?",
                new Object[]{windowHours});
    }

    private int purgePasswordResetTokens() throws SQLException {
        int hours = -config.authTokenHours();
        String deleteTemplate = """
                DELETE FROM password_reset_tokens
                WHERE id IN (%s)
                  AND (expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))
                    OR (used_at IS NOT NULL AND used_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3))))
                """;
        int byExpiry = batchDeleteByIds(
                "SELECT id FROM password_reset_tokens WHERE expires_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) ORDER BY expires_at, id LIMIT ?",
                new Object[]{hours},
                deleteTemplate,
                new Object[]{hours, hours});
        int byUsed = batchDeleteByIds(
                "SELECT id FROM password_reset_tokens WHERE used_at IS NOT NULL AND used_at <= TIMESTAMPADD(HOUR, ?, UTC_TIMESTAMP(3)) ORDER BY used_at, id LIMIT ?",
                new Object[]{hours},
                deleteTemplate,
                new Object[]{hours, hours});
        return byExpiry + byUsed;
    }

    private int purgeRegistrationDrafts() throws SQLException {
        return batchDeleteByIds(
                "SELECT id FROM student_registration_requests WHERE purge_after <= UTC_TIMESTAMP(3) ORDER BY purge_after, id LIMIT ?",
                new Object[0],
                "DELETE FROM student_registration_requests WHERE id IN (%s) AND purge_after <= UTC_TIMESTAMP(3)",
                new Object[0]);
    }

    private int batchDeleteByIds(
            String selectSql,
            Object[] selectArgs,
            String deleteSqlTemplate,
            Object[] trailingDeleteArgs) throws SQLException {
        int total = 0;
        int batchSize = config.batchSize();
        for (int batch = 0; batch < config.maxBatchesPerRun() && !stopping; batch++) {
            List<Long> ids = jdbc.read(c -> {
                try (PreparedStatement ps = c.prepareStatement(selectSql)) {
                    int idx = 1;
                    for (Object arg : selectArgs) ps.setObject(idx++, arg);
                    ps.setInt(idx, batchSize);
                    try (var rs = ps.executeQuery()) {
                        var found = new ArrayList<Long>();
                        while (rs.next()) found.add(rs.getLong(1));
                        return found;
                    }
                }
            });
            if (ids.isEmpty() || stopping) break;
            String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
            String deleteSql = deleteSqlTemplate.replace("%s", placeholders);
            int removed = jdbc.transaction(c -> {
                c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                try (PreparedStatement ps = c.prepareStatement(deleteSql)) {
                    int idx = 1;
                    for (Long id : ids) ps.setLong(idx++, id);
                    for (Object arg : trailingDeleteArgs) ps.setObject(idx++, arg);
                    return ps.executeUpdate();
                }
            });
            total += removed;
            if (ids.size() < batchSize || removed == 0) break;
        }
        return total;
    }

    private int batchDirectDelete(
            String probeSql,
            Object[] probeArgs,
            String deleteSql,
            Object[] deleteArgs) throws SQLException {
        boolean hasCandidate = jdbc.read(c -> {
            try (PreparedStatement ps = c.prepareStatement(probeSql)) {
                for (int i = 0; i < probeArgs.length; i++) ps.setObject(i + 1, probeArgs[i]);
                try (var rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
        if (!hasCandidate) return 0;
        int total = 0;
        int batchSize = config.batchSize();
        for (int batch = 0; batch < config.maxBatchesPerRun() && !stopping; batch++) {
            int removed = jdbc.transaction(c -> {
                c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                try (PreparedStatement ps = c.prepareStatement(deleteSql)) {
                    int idx = 1;
                    for (Object arg : deleteArgs) ps.setObject(idx++, arg);
                    ps.setInt(idx, batchSize);
                    return ps.executeUpdate();
                }
            });
            total += removed;
            if (removed < batchSize) break;
        }
        return total;
    }

    private static long scalar(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (var rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
