package vn.edu.onlineexam.service;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Standalone SMTP transport regression with a loopback, in-memory sink. */
public final class VerifyAccountOtpMail {
    private static final String FROM = "sender@example.invalid";
    private static final String TO = "student@example.invalid";
    private static final String CODE = "012345";

    private enum Mode { ACCEPT, REJECT_DATA, NO_GREETING }

    public static void main(String[] args) throws Exception {
        for (var purpose : AccountOtpMail.Purpose.values()) {
            String raw = exchange(Mode.ACCEPT, "LOOPBACK_TEST", purpose, false);
            var mail = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
            String subject = purpose == AccountOtpMail.Purpose.REGISTER ? "Xác thực email đăng ký" : "Khôi phục mật khẩu";
            check(mail.getSubject().startsWith(subject) && !mail.getSubject().contains(CODE), "Distinct subject without OTP");
            check(mail.getAllRecipients().length == 1 && TO.equals(mail.getAllRecipients()[0].toString()), "Expected sink recipient");
            check(mail.isMimeType("multipart/alternative"), "MIME alternatives");
            var body = (MimeMultipart) mail.getContent();
            check(body.getCount() == 2 && body.getBodyPart(0).isMimeType("text/plain")
                    && body.getBodyPart(1).isMimeType("text/html"), "Plain text and HTML");
            for (int i = 0; i < 2; i++) {
                String text = (String) body.getBodyPart(i).getContent();
                check(text.contains(CODE) && text.contains("5 phút"), "UTF-8 message and six-digit fixture");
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
                new AccountOtpMail(settings(listener.getLocalPort(), security)).send(TO, purpose, CODE);
                check(!expectFailure, "Expected SMTP failure");
            } catch (AccountOtpMail.DeliveryFailed failure) {
                check(expectFailure && failure.getCause() == null && !failure.getMessage().contains(CODE), "Sanitized SMTP failure");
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
                    case "EHLO", "HELO", "MAIL", "RCPT", "RSET" -> reply(out, "250 OK");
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

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
