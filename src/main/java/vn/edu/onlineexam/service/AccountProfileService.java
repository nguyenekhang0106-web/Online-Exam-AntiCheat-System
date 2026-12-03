package vn.edu.onlineexam.service;

import java.sql.SQLException;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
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
    private static final java.util.concurrent.Semaphore AVATAR_SLOTS = new java.util.concurrent.Semaphore(2);
    private static final System.Logger LOG = System.getLogger(AccountProfileService.class.getName());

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

        LocalDateTime expectedVersion = version(rawVersion);

        try {
            String retired = jdbc.transaction(c -> {
                var state = editableAvatar(c, actor.id(), sessionRef, expectedVersion);
                String previous = state.reference();
                String next = !clearAvatar && avatarUrl == null && AvatarUrls.managedKey(previous) != null
                        ? previous : avatarUrl;
                if (!dao.updatePersonalProfile(c, actor.id(), fullName, phone, next, expectedVersion)) throw staleProfile();
                return java.util.Objects.equals(previous, next) ? null : previous;
            });
            discardRetired(actor.id(), retired);
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1213 || ex.getErrorCode() == 1205) {
                throw new Conflict("Hồ sơ đang được cập nhật đồng thời. Hãy thử lại.");
            }
            throw ex;
        }
    }

    public void uploadAvatar(AuthUser actor, String sessionRef, String rawVersion, InputStream input)
            throws SQLException, IOException {
        requireActor(actor);
        LocalDateTime expected = version(rawVersion);
        jdbc.transaction(c -> editableAvatar(c, actor.id(), sessionRef, expected));
        if (!AVATAR_SLOTS.tryAcquire()) throw new RateLimited("Máy chủ đang xử lý ảnh khác. Vui lòng thử lại.");
        try {
            byte[] jpeg = AvatarImage.normalize(input);
            AvatarStorage storage = AvatarStorage.configured();
            String next = storage.newReference(actor.id());
            String retired;
            try {
                storage.put(actor.id(), next, jpeg);
                retired = jdbc.transaction(c -> {
                    var state = editableAvatar(c, actor.id(), sessionRef, expected);
                    dao.updateAvatar(c, actor.id(), next);
                    return state.reference();
                });
            } catch (java.nio.file.FileAlreadyExistsException collision) {
                throw new IOException("Avatar key conflict", collision);
            } catch (SQLException | IOException | RuntimeException failed) {
                // The database may have committed before a connection error was reported.
                discardUnreferenced(storage, actor.id(), next);
                throw failed;
            }
            storage.discard(actor.id(), retired);
        } finally {
            AVATAR_SLOTS.release();
        }
    }

    public byte[] avatarImage(AuthUser actor, String revision) throws IOException {
        requireActor(actor);
        String key = AvatarUrls.managedKey(actor.avatarUrl());
        if (key == null || !AvatarUrls.revision(key).equals(revision)) throw new NoSuchElementException();
        return AvatarStorage.configured().read(actor.id(), actor.avatarUrl());
    }

    private void discardUnreferenced(AvatarStorage storage, long user, String candidate) {
        try {
            // Read on the writer after the failed transaction. No request can reattach a supplied managed key.
            var current = jdbc.transaction(c -> dao.activeAvatar(c, user, true));
            if (current != null && !candidate.equals(current.reference())) storage.discard(user, candidate);
            else if (current == null) cleanupLog(candidate);
        } catch (SQLException | RuntimeException uncertain) { cleanupLog(candidate); }
    }

    private static void discardRetired(long user, String reference) {
        if (AvatarUrls.managedKey(reference) == null) return;
        try { AvatarStorage.configured().discard(user, reference); }
        catch (RuntimeException unavailable) { cleanupLog(reference); }
    }

    private static void cleanupLog(String reference) {
        LOG.log(System.Logger.Level.WARNING, "Avatar cleanup needs reconciliation for {0}", AvatarUrls.managedKey(reference));
    }

    private AccountProfileDao.AvatarState editableAvatar(
            java.sql.Connection c, long user, String sessionRef, LocalDateTime expected) throws SQLException {
        if (sessionRef == null || !Long.valueOf(user).equals(authDao.active(c, sessionRef))) throw new SecurityException();
        var state = dao.activeAvatar(c, user, true);
        if (state == null) throw new NoSuchElementException();
        if (!expected.equals(state.version())) throw staleProfile();
        return state;
    }

    private static Conflict staleProfile() {
        return new Conflict("Thông tin cá nhân đã được cập nhật ở phiên khác. Hãy tải lại trước khi lưu.");
    }

    private static LocalDateTime version(String raw) {
        try { return LocalDateTime.parse(raw == null ? "" : raw.strip()); }
        catch (DateTimeParseException bad) {
            throw new IllegalArgumentException("Phiên bản hồ sơ không hợp lệ. Vui lòng tải lại trang.");
        }
    }

    public List<String> changePassword(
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

        String nextHash = PasswordHasher.hash(newPassword);
        return jdbc.transaction(c -> {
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
            dao.updatePasswordHash(c, actor.id(), nextHash);
            List<String> revoked = dao.revokeOtherSessions(c, actor.id(), sessionRef);
            userDao.audit(c, actor.id(), actor.id(), "USER_PASSWORD_CHANGE");
            return revoked;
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
