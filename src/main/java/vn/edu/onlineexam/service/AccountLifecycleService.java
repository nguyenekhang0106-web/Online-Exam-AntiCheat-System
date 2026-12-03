package vn.edu.onlineexam.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jakarta.mail.internet.InternetAddress;
import vn.edu.onlineexam.dao.AccountLifecycleDao;
import vn.edu.onlineexam.dao.AccountLifecycleDao.*;
import vn.edu.onlineexam.dao.AccountProfileDao;
import vn.edu.onlineexam.dao.AuthDao;
import vn.edu.onlineexam.dao.UserDao;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.model.UserDirectory.Profile;
import vn.edu.onlineexam.service.AccountOtpMail.Purpose;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.PasswordHasher;

public final class AccountLifecycleService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Purpose REGISTER = Purpose.REGISTER, RESET = Purpose.RESET_PASSWORD;
    private final JdbcUnitOfWork jdbc = new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment());
    private final AccountLifecycleDao dao = new AccountLifecycleDao();
    private final UserDao users = new UserDao();
    private final AuthDao auth = new AuthDao();
    private final AccountProfileDao profile = new AccountProfileDao();
    private final SecretKeySpec key;

    public record Delivery(Purpose purpose, String email, byte[] generation, String otp) {
        @Override public String toString() { return "Account email delivery"; }
    }
    public enum SendOutcome {
        RESERVED, IP_LIMIT, EMAIL_LIMIT, COOLDOWN, EXISTING_ACCOUNT, PENDING_APPROVAL, CLOSED_REGISTRATION,
        NO_REGISTRATION_FLOW, INELIGIBLE_RESET, CONCURRENT_REGISTRATION
    }
    public record SendRequest(SendOutcome outcome, Delivery delivery) {
        private SendRequest(SendOutcome outcome) { this(outcome, null); }
    }
    public record ResetGrant(String email, long userId, String nonce) {
        @Override public String toString() { return "Account reset grant"; }
    }
    public record Verification(boolean accepted, ResetGrant grant, Long registrationId) {
        private Verification(boolean accepted, ResetGrant grant) { this(accepted, grant, null); }
    }
    public record ResetResult(boolean changed, List<String> revoked) {}
    public static final class Conflict extends RuntimeException { public Conflict(String message) { super(message); } }

    public AccountLifecycleService(String secret) {
        byte[] decoded = Base64.getDecoder().decode(secret == null ? "" : secret);
        if (decoded.length < 32) throw new IllegalArgumentException("ACCOUNT_OTP_HMAC_SECRET requires at least 32 bytes");
        key = new SecretKeySpec(decoded, "HmacSHA256");
        Arrays.fill(decoded, (byte) 0);
    }

    public static String nonce() { return HexFormat.of().formatHex(randomBytes(32)); }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private byte[] mac(String domain, String... fields) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(domain.getBytes(StandardCharsets.UTF_8));
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                mac.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                mac.update(bytes);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException unavailable) { throw new IllegalStateException(unavailable); }
    }

    private byte[] otpMac(Purpose p, String email, byte[] generation, byte[] flow, String otp) {
        return mac("otp", p.name(), email, HexFormat.of().formatHex(generation), HexFormat.of().formatHex(flow), otp);
    }

    private byte[] credentialMac(Credential credential) {
        return mac("reset-credential", Long.toString(credential.id()), credential.hash());
    }

    private String grantHash(ResetGrant grant, Credential credential) {
        return HexFormat.of().formatHex(mac("reset-grant", grant.nonce(), Long.toString(grant.userId()), credential.hash()));
    }

    public static String email(String raw) {
        String email = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        try {
            if (email.length() <= 254 && email.matches("[!-~]+@[!-~]+\\.[!-~]+")) {
                var address = new InternetAddress(email, true);
                address.validate();
                if (!address.isGroup() && email.equals(address.getAddress())) return email;
            }
        } catch (jakarta.mail.internet.AddressException ignored) { }
        throw new IllegalArgumentException("Email không hợp lệ.");
    }

    private static String field(String raw, int limit, boolean required) {
        String value = raw == null ? "" : raw.strip();
        if ((required && value.isEmpty()) || value.length() > limit || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Kiểm tra trường bắt buộc, độ dài và ký tự nhập.");
        }
        return value.isEmpty() ? null : value;
    }

    public static void validatePassword(char[] password, char[] confirmation) {
        if (password.length < 12 || password.length > 1024 || java.nio.CharBuffer.wrap(password).chars().allMatch(Character::isWhitespace)
                || !Arrays.equals(password, confirmation)) {
            throw new IllegalArgumentException("Mật khẩu cần 12–1024 ký tự và xác nhận phải khớp.");
        }
    }

    private boolean ipRate(Connection c, Purpose p, boolean send, String ip, LocalDateTime now) throws SQLException {
        return dao.rate(c, p.name(), send ? "SEND" : "VERIFY", "IP", mac("rate-ip", ip), now, send ? 20 : 100);
    }

    private boolean emailRate(Connection c, Purpose p, boolean send, String email, LocalDateTime now) throws SQLException {
        return dao.rate(c, p.name(), send ? "SEND" : "VERIFY", "EMAIL", mac("rate-email", email.toLowerCase(Locale.ROOT)),
                now, send ? 5 : 25);
    }

    public SendRequest register(String email, String name, String phone, char[] password, char[] confirmation,
                             String flow, String ip) throws SQLException {
        String fullName = field(name, 150, true);
        String cleanPhone = field(phone, 20, false);
        if (cleanPhone != null && !cleanPhone.matches("[+0-9() .-]+")) throw new IllegalArgumentException("Số điện thoại không hợp lệ.");
        validatePassword(password, confirmation);
        SendOutcome limited = jdbc.transaction(c -> registrationSendLimit(c, email, ip, dao.now(c)));
        if (limited != null) return new SendRequest(limited);
        String hash = PasswordHasher.hash(password);
        try {
            return jdbc.transaction(c -> issueRegistration(c, email, fullName, cleanPhone, hash, flow));
        } catch (SQLException concurrent) {
            if (concurrent.getErrorCode() == 1062) return new SendRequest(SendOutcome.CONCURRENT_REGISTRATION);
            throw concurrent;
        }
    }

    private SendOutcome registrationSendLimit(Connection c, String email, String ip, LocalDateTime now) throws SQLException {
        if (!ipRate(c, REGISTER, true, ip, now)) return SendOutcome.IP_LIMIT;
        return emailRate(c, REGISTER, true, email, now) ? null : SendOutcome.EMAIL_LIMIT;
    }

    public SendRequest resendRegistration(String email, String flow, String ip) throws SQLException {
        return jdbc.transaction(c -> {
            SendOutcome limited = registrationSendLimit(c, email, ip, dao.now(c));
            if (limited != null) return new SendRequest(limited);
            return issueRegistration(c, email, null, null, null, flow);
        });
    }

    private SendRequest issueRegistration(Connection c, String email, String name, String phone, String hash, String flow) throws SQLException {
        // Match lock order with approval (draft before any user write).
        var draft = dao.lockDraft(c, email);
        var now = dao.now(c);
        if (draft != null && !draft.expires().isAfter(now)) {
            dao.write(c, "DELETE FROM student_registration_requests WHERE id=?", draft.id());
            draft = null;
        }
        if (draft != null && !"EMAIL_PENDING".equals(draft.state())) {
            return new SendRequest("PENDING_APPROVAL".equals(draft.state())
                    ? SendOutcome.PENDING_APPROVAL : SendOutcome.CLOSED_REGISTRATION);
        }
        var previous = dao.challenge(c, REGISTER.name(), email);
        if (cooldown(previous, now)) return new SendRequest(SendOutcome.COOLDOWN);
        if (users.duplicate(c, new Profile("", email, null, null), 0)) return new SendRequest(SendOutcome.EXISTING_ACCOUNT);
        if (hash == null) {
            if (draft == null || previous == null || !sameFlow(previous, REGISTER, flow)) {
                return new SendRequest(SendOutcome.NO_REGISTRATION_FLOW);
            }
        } else if (draft == null) {
            dao.write(c, """
                    INSERT INTO student_registration_requests(email,full_name,phone,password_hash,state,created_at,purge_after)
                    VALUES(?,?,?,?,'EMAIL_PENDING',?,?)
                    """, email, name, phone, hash, now, now.plusDays(1));
        } else {
            dao.write(c, """
                    UPDATE student_registration_requests SET full_name=?,phone=?,password_hash=?,purge_after=? WHERE id=?
                    """, name, phone, hash, now.plusDays(1), draft.id());
        }
        return reserve(c, REGISTER, email, flow, now, null, previous);
    }

    public SendRequest requestReset(String email, String flow, String ip) throws SQLException {
        return jdbc.transaction(c -> {
            var now = dao.now(c);
            if (!ipRate(c, RESET, true, ip, now)) return new SendRequest(SendOutcome.IP_LIMIT);
            var credential = dao.credential(c, email);
            String canonical = credential == null ? email : credential.email();
            if (!emailRate(c, RESET, true, canonical, now)) return new SendRequest(SendOutcome.EMAIL_LIMIT);
            if (credential == null || !credential.eligible()) return new SendRequest(SendOutcome.INELIGIBLE_RESET);
            var previous = dao.challenge(c, RESET.name(), canonical);
            if (cooldown(previous, now)) return new SendRequest(SendOutcome.COOLDOWN);
            // Legacy accounts can prove inbox ownership for this reset only.
            return reserve(c, RESET, canonical, flow, now, credential, previous);
        });
    }

    private boolean sameFlow(Challenge challenge, Purpose purpose, String flow) {
        return MessageDigest.isEqual(challenge.flow(), mac("flow", purpose.name(), flow));
    }

    private static boolean cooldown(Challenge previous, LocalDateTime now) {
        return previous != null && now.isBefore(previous.sent().plusSeconds(60));
    }

    private SendRequest reserve(Connection c, Purpose p, String email, String flow, LocalDateTime now,
                             Credential credential, Challenge previous) throws SQLException {
        byte[] generation = randomBytes(16);
        byte[] flowMac = mac("flow", p.name(), flow);
        String otp;
        do {
            otp = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        } while (previous != null && previous.otp() != null
                && MessageDigest.isEqual(previous.otp(), otpMac(p, email, previous.generation(), previous.flow(), otp)));
        // MySQL's row alias supports the upsert without deprecated VALUES(column) syntax.
        dao.write(c, """
                INSERT INTO account_otp_challenges(purpose,email,generation,flow_mac,otp_mac,credential_mac,user_id,state,requested_at,expires_at)
                VALUES(?,?,?,?,?,?,?,'SENDING',?,?) AS incoming
                ON DUPLICATE KEY UPDATE generation=incoming.generation,flow_mac=incoming.flow_mac,otp_mac=incoming.otp_mac,
                    credential_mac=incoming.credential_mac,user_id=incoming.user_id,state='SENDING',failed_attempts=0,
                    requested_at=incoming.requested_at,expires_at=incoming.expires_at
                """, p.name(), email, generation, flowMac, otpMac(p, email, generation, flowMac, otp),
                credential == null ? null : credentialMac(credential), credential == null ? null : credential.id(), now, now.plusMinutes(5));
        return new SendRequest(SendOutcome.RESERVED, new Delivery(p, email, generation, otp));
    }

    public boolean deliveryResult(Delivery mail, boolean sent) throws SQLException {
        return jdbc.transaction(c -> dao.write(c, """
                UPDATE account_otp_challenges SET state=?,otp_mac=IF(?,otp_mac,NULL)
                WHERE purpose=? AND email=? AND generation=? AND state='SENDING'
                """, sent ? "READY" : "FAILED", sent, mail.purpose().name(), mail.email(), mail.generation())) == 1;
    }

    public boolean awaitingDelivery(Delivery mail) throws SQLException {
        return jdbc.read(c -> dao.awaitingDelivery(c, mail.purpose().name(), mail.email(), mail.generation()));
    }

    public Verification verify(Purpose p, String email, String flow, String ip, String otp) throws SQLException {
        return jdbc.transaction(c -> {
            var now = dao.now(c);
            if (!ipRate(c, p, false, ip, now)) return new Verification(false, null);
            Credential credential = p == RESET ? dao.credential(c, email) : null;
            String canonical = credential == null ? email : credential.email();
            if (!emailRate(c, p, false, canonical, now)) return new Verification(false, null);
            Draft draft = p == REGISTER ? dao.lockDraft(c, email) : null;
            if (p == REGISTER && (draft == null || !"EMAIL_PENDING".equals(draft.state()) || !draft.expires().isAfter(now))) {
                return new Verification(false, null);
            }
            Challenge challenge = dao.challenge(c, p.name(), canonical);
            if (challenge == null || !"READY".equals(challenge.state()) || !challenge.expires().isAfter(now)
                    || challenge.failures() >= 5 || !sameFlow(challenge, p, flow)
                    || (p == RESET && (credential == null || !credential.eligible() || challenge.userId() != credential.id()
                        || !MessageDigest.isEqual(challenge.credential(), credentialMac(credential))))) {
                return new Verification(false, null);
            }
            if (!MessageDigest.isEqual(challenge.otp(), otpMac(p, canonical, challenge.generation(), challenge.flow(), otp))) {
                int failures = challenge.failures() + 1;
                dao.write(c, """
                        UPDATE account_otp_challenges SET failed_attempts=?,state=IF(?=5,'FAILED','READY')
                        WHERE purpose=? AND email=?
                        """, failures, failures, p.name(), canonical);
                return new Verification(false, null);
            }
            dao.write(c, "UPDATE account_otp_challenges SET state='CONSUMED' WHERE purpose=? AND email=?", p.name(), canonical);
            if (p == REGISTER) {
                if (users.duplicate(c, new Profile("", email, null, null), 0)) return new Verification(false, null);
                dao.write(c, "UPDATE student_registration_requests SET state='PENDING_APPROVAL',email_verified_at=?,purge_after=? WHERE id=?",
                        now, now.plusDays(30), draft.id());
                return new Verification(true, null, draft.id());
            }
            // Maintain a single active grant even when the owner starts a second recovery flow.
            dao.write(c, "UPDATE password_reset_tokens SET used_at=? WHERE user_id=? AND used_at IS NULL", now, credential.id());
            ResetGrant grant = new ResetGrant(canonical, credential.id(), nonce());
            dao.write(c, "INSERT INTO password_reset_tokens(user_id,token_hash,expires_at,created_at) VALUES(?,?,?,?)",
                    credential.id(), grantHash(grant, credential), now.plusMinutes(5), now);
            return new Verification(true, grant);
        });
    }

    public String verifiedRegistrationStatus(long registrationId) throws SQLException {
        return jdbc.read(c -> {
            Registration registration = dao.detail(c, registrationId);
            return registration == null ? "UNAVAILABLE" : registration.state();
        });
    }

    public ResetResult reset(ResetGrant grant, char[] password, char[] confirmation) throws SQLException {
        validatePassword(password, confirmation);
        String hash = PasswordHasher.hash(password);
        return jdbc.transaction(c -> {
            var credential = dao.credential(c, grant.email());
            if (credential == null || !credential.eligible() || credential.id() != grant.userId()) return new ResetResult(false, List.of());
            var now = dao.now(c);
            int used = dao.write(c, """
                    UPDATE password_reset_tokens SET used_at=? WHERE user_id=? AND token_hash=? AND used_at IS NULL AND expires_at>?
                    """, now, credential.id(), grantHash(grant, credential), now);
            if (used != 1) return new ResetResult(false, List.of());
            var revoked = dao.activeSessionRefs(c, credential.id());
            profile.updatePasswordHash(c, credential.id(), hash);
            users.revokeSessions(c, credential.id());
            audit(c, null, credential.id(), "USER", "USER_PASSWORD_RESET", null, null);
            return new ResetResult(true, revoked);
        });
    }

    public List<Registration> registrations(AuthUser actor, String status, String query, int page) throws SQLException {
        UserManagementService.requireAdmin(actor);
        if (!Set.of("PENDING_APPROVAL", "APPROVED", "REJECTED").contains(status) || page < 1 || page > 10000) throw new IllegalArgumentException();
        return jdbc.read(c -> dao.list(c, status, pattern(query), (page - 1) * 25));
    }

    public Registration detail(AuthUser actor, long id) throws SQLException {
        UserManagementService.requireAdmin(actor);
        return jdbc.read(c -> dao.detail(c, id));
    }

    public List<SchoolClass> classes(AuthUser actor, String query) throws SQLException {
        UserManagementService.requireAdmin(actor);
        return jdbc.read(c -> dao.classes(c, pattern(query)));
    }

    private static String pattern(String query) {
        String value = field(query, 254, false);
        return value == null ? "%" : "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    public void decide(AuthUser actor, String sessionRef, long id, boolean approve, String code, long classId) throws SQLException {
        UserManagementService.requireAdmin(actor);
        if (approve && (code == null || !code.matches("[A-Za-z0-9_-]{1,30}") || classId < 1)) {
            throw new IllegalArgumentException("Chọn lớp và nhập mã sinh viên hợp lệ.");
        }
        try {
            jdbc.transaction(c -> {
                if (!users.lockActiveAdmins(c).contains(actor.id()) || sessionRef == null
                        || !Long.valueOf(actor.id()).equals(auth.active(c, sessionRef))) throw new SecurityException();
                var row = dao.detail(c, id);
                if (row == null) throw new NoSuchElementException();
                var draft = dao.lockDraft(c, row.email());
                var now = dao.now(c);
                if (draft == null || draft.id() != id || !"PENDING_APPROVAL".equals(draft.state()) || !draft.expires().isAfter(now)) {
                    throw new Conflict("Hồ sơ đã được xử lý hoặc hết hạn.");
                }
                Long userId = null;
                if (approve) {
                    var input = new Profile(row.name(), row.email(), code, row.phone());
                    if (!dao.lockClass(c, classId)) throw new Conflict("Lớp đã chọn không còn hoạt động.");
                    if (users.duplicate(c, input, 0)) throw new Conflict("Email hoặc mã sinh viên đã tồn tại. Hãy đối soát trước khi duyệt.");
                    userId = users.insert(c, input, draft.hash());
                    dao.write(c, "UPDATE users SET email_verified_at=? WHERE id=?", row.verified(), userId);
                    if (!users.assignInitialRole(c, userId, "STUDENT", actor.id())) throw new SQLException("Missing STUDENT role");
                    dao.write(c, "INSERT INTO class_students(class_id,student_id,joined_at) VALUES(?,?,?)", classId, userId, now);
                }
                dao.write(c, """
                        UPDATE student_registration_requests SET state=?,password_hash=NULL,reviewed_at=?,reviewed_by=?,approved_user_id=?,purge_after=?
                        WHERE id=?
                        """, approve ? "APPROVED" : "REJECTED", now, actor.id(), userId, now.plusDays(30), id);
                audit(c, actor.id(), id, "STUDENT_REGISTRATION", approve ? "STUDENT_REGISTRATION_APPROVE" : "STUDENT_REGISTRATION_REJECT",
                        userId, approve ? classId : null);
                return null;
            });
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 1062) throw new Conflict("Email hoặc mã sinh viên đã tồn tại. Hãy đối soát trước khi duyệt.");
            if (failure.getErrorCode() == 1213 || failure.getErrorCode() == 1205) throw new Conflict("Hồ sơ đang được xử lý. Hãy tải lại.");
            throw failure;
        }
    }

    private void audit(Connection c, Long actor, long id, String type, String action, Long user, Long classId) throws SQLException {
        dao.write(c, """
                INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code,detail_json)
                VALUES(?,?,?,?,IF(? IS NULL,NULL,JSON_OBJECT('userId',?,'classId',?)))
                """, actor, type, id, action, user, user, classId);
    }

    public void purge() throws SQLException {
        new DatabaseCleanupService(jdbc, DatabaseCleanupService.Config.fromEnvironment())
                .purgeAuthLifecycleTables();
    }
}
