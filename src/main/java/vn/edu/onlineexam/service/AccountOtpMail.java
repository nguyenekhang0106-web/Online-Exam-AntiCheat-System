package vn.edu.onlineexam.service;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.util.Map;
import java.util.Properties;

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

    public static final class DeliveryFailed extends Exception {
        private DeliveryFailed() {
            // SMTP replies can contain addresses or message data. Keep diagnostics generic.
            super("Không thể gửi email xác thực.");
        }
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
        properties.setProperty("mail.from", from.getAddress());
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

    public void send(String recipient, Purpose purpose, String otp) throws DeliveryFailed {
        if (purpose == null || otp == null || !otp.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("Mục đích hoặc định dạng OTP không hợp lệ.");
        }
        InternetAddress to = mailbox(recipient);
        if (testSink && !isTestAddress(to)) throw new IllegalArgumentException("Test sink chỉ nhận địa chỉ .invalid.");

        try {
            var message = new MimeMessage(session);
            message.setFrom(from);
            message.setRecipient(Message.RecipientType.TO, to);
            message.setSubject(purpose.title + " | Online Exam", "UTF-8");

            var plain = new MimeBodyPart();
            plain.setText("Dùng mã " + otp + " để " + purpose.action
                    + ". Mã có hiệu lực 5 phút và chỉ dùng một lần. Không chia sẻ mã này."
                    + " Nếu bạn không yêu cầu mã, hãy bỏ qua email.", "UTF-8");
            var html = new MimeBodyPart();
            html.setText("""
                    <!doctype html><html lang="vi"><body style="font-family:Arial,sans-serif;color:#242424">
                    <h1 style="color:#5145a6">%s</h1>
                    <p>Dùng mã dưới đây để %s.</p>
                    <p style="font-size:28px;letter-spacing:6px"><strong>%s</strong></p>
                    <p>Mã có hiệu lực 5 phút và chỉ dùng một lần. Không chia sẻ mã này.</p>
                    <p>Nếu bạn không yêu cầu mã, hãy bỏ qua email.</p>
                    </body></html>
                    """.formatted(purpose.title, purpose.action, otp), "UTF-8", "html");
            var body = new MimeMultipart("alternative");
            body.addBodyPart(plain);
            body.addBodyPart(html);
            message.setContent(body);
            message.saveChanges();

            var transport = session.getTransport("smtp");
            try {
                transport.connect(user, password);
                transport.sendMessage(message, new Address[]{to});
            } finally {
                // A QUIT failure after DATA was accepted does not undo delivery.
                try { transport.close(); } catch (MessagingException ignored) { }
            }
        } catch (MessagingException failure) {
            throw new DeliveryFailed();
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
