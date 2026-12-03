package vn.edu.onlineexam.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import vn.edu.onlineexam.model.AccountProfile;
import vn.edu.onlineexam.model.AccountProfile.StudentClassItem;
import vn.edu.onlineexam.model.AccountProfile.StudentEnrollmentItem;
import vn.edu.onlineexam.model.AccountProfile.TeachingOfferingItem;
import vn.edu.onlineexam.util.AvatarUrls;

public final class AccountProfileDao {
    public record LockedCredentials(String passwordHash, String status) {}

    public AccountProfile findProfile(Connection c, long userId, String activeRoleCode) throws SQLException {
        String sql = """
                SELECT full_name, email, email_verified_at IS NOT NULL, user_code, phone,
                       avatar_url, status, last_login_at, created_at, updated_at
                FROM users
                WHERE id = ? AND status = 'ACTIVE'
                """;
        String fullName;
        String email;
        boolean emailVerified;
        String userCode;
        String phone;
        String avatarUrl;
        String status;
        LocalDateTime lastLoginAt;
        LocalDateTime createdAt;
        LocalDateTime version;

        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                fullName = rs.getString(1);
                email = rs.getString(2);
                emailVerified = rs.getBoolean(3);
                userCode = rs.getString(4);
                phone = rs.getString(5);
                avatarUrl = AvatarUrls.safeForDisplay(rs.getString(6));
                status = rs.getString(7);
                lastLoginAt = rs.getObject(8, LocalDateTime.class);
                createdAt = rs.getObject(9, LocalDateTime.class);
                version = rs.getObject(10, LocalDateTime.class);
            }
        }

        List<String> roles = loadRoles(c, userId);
        List<StudentClassItem> studentClasses = roles.contains("STUDENT") ? loadStudentClasses(c, userId) : List.of();
        List<StudentEnrollmentItem> enrollments = roles.contains("STUDENT") ? loadStudentEnrollments(c, userId) : List.of();
        List<TeachingOfferingItem> offerings = roles.contains("TEACHER") ? loadTeachingOfferings(c, userId) : List.of();

        return new AccountProfile(
                fullName,
                email,
                email,
                emailVerified,
                userCode,
                phone,
                avatarUrl,
                AvatarUrls.initials(fullName, activeRoleCode),
                status,
                roles,
                lastLoginAt,
                createdAt,
                version,
                studentClasses,
                enrollments,
                offerings);
    }

    private List<String> loadRoles(Connection c, long userId) throws SQLException {
        String sql = """
                SELECT r.role_code
                FROM user_roles ur
                JOIN roles r ON r.id = ur.role_id
                WHERE ur.user_id = ?
                ORDER BY FIELD(r.role_code, 'ADMIN', 'TEACHER', 'STUDENT'), r.role_code
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (var rs = ps.executeQuery()) {
                List<String> list = new ArrayList<>();
                while (rs.next()) list.add(rs.getString(1));
                return list;
            }
        }
    }

    private List<StudentClassItem> loadStudentClasses(Connection c, long studentId) throws SQLException {
        String sql = """
                SELECT cl.class_code, cl.class_name, cl.academic_year, cs.joined_at
                FROM class_students cs
                JOIN classes cl ON cl.id = cs.class_id
                WHERE cs.student_id = ? AND cs.status = 'ACTIVE' AND cl.status = 'ACTIVE'
                ORDER BY cl.academic_year DESC, cl.class_code ASC
                LIMIT 20
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, studentId);
            try (var rs = ps.executeQuery()) {
                List<StudentClassItem> items = new ArrayList<>();
                while (rs.next()) {
                    items.add(new StudentClassItem(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getObject(4, LocalDateTime.class)));
                }
                return items;
            }
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1146) return List.of();
            throw ex;
        }
    }

    private List<StudentEnrollmentItem> loadStudentEnrollments(Connection c, long studentId) throws SQLException {
        String sql = """
                SELECT s.subject_code, s.subject_name, cl.class_code, o.semester, o.academic_year, e.status
                FROM course_enrollments e
                JOIN course_offerings o ON o.id = e.offering_id
                JOIN subjects s ON s.id = o.subject_id
                JOIN classes cl ON cl.id = o.class_id
                WHERE e.student_id = ? AND e.status IN ('ENROLLED', 'COMPLETED')
                ORDER BY o.academic_year DESC, o.semester DESC, s.subject_code ASC
                LIMIT 25
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, studentId);
            try (var rs = ps.executeQuery()) {
                List<StudentEnrollmentItem> items = new ArrayList<>();
                while (rs.next()) {
                    items.add(new StudentEnrollmentItem(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            rs.getString(6)));
                }
                return items;
            }
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1146) return List.of();
            throw ex;
        }
    }

    private List<TeachingOfferingItem> loadTeachingOfferings(Connection c, long teacherId) throws SQLException {
        String sql = """
                SELECT s.subject_code, s.subject_name, cl.class_code, o.semester, o.academic_year, o.status
                FROM course_offerings o
                JOIN subjects s ON s.id = o.subject_id
                JOIN classes cl ON cl.id = o.class_id
                WHERE o.teacher_id = ? AND o.status IN ('ACTIVE', 'CLOSED')
                ORDER BY o.academic_year DESC, o.semester DESC, s.subject_code ASC
                LIMIT 25
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, teacherId);
            try (var rs = ps.executeQuery()) {
                List<TeachingOfferingItem> items = new ArrayList<>();
                while (rs.next()) {
                    items.add(new TeachingOfferingItem(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            rs.getString(6)));
                }
                return items;
            }
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1146) return List.of();
            throw ex;
        }
    }

    public boolean updatePersonalProfile(
            Connection c,
            long userId,
            String fullName,
            String phone,
            String avatarUrl,
            LocalDateTime expectedVersion) throws SQLException {
        String sql = """
                UPDATE users
                SET full_name = ?,
                    phone = ?,
                    avatar_url = ?,
                    updated_at = GREATEST(UTC_TIMESTAMP(3), updated_at + INTERVAL 1000 MICROSECOND)
                WHERE id = ? AND status = 'ACTIVE' AND updated_at = ?
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setString(2, phone);
            ps.setString(3, avatarUrl);
            ps.setLong(4, userId);
            ps.setObject(5, expectedVersion);
            return ps.executeUpdate() == 1;
        }
    }

    public record AvatarState(String reference, LocalDateTime version) {}

    public AvatarState activeAvatar(Connection c, long userId, boolean lock) throws SQLException {
        String query = "SELECT avatar_url,updated_at FROM users WHERE id=? AND status='ACTIVE'"
                + (lock ? " FOR UPDATE" : "");
        try (var ps = c.prepareStatement(query)) {
            ps.setLong(1, userId);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? new AvatarState(rs.getString(1), rs.getObject(2, LocalDateTime.class)) : null;
            }
        }
    }

    public void updateAvatar(Connection c, long userId, String reference) throws SQLException {
        try (var ps = c.prepareStatement("""
                UPDATE users SET avatar_url=?,
                    updated_at=GREATEST(UTC_TIMESTAMP(3),updated_at+INTERVAL 1000 MICROSECOND)
                WHERE id=? AND status='ACTIVE'
                """)) {
            ps.setString(1, reference);
            ps.setLong(2, userId);
            if (ps.executeUpdate() != 1) throw new SQLException("Avatar owner no longer active");
        }
    }

    public LockedCredentials lockCredentials(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT password_hash, status FROM users WHERE id = ? FOR UPDATE")) {
            ps.setLong(1, userId);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new LockedCredentials(rs.getString(1), rs.getString(2));
            }
        }
    }

    public void updatePasswordHash(Connection c, long userId, String nextHash) throws SQLException {
        String sql = """
                UPDATE users
                SET password_hash = ?,
                    updated_at = GREATEST(UTC_TIMESTAMP(3), updated_at + INTERVAL 1000 MICROSECOND)
                WHERE id = ? AND status = 'ACTIVE'
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, nextHash);
            ps.setLong(2, userId);
            if (ps.executeUpdate() != 1) {
                throw new SQLException("Active user row not updated");
            }
        }
    }

    public List<String> revokeOtherSessions(Connection c, long userId, String keepSessionHash) throws SQLException {
        List<String> revoked = new ArrayList<>();
        try (PreparedStatement select = c.prepareStatement(
                "SELECT session_hash FROM login_sessions WHERE user_id = ? AND session_hash <> ? AND revoked_at IS NULL")) {
            select.setLong(1, userId);
            select.setString(2, keepSessionHash);
            try (var rs = select.executeQuery()) {
                while (rs.next()) revoked.add(rs.getString(1));
            }
        }
        if (revoked.isEmpty()) return List.of();
        String sql = """
                UPDATE login_sessions
                SET revoked_at = UTC_TIMESTAMP(3)
                WHERE user_id = ? AND session_hash <> ? AND revoked_at IS NULL
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, keepSessionHash);
            ps.executeUpdate();
        }
        return revoked;
    }
}
