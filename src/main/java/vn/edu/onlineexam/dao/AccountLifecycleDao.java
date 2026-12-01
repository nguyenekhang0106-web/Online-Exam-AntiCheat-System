package vn.edu.onlineexam.dao;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public final class AccountLifecycleDao {
    public record Credential(long id, String email, String hash, String status, boolean hasRole) {
        public boolean eligible() { return "ACTIVE".equals(status) && hasRole; }
    }
    public record Challenge(byte[] generation, byte[] flow, byte[] otp, byte[] credential,
                            long userId, int failures, String state, LocalDateTime sent, LocalDateTime expires) {}
    public record Registration(long id, String email, String name, String phone, String state,
                               LocalDateTime verified, LocalDateTime reviewed, Long approvedUser, String code,
                               String reviewer) {}
    public record Draft(long id, String hash, String state, LocalDateTime expires) {}
    public record SchoolClass(long id, String code, String name) {}

    private static PreparedStatement sql(Connection c, String statement, Object... args) throws SQLException {
        var ps = c.prepareStatement(statement);
        try {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        } catch (SQLException failure) {
            ps.close();
            throw failure;
        }
    }

    public int write(Connection c, String statement, Object... args) throws SQLException {
        try (var ps = sql(c, statement, args)) { return ps.executeUpdate(); }
    }

    public LocalDateTime now(Connection c) throws SQLException {
        try (var ps = sql(c, "SELECT UTC_TIMESTAMP(3)"); var rs = ps.executeQuery()) {
            rs.next();
            return rs.getObject(1, LocalDateTime.class);
        }
    }

    public Credential credential(Connection c, String email) throws SQLException {
        try (var ps = sql(c, """
                SELECT id,email,password_hash,status,EXISTS(SELECT 1 FROM user_roles WHERE user_id=users.id)
                FROM users WHERE email=? FOR UPDATE
                """, email); var rs = ps.executeQuery()) {
            return rs.next() ? new Credential(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5)) : null;
        }
    }

    public boolean rate(Connection c, String purpose, String operation, String scope, byte[] key,
                        LocalDateTime now, int limit) throws SQLException {
        long retainHours = 1L + vn.edu.onlineexam.service.DatabaseCleanupService.configuredAuthTokenRetentionHours();
        write(c, """
                INSERT INTO account_otp_rate_limits(purpose,operation,scope,subject_mac,window_start,purge_after,used_count)
                VALUES(?,?,?,?,?,?,0) ON DUPLICATE KEY UPDATE subject_mac=subject_mac
                """, purpose, operation, scope, key, now, now.plusHours(retainHours));
        try (var ps = sql(c, """
                SELECT window_start,used_count FROM account_otp_rate_limits
                WHERE purpose=? AND operation=? AND scope=? AND subject_mac=? FOR UPDATE
                """, purpose, operation, scope, key); var rs = ps.executeQuery()) {
            rs.next();
            var start = rs.getObject(1, LocalDateTime.class);
            boolean renew = !now.isBefore(start.plusHours(1));
            int count = renew ? 0 : rs.getInt(2);
            if (count >= limit) return false;
            if (renew) start = now;
            write(c, """
                    UPDATE account_otp_rate_limits SET window_start=?,purge_after=?,used_count=?
                    WHERE purpose=? AND operation=? AND scope=? AND subject_mac=?
                    """, start, start.plusHours(retainHours), count + 1, purpose, operation, scope, key);
            return true;
        }
    }

    public Challenge challenge(Connection c, String purpose, String email) throws SQLException {
        try (var ps = sql(c, """
                SELECT generation,flow_mac,otp_mac,credential_mac,user_id,failed_attempts,state,requested_at,expires_at
                FROM account_otp_challenges WHERE purpose=? AND email=? FOR UPDATE
                """, purpose, email); var rs = ps.executeQuery()) {
            return rs.next() ? new Challenge(rs.getBytes(1), rs.getBytes(2), rs.getBytes(3), rs.getBytes(4), rs.getLong(5),
                    rs.getInt(6), rs.getString(7), rs.getObject(8, LocalDateTime.class), rs.getObject(9, LocalDateTime.class)) : null;
        }
    }

    public boolean awaitingDelivery(Connection c, String purpose, String email, byte[] generation) throws SQLException {
        try (var ps = sql(c, """
                SELECT 1 FROM account_otp_challenges WHERE purpose=? AND email=? AND generation=?
                  AND state='SENDING' AND expires_at>UTC_TIMESTAMP(3)
                """, purpose, email, generation); var rs = ps.executeQuery()) { return rs.next(); }
    }

    public Draft lockDraft(Connection c, String email) throws SQLException {
        try (var ps = sql(c, "SELECT id,password_hash,state,purge_after FROM student_registration_requests WHERE email=? FOR UPDATE", email);
             var rs = ps.executeQuery()) {
            return rs.next() ? new Draft(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDateTime.class)) : null;
        }
    }

    private static final String REGISTRATION = """
            SELECT r.id,r.email,r.full_name,r.phone,r.state,r.email_verified_at,r.reviewed_at,r.approved_user_id,
                   u.user_code,a.full_name FROM student_registration_requests r
            LEFT JOIN users u ON u.id=r.approved_user_id LEFT JOIN users a ON a.id=r.reviewed_by
            """;

    private static Registration registration(ResultSet rs) throws SQLException {
        return new Registration(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDateTime.class), rs.getObject(7, LocalDateTime.class), rs.getObject(8, Long.class),
                rs.getString(9), rs.getString(10));
    }

    public Registration detail(Connection c, long id) throws SQLException {
        try (var ps = sql(c, REGISTRATION + " WHERE r.id=? AND r.state<>'EMAIL_PENDING' AND r.purge_after>UTC_TIMESTAMP(3)", id);
             var rs = ps.executeQuery()) { return rs.next() ? registration(rs) : null; }
    }

    public List<Registration> list(Connection c, String status, String pattern, int offset) throws SQLException {
        try (var ps = sql(c, REGISTRATION + """
                 WHERE r.state=? AND r.purge_after>UTC_TIMESTAMP(3)
                   AND (r.full_name LIKE ? ESCAPE '!' OR r.email LIKE ? ESCAPE '!' OR u.user_code LIKE ? ESCAPE '!')
                 ORDER BY r.email_verified_at DESC,r.id DESC LIMIT 26 OFFSET ?
                """, status, pattern, pattern, pattern, offset); var rs = ps.executeQuery()) {
            var result = new ArrayList<Registration>();
            while (rs.next()) result.add(registration(rs));
            return result;
        }
    }

    public List<SchoolClass> classes(Connection c, String pattern) throws SQLException {
        try (var ps = sql(c, """
                SELECT id,class_code,class_name FROM classes WHERE status='ACTIVE'
                 AND (class_code LIKE ? ESCAPE '!' OR class_name LIKE ? ESCAPE '!') ORDER BY class_code LIMIT 50
                """, pattern, pattern); var rs = ps.executeQuery()) {
            var result = new ArrayList<SchoolClass>();
            while (rs.next()) result.add(new SchoolClass(rs.getLong(1), rs.getString(2), rs.getString(3)));
            return result;
        }
    }

    public boolean lockClass(Connection c, long id) throws SQLException {
        try (var ps = sql(c, "SELECT id FROM classes WHERE id=? AND status='ACTIVE' FOR UPDATE", id);
             var rs = ps.executeQuery()) { return rs.next(); }
    }

    public List<String> activeSessionRefs(Connection c, long userId) throws SQLException {
        try (var ps = sql(c, "SELECT session_hash FROM login_sessions WHERE user_id=? AND revoked_at IS NULL AND expires_at>UTC_TIMESTAMP(3)", userId);
             var rs = ps.executeQuery()) {
            var refs = new ArrayList<String>();
            while (rs.next()) refs.add(rs.getString(1));
            return refs;
        }
    }
}
