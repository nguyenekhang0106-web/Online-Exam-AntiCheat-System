package vn.edu.onlineexam.service;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.UnsupportedEncodingException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPTransport;

/** One delivery attempt. Call after the challenge transaction has committed. */
public final class AccountOtpMail {
    public enum Purpose {
        REGISTER("Xác thực email đăng ký", "xác thực email đăng ký tài khoản Online Exam"),
        RESET_PASSWORD("Khôi phục mật khẩu", "đặt lại mật khẩu tài khoản Online Exam");

        private final String title;
        private final String action;

        Purpose(String title, String action) {
            this.title = title;
            this.action = action;
        }
    }

    public record Receipt(int replyCode, String messageIdFingerprint) {}

    public static final class DeliveryFailed extends Exception {
        private final String stage;
        private final int replyCode;
        private final boolean timeout;
        private final String messageIdFingerprint;

        private DeliveryFailed(String stage, int replyCode, boolean timeout, String messageIdFingerprint) {
            // SMTP replies can contain addresses or message data. Keep diagnostics generic.
            super("Không thể gửi email xác thực.");
            this.stage = stage;
            this.replyCode = replyCode;
            this.timeout = timeout;
            this.messageIdFingerprint = messageIdFingerprint;
        }

        public String stage() { return stage; }
        public int replyCode() { return replyCode; }
        public boolean timeout() { return timeout; }
        public String messageIdFingerprint() { return messageIdFingerprint; }
    }

    private enum Security { STARTTLS, IMPLICIT_TLS, LOOPBACK_TEST }

    private final Session session;
    private final InternetAddress from;
    private final String user;
    private final String password;
    private final boolean testSink;

    public static AccountOtpMail fromEnvironment() {
        return new AccountOtpMail(System.getenv());
    }

