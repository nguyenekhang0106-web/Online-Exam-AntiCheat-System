package vn.edu.onlineexam.service;

import jakarta.mail.Session;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Standalone SMTP transport regression with a loopback, in-memory sink. */
public final class VerifyAccountOtpMail {
    private static final String FROM = "sender@example.invalid";
    private static final String TO = "student@example.invalid";
    private static final String CODE = "012345";
    private static final Pattern TEXT_OTP = Pattern.compile("(?m)^([0-9]{6})$");
    private static final Pattern HTML_OTP = Pattern.compile("<strong>([0-9]{6})</strong>");

    private enum Mode { ACCEPT, REJECT_DATA, NO_GREETING }

    public static void main(String[] args) throws Exception {
        Path previews = args.length == 0 ? null : Files.createDirectories(Path.of(args[0]));
        for (var purpose : AccountOtpMail.Purpose.values()) {
            String raw = exchange(Mode.ACCEPT, "LOOPBACK_TEST", purpose, false);
            var mail = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
            String subject = purpose == AccountOtpMail.Purpose.REGISTER ? "Xác thực email đăng ký" : "Khôi phục mật khẩu";
            String action = purpose == AccountOtpMail.Purpose.REGISTER ? "xác thực email đăng ký" : "đặt lại mật khẩu";
            check(mail.getSubject().startsWith(subject) && !mail.getSubject().contains(CODE), "Distinct subject without OTP");
            var sender = (InternetAddress) mail.getFrom()[0];
            check(FROM.equals(sender.getAddress()) && "Online Exam".equals(sender.getPersonal()), "Sender display name and mailbox");
            check(mail.getAllRecipients().length == 1 && TO.equals(mail.getAllRecipients()[0].toString()), "Expected sink recipient");
            check(mail.isMimeType("multipart/alternative"), "MIME alternatives");
            var body = (MimeMultipart) mail.getContent();
            check(body.getCount() == 2 && body.getBodyPart(0).isMimeType("text/plain")
                    && body.getBodyPart(1).isMimeType("text/html"), "Plain text and HTML");
            for (int i = 0; i < 2; i++) {
                var part = body.getBodyPart(i);
                String text = (String) part.getContent();
                check("UTF-8".equalsIgnoreCase(new ContentType(part.getContentType()).getParameter("charset")), "UTF-8 MIME part");
                check(text.contains(subject) && text.contains(action) && text.contains("Hệ thống thi trực tuyến")
                        && text.contains("5 phút") && text.contains("một lần") && text.contains("Không chia sẻ mã này"), "Vietnamese content and security guidance");
            }
            String plain = (String) body.getBodyPart(0).getContent();
            String html = (String) body.getBodyPart(1).getContent();
            check(CODE.equals(oneOtp(TEXT_OTP, plain)) && CODE.equals(oneOtp(HTML_OTP, html)), "Identical contiguous six-digit OTP in both parts");
            if (previews != null) {
                String name = purpose.name().toLowerCase(Locale.ROOT).replace('_', '-');
                Files.writeString(previews.resolve(name + ".html"), html);
                Files.writeString(previews.resolve(name + ".txt"), plain);
            }
        }
        exchange(Mode.REJECT_DATA, "LOOPBACK_TEST", AccountOtpMail.Purpose.REGISTER, true);
        exchange(Mode.NO_GREETING, "LOOPBACK_TEST", AccountOtpMail.Purpose.RESET_PASSWORD, true);
        check(exchange(Mode.ACCEPT, "STARTTLS", AccountOtpMail.Purpose.REGISTER, true).isEmpty(),
                "Required STARTTLS must fail before DATA against plaintext sink");
        try {
            new AccountOtpMail(settings(1, "LOOPBACK_TEST")).send("someone@example.com", AccountOtpMail.Purpose.REGISTER, CODE);
            throw new AssertionError("Test sink allowed real address");
        } catch (IllegalArgumentException expected) { }
        System.out.println("PASS SMTP sink, Vietnamese HTML/plain templates, rejected delivery, timeout, required STARTTLS and test recipient guard");
    }

    private static String exchange(Mode mode, String security, AccountOtpMail.Purpose purpose, boolean expectFailure) throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            // Closing the listener unblocks accept if send fails before connecting.
            var fixture = new FutureTask<>(() -> smtp(listener, mode));
            Thread.ofVirtual().start(fixture);
            try {
                var receipt = new AccountOtpMail(settings(listener.getLocalPort(), security)).send(TO, purpose, CODE);
                check(!expectFailure && receipt.replyCode() == 250
                        && receipt.messageIdFingerprint().matches("[0-9a-f]{32}"), "SMTP acceptance diagnostics");
            } catch (AccountOtpMail.DeliveryFailed failure) {
                check(expectFailure && failure.getCause() == null && !failure.getMessage().contains(CODE), "Sanitized SMTP failure");
                if (mode == Mode.REJECT_DATA) {
                    check(failure.replyCode() == 554 && "message".equals(failure.stage())
                            && !failure.timeout(), "DATA rejection diagnostics");
                } else if (mode == Mode.NO_GREETING) {
                    check(failure.replyCode() == 0 && "connect".equals(failure.stage())
                            && failure.timeout(), "SMTP timeout diagnostics");
                }
            }
            return fixture.get(10, TimeUnit.SECONDS);
        }
    }

    private static String smtp(ServerSocket listener, Mode mode) throws IOException {
        try (var socket = listener.accept()) {
            socket.setSoTimeout(8000);
            var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            var out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.US_ASCII));
            if (mode == Mode.NO_GREETING) {
                while (in.readLine() != null) { }
                return "";
            }
            reply(out, "220 smtp.example.invalid");
            var data = new StringBuilder();
            for (String line; (line = in.readLine()) != null; ) {
                String command = line.split(" ", 2)[0].toUpperCase(Locale.ROOT);
                switch (command) {
                    case "EHLO", "HELO", "RSET" -> reply(out, "250 OK");
                    case "RCPT" -> {
                        check(line.equalsIgnoreCase("RCPT TO:<" + TO + ">"), "Envelope recipient matches the message");
                        reply(out, "250 OK");
                    }
                    case "MAIL" -> {
                        check(line.startsWith("MAIL FROM:<" + FROM + ">"), "Envelope sender remains the configured mailbox");
                        reply(out, "250 OK");
                    }
                    case "DATA" -> {
                        reply(out, "354 End with dot");
                        while ((line = in.readLine()) != null && !line.equals(".")) data.append(line).append("\r\n");
                        reply(out, mode == Mode.REJECT_DATA ? "554 fixture rejection " + CODE : "250 Accepted");
                    }
                    case "QUIT" -> { return data.toString(); }
                    default -> reply(out, "500 Unsupported");
                }
            }
            return data.toString();
        }
    }

    private static void reply(BufferedWriter out, String line) throws IOException {
        out.write(line + "\r\n");
        out.flush();
    }

    private static Map<String, String> settings(int port, String security) {
        return Map.of("ACCOUNT_SMTP_HOST", "127.0.0.1", "ACCOUNT_SMTP_PORT", Integer.toString(port),
                "ACCOUNT_SMTP_SECURITY", security, "ACCOUNT_SMTP_FROM", FROM, "ACCOUNT_SMTP_HELO_NAME", "localhost");
    }

    private static String oneOtp(Pattern pattern, String body) {
        var match = pattern.matcher(body);
        check(match.find(), "Single uninterrupted OTP text");
        String code = match.group(1);
        check(!match.find(), "Exactly one OTP block");
        return code;
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
