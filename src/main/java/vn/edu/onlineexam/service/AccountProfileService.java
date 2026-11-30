package vn.edu.onlineexam.service;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import vn.edu.onlineexam.dao.AccountProfileDao;
import vn.edu.onlineexam.dao.AuthDao;
import vn.edu.onlineexam.dao.UserDao;
import vn.edu.onlineexam.model.AccountProfile;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.util.AvatarUrls;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.PasswordHasher;

public final class AccountProfileService {
    public static final class Conflict extends RuntimeException {
        public Conflict(String message) { super(message); }
    }

    public static final class RateLimited extends RuntimeException {
        public RateLimited(String message) { super(message); }
    }

    private final JdbcUnitOfWork jdbc;
    private final AccountProfileDao dao = new AccountProfileDao();
    private final AuthDao authDao = new AuthDao();
    private final UserDao userDao = new UserDao();
    private final PasswordAttemptLimit passwordLimit = new PasswordAttemptLimit();

    public AccountProfileService(JdbcUnitOfWork jdbc) {
        this.jdbc = jdbc;
    }

    public static AccountProfileService configured() {
        return new AccountProfileService(new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment()));
    }

    private static void requireActor(AuthUser actor) {
        if (actor == null || actor.id() < 1 || actor.roles().isEmpty()) {
            throw new SecurityException();
        }
    }

    public AccountProfile view(AuthUser actor, String activeRoleCode) throws SQLException {
        requireActor(actor);
        AccountProfile profile = jdbc.read(c -> dao.findProfile(c, actor.id(), activeRoleCode));
        if (profile == null) throw new NoSuchElementException();
        return profile;
    }

    public void updateProfile(
            AuthUser actor,
            String sessionRef,
            String rawName,
            String rawPhone,
            String rawAvatarUrl,
            boolean clearAvatar,
            String rawVersion) throws SQLException {
        requireActor(actor);
        if (sessionRef == null || sessionRef.isBlank()) throw new SecurityException();

        String fullName = cleanField(rawName, 150, true, "Họ và tên không được để trống và tối đa 150 ký tự.");
        String phone = cleanField(rawPhone, 20, false, "Số điện thoại tối đa 20 ký tự.");
        if (phone != null && !phone.matches("[+0-9() .-]+")) {
            throw new IllegalArgumentException("Số điện thoại không hợp lệ.");
        }
        String avatarUrl = clearAvatar ? null : AvatarUrls.validate(rawAvatarUrl);

        LocalDateTime expectedVersion;
        try {
            expectedVersion = LocalDateTime.parse(rawVersion == null ? "" : rawVersion.strip());
        } catch (DateTimeParseException bad) {
            throw new IllegalArgumentException("Phiên bản hồ sơ không hợp lệ. Vui lòng tải lại trang.");
        }

        try {
            jdbc.transaction(c -> {
                Long activeUserId = authDao.active(c, sessionRef);
                if (activeUserId == null || activeUserId != actor.id()) {
                    throw new SecurityException();
                }
                if (!dao.updatePersonalProfile(c, actor.id(), fullName, phone, avatarUrl, expectedVersion)) {
                    if (userDao.lockStatus(c, actor.id()) == null) {
                        throw new NoSuchElementException();
                    }
                    throw new Conflict("Thông tin cá nhân đã được cập nhật ở phiên khác. Hãy tải lại trước khi lưu.");
                }
                userDao.audit(c, actor.id(), actor.id(), clearAvatar ? "USER_AVATAR_CLEAR" : "USER_SELF_PROFILE_UPDATE");
                return null;
            });
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1213 || ex.getErrorCode() == 1205) {
                throw new Conflict("Hồ sơ đang được cập nhật đồng thời. Hãy thử lại.");
            }
            throw ex;
        }
    }

    public void changePassword(
            AuthUser actor,
            String sessionRef,
            char[] currentPassword,
            char[] newPassword,
            char[] confirmPassword) throws SQLException {
        requireActor(actor);
        if (sessionRef == null || sessionRef.isBlank()) throw new SecurityException();
        if (currentPassword == null || currentPassword.length == 0 || currentPassword.length > 1024) {
            throw new IllegalArgumentException("Vui lòng nhập mật khẩu hiện tại.");
        }
        if (newPassword == null || newPassword.length < 12 || newPassword.length > 1024
                || new String(newPassword).isBlank()) {
            throw new IllegalArgumentException("Mật khẩu mới cần từ 12 đến 1024 ký tự và không chỉ gồm khoảng trắng.");
        }
        if (confirmPassword == null || !Arrays.equals(newPassword, confirmPassword)) {
            throw new IllegalArgumentException("Xác nhận mật khẩu mới không khớp.");
        }
        if (!passwordLimit.canAttempt(actor.id())) {
            throw new RateLimited("Bạn đã nhập sai mật khẩu quá nhiều lần. Vui lòng thử lại sau ít phút.");
        }

        // Pre-derive new hash outside DB lock once current password passes in transaction,
        // or derive inside transaction after verifying current password so invalid attempts fail fast.
        jdbc.transaction(c -> {
            Long activeUserId = authDao.active(c, sessionRef);
            if (activeUserId == null || activeUserId != actor.id()) {
                throw new SecurityException();
            }
            var creds = dao.lockCredentials(c, actor.id());
            if (creds == null || !"ACTIVE".equals(creds.status())) {
                throw new SecurityException();
            }
            if (!PasswordHasher.verify(currentPassword, creds.passwordHash())) {
                passwordLimit.recordFailure(actor.id());
                throw new IllegalArgumentException("Mật khẩu hiện tại không chính xác.");
            }
            if (PasswordHasher.verify(newPassword, creds.passwordHash())) {
                throw new IllegalArgumentException("Mật khẩu mới phải khác mật khẩu hiện tại.");
            }
            passwordLimit.reset(actor.id());
            String nextHash = PasswordHasher.hash(newPassword);
            dao.updatePasswordHash(c, actor.id(), nextHash);
            dao.revokeOtherSessions(c, actor.id(), sessionRef);
            userDao.audit(c, actor.id(), actor.id(), "USER_PASSWORD_CHANGE");
            return null;
        });
    }

    private static String cleanField(String raw, int maxLen, boolean required, String message) {
        String v = raw == null ? "" : raw.strip();
        if ((required && v.isEmpty()) || v.length() > maxLen || v.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(message);
        }
        return v.isEmpty() ? null : v;
    }

    private static final class PasswordAttemptLimit {
        private record Window(long startNanos, int failures) {}
        private final Map<Long, Window> windows = new HashMap<>();

        synchronized boolean canAttempt(long userId) {
            long now = System.nanoTime();
            long span = TimeUnit.MINUTES.toNanos(5);
            Window w = windows.get(userId);
            if (w == null || now - w.startNanos() >= span) return true;
            return w.failures() < 8;
        }

        synchronized void recordFailure(long userId) {
            long now = System.nanoTime();
            long span = TimeUnit.MINUTES.toNanos(5);
            Window w = windows.get(userId);
            if (w == null || now - w.startNanos() >= span) {
                if (windows.size() >= 4096) {
                    windows.values().removeIf(old -> now - old.startNanos() >= span);
                }
                w = new Window(now, 0);
            }
            windows.put(userId, new Window(w.startNanos(), w.failures() + 1));
        }

        synchronized void reset(long userId) {
            windows.remove(userId);
        }
    }
}