    AccountOtpMail(Map<String, String> env) {
        String host = required(env, "ACCOUNT_SMTP_HOST");
        Security security = Security.valueOf(required(env, "ACCOUNT_SMTP_SECURITY"));
        testSink = security == Security.LOOPBACK_TEST;
        if (testSink && !"127.0.0.1".equals(host)) {
            throw new IllegalArgumentException("LOOPBACK_TEST yêu cầu ACCOUNT_SMTP_HOST=127.0.0.1.");
        }
        int port = Integer.parseInt(required(env, "ACCOUNT_SMTP_PORT"));
        if (port < 1 || port > 65535) throw new IllegalArgumentException("ACCOUNT_SMTP_PORT không hợp lệ.");
        from = mailbox(required(env, "ACCOUNT_SMTP_FROM"));
        user = env.get("ACCOUNT_SMTP_USER");
        password = env.get("ACCOUNT_SMTP_PASSWORD");
        if ("your-address@gmail.example.invalid".equalsIgnoreCase(from.getAddress())
                || "your-address@gmail.example.invalid".equalsIgnoreCase(user)
                || "REPLACE_WITH_GMAIL_APP_PASSWORD".equals(password)
                || ("smtp.gmail.com".equalsIgnoreCase(host) && (user == null || user.isBlank()))) {
            throw new IllegalArgumentException("SMTP credentials are not configured");
        }
        boolean hasUser = user != null && !user.isBlank();
        boolean hasPassword = password != null && !password.isBlank();
        if (hasUser != hasPassword || (testSink && (hasUser || !isTestAddress(from)))) {
            throw new IllegalArgumentException("Cấu hình xác thực SMTP không hợp lệ.");
        }

        var properties = new Properties();
        properties.setProperty("mail.smtp.from", from.getAddress());
        properties.setProperty("mail.smtp.host", host);
        properties.setProperty("mail.smtp.port", Integer.toString(port));
        properties.setProperty("mail.smtp.auth", Boolean.toString(hasUser));
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(security == Security.STARTTLS));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(security == Security.STARTTLS));
        properties.setProperty("mail.smtp.ssl.enable", Boolean.toString(security == Security.IMPLICIT_TLS));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "5000");
        properties.setProperty("mail.smtp.writetimeout", "5000");
        properties.setProperty("mail.smtp.quitwait", "false");
        String heloName = testSink ? "localhost" : env.get("ACCOUNT_SMTP_HELO_NAME");
        if (heloName != null && !heloName.isBlank()) {
            if (!heloName.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")) {
                throw new IllegalArgumentException("ACCOUNT_SMTP_HELO_NAME không hợp lệ.");
            }
            properties.setProperty("mail.smtp.localhost", heloName);
        }
        session = Session.getInstance(properties);
    }

    public Receipt send(String recipient, Purpose purpose, String otp) throws DeliveryFailed {
        if (purpose == null || otp == null || !otp.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("Mục đích hoặc định dạng OTP không hợp lệ.");
        }
        InternetAddress to = mailbox(recipient);
        if (testSink && !isTestAddress(to)) throw new IllegalArgumentException("Test sink chỉ nhận địa chỉ .invalid.");

        String fingerprint;
        MimeMessage message;
        SMTPTransport transport;
        try {
            message = new MimeMessage(session);
            message.setFrom(new InternetAddress(from.getAddress(), "Online Exam", "UTF-8"));
            message.setRecipient(Message.RecipientType.TO, to);
            message.setSubject(purpose.title + " | Online Exam", "UTF-8");

            var plain = new MimeBodyPart();
            plain.setText("""
                    Online Exam — Hệ thống thi trực tuyến

                    %s
                    Dùng mã sau để %s:

                    %s

                    Mã có hiệu lực 5 phút và chỉ dùng một lần.
                    Lưu ý bảo mật: Không chia sẻ mã này. Nếu bạn không yêu cầu mã, hãy bỏ qua email.

                    Trân trọng,
                    Online Exam
                    Đây là email tự động.
                    """.formatted(purpose.title, purpose.action, otp), "UTF-8");
            var html = new MimeBodyPart();
            html.setText("""
                    <!doctype html>
                    <html lang="vi">
                    <head>
                      <meta charset="utf-8">
                      <meta name="viewport" content="width=device-width, initial-scale=1">
                      <meta name="color-scheme" content="light dark">
                      <meta name="supported-color-schemes" content="light dark">
                      <title>%s | Online Exam</title>
                      <style>
                        @media (prefers-color-scheme: dark) {
                          .page-bg { background-color:#161725 !important; }
                          .card { background-color:#222438 !important; color:#f3f3fc !important; }
                          .subtle { color:#cecee1 !important; }
                          .code { background-color:#34315c !important; border-color:#625c98 !important; color:#f3efff !important; }
                          .notice { background-color:#3a3020 !important; color:#ffe9ae !important; }
                          .footer { border-color:#41435a !important; }
                        }
                        @media only screen and (max-width:420px) {
                          .gutter { padding:12px !important; }
                          .section { padding-left:20px !important; padding-right:20px !important; }
                          .title { font-size:22px !important; line-height:28px !important; }
                        }
                      </style>
                    </head>
                    <body class="page-bg" style="margin:0;padding:0;background-color:#f3f4fa;font-family:'Segoe UI',Arial,sans-serif;">
                    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" class="page-bg" bgcolor="#f3f4fa" style="background-color:#f3f4fa;">
                      <tr><td align="center" class="gutter" style="padding:32px 16px;">
                        <!--[if mso]><table role="presentation" width="580" align="center" cellspacing="0" cellpadding="0" border="0"><tr><td><![endif]-->
                        <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" class="card" bgcolor="#ffffff" style="width:100%%;max-width:580px;background-color:#ffffff;border-radius:16px;color:#242438;font-family:'Segoe UI',Arial,sans-serif;">
                          <tr><td class="section" bgcolor="#5B5FC7" style="padding:22px 28px;background-color:#5B5FC7;border-radius:16px 16px 0 0;color:#ffffff;">
                            <p style="margin:0;font-size:20px;line-height:26px;font-weight:700;">Online Exam</p>
                            <p style="margin:4px 0 0;font-size:14px;line-height:20px;color:#ffffff;">Hệ thống thi trực tuyến</p>
                          </td></tr>
                          <tr><td class="section" style="padding:28px 28px 24px;">
                            <h1 class="title" style="margin:0 0 12px;font-size:26px;line-height:32px;font-weight:700;">%s</h1>
                            <p style="margin:0 0 20px;font-size:16px;line-height:24px;">Dùng mã dưới đây để %s.</p>
                            <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0">
                              <tr><td align="center" class="code" bgcolor="#eeedfd" style="padding:16px 8px;background-color:#eeedfd;border:1px solid #d7d5f5;border-radius:12px;color:#312d78;">
                                <p style="margin:0;font-family:Consolas,'Courier New',monospace;font-size:36px;line-height:44px;letter-spacing:4px;"><strong>%s</strong></p>
                              </td></tr>
                            </table>
                            <p class="subtle" style="margin:12px 0 22px;font-size:14px;line-height:22px;color:#525471;">Mã có hiệu lực <strong>5 phút</strong> và chỉ dùng <strong>một lần</strong>.</p>
                            <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0">
                              <tr><td class="notice" bgcolor="#fff3cd" style="padding:12px 16px;background-color:#fff3cd;border-radius:8px;color:#5c4109;font-size:14px;line-height:22px;">
                                <strong>Lưu ý bảo mật</strong><br>
                                Không chia sẻ mã này. Nếu bạn không yêu cầu mã, hãy bỏ qua email.
                              </td></tr>
                            </table>
                          </td></tr>
                          <tr><td class="section footer subtle" style="padding:18px 28px 24px;border-top:1px solid #e7e7f1;color:#525471;font-size:14px;line-height:22px;">
                            <p style="margin:0 0 8px;">Trân trọng,<br><strong>Online Exam</strong></p>
                            <p style="margin:0;">Đây là email tự động.</p>
                          </td></tr>
                        </table>
                        <!--[if mso]></td></tr></table><![endif]-->
                      </td></tr>
                    </table>
                    </body>
                    </html>
                    """.formatted(purpose.title, purpose.title, purpose.action, otp), "UTF-8", "html");
            var body = new MimeMultipart("alternative");
            body.addBodyPart(plain);
            body.addBodyPart(html);
            message.setContent(body);
            message.saveChanges();

            fingerprint = messageIdFingerprint(message.getMessageID());
            transport = (SMTPTransport) session.getTransport("smtp");
        } catch (MessagingException | UnsupportedEncodingException failure) {
            throw new DeliveryFailed("prepare", 0, false, "-");
        }
        String stage = "connect";
        try {
            transport.connect(user, password);
            stage = "message";
            transport.sendMessage(message, new Address[]{to});
            return new Receipt(replyCode(transport.getLastReturnCode()), fingerprint);
        } catch (MessagingException failure) {
            int code = failureCode(transport, failure);
            throw new DeliveryFailed(stage, code, timedOut(failure), fingerprint);
        } finally {
            // A QUIT failure after DATA was accepted does not undo delivery.
            try { transport.close(); } catch (MessagingException ignored) { }
        }
    }

    private static int failureCode(SMTPTransport transport, MessagingException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SMTPSendFailedException send) return replyCode(send.getReturnCode());
            if (cause instanceof SMTPAddressFailedException address) return replyCode(address.getReturnCode());
        }
        int code = transport.getLastReturnCode();
        return code >= 400 ? replyCode(code) : 0;
    }

    private static boolean timedOut(MessagingException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    private static int replyCode(int code) {
        return code >= 200 && code <= 599 ? code : 0;
    }

    private static String messageIdFingerprint(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static InternetAddress mailbox(String raw) {
        if (raw != null && raw.length() <= 254 && raw.chars().noneMatch(Character::isISOControl)) {
            try {
                var address = new InternetAddress(raw, true);
                address.validate();
                if (!address.isGroup() && raw.equals(address.getAddress())) return address;
            } catch (MessagingException ignored) { }
        }
        throw new IllegalArgumentException("Địa chỉ SMTP không hợp lệ.");
    }

    private static String required(Map<String, String> env, String key) {
        String value = env.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Thiếu " + key + ".");
        return value.strip();
    }

    private static boolean isTestAddress(InternetAddress address) {
        return address.getAddress().toLowerCase(java.util.Locale.ROOT).endsWith(".invalid");
    }
}
