package vn.edu.onlineexam.controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.AccountLifecycleService;
import vn.edu.onlineexam.service.AccountLifecycleService.Delivery;
import vn.edu.onlineexam.service.AccountLifecycleService.ResetGrant;
import vn.edu.onlineexam.service.AccountOtpMail;
import vn.edu.onlineexam.service.AccountOtpMail.Purpose;
import vn.edu.onlineexam.websocket.DashboardSockets;
import vn.edu.onlineexam.websocket.LiveCameraSocket;

@WebServlet(urlPatterns = {"/register", "/forgot-password", "/admin/registrations"}, loadOnStartup = 1)
public final class AccountLifecycleServlet extends HttpServlet {
    public static final String ENABLED = "accountLifecycleEnabled";
    private static final String GENERIC = "Nếu yêu cầu đủ điều kiện, bạn sẽ nhận được email chứa mã xác thực.";
    private static final String BAD_CODE = "Mã không hợp lệ hoặc đã hết hạn. Kiểm tra lại hoặc gửi mã mới.";
    private static final String MAIL_UNCONFIGURED = "Dịch vụ email chưa được cấu hình. Hiện chưa thể gửi mã xác thực.";
    private static final System.Logger LOG = System.getLogger(AccountLifecycleServlet.class.getName());
    private record Flow(String email, String nonce) {}
    private AccountLifecycleService accounts;
    private AccountOtpMail mail;
    private ThreadPoolExecutor delivery;
    private ScheduledExecutorService maintenance;

    @Override public void init() {
        if (!"1".equals(System.getenv("ACCOUNT_LIFECYCLE_ENABLED"))) return;
        try {
            accounts = new AccountLifecycleService(System.getenv("ACCOUNT_OTP_HMAC_SECRET"));
        } catch (IllegalArgumentException invalid) {
            LOG.log(System.Logger.Level.ERROR, "Account registration and recovery configuration is invalid");
            return;
        }
        try {
            mail = AccountOtpMail.fromEnvironment();
            delivery = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(32));
        } catch (IllegalArgumentException invalid) {
            LOG.log(System.Logger.Level.INFO, "Account pages available; email delivery is not configured");
        }
        maintenance = Executors.newSingleThreadScheduledExecutor();
        maintenance.scheduleWithFixedDelay(() -> {
            try { accounts.purge(); }
            catch (SQLException | RuntimeException failure) { LOG.log(System.Logger.Level.WARNING, "Account lifecycle retention job failed"); }
        }, 1, 5, TimeUnit.MINUTES);
        getServletContext().setAttribute(ENABLED, Boolean.TRUE);
    }

    @Override public void destroy() {
        getServletContext().removeAttribute(ENABLED);
        if (delivery != null) delivery.shutdownNow();
        if (maintenance != null) maintenance.shutdownNow();
    }

    private boolean ready(HttpServletResponse res) throws IOException {
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' https:; script-src 'self'; style-src 'self'; "
                + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'");
        if (accounts != null) return true;
        res.sendError(503);
        return false;
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        if (!ready(res)) return;
        try {
            if (admin(req)) { showAdmin(req, res, null); return; }
            HttpSession session = req.getSession();
            if (session.getAttribute("sessionRef") != null) { redirect(req, res, "/login"); return; }
            synchronized (session) {
                if (session.getAttribute("csrf") == null) session.setAttribute("csrf", UUID.randomUUID().toString());
            }
            boolean register = register(req);
            String stage = req.getParameter("step");
            if ("otp".equals(stage) && session.getAttribute(flowKey(register)) != null) {
                publicPage(req, res, "otp", null);
            } else if (register && "pending".equals(stage) && Boolean.TRUE.equals(session.getAttribute("registrationPending"))) {
                publicPage(req, res, "pending", null);
            } else if (!register && "reset".equals(stage) && session.getAttribute("passwordResetGrant") != null) {
                publicPage(req, res, "reset", null);
            } else {
                publicPage(req, res, "start", null);
            }
        } catch (IllegalArgumentException invalid) { res.sendError(400); }
        catch (SQLException unavailable) { res.sendError(503); }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        if (!ready(res)) return;
        HttpSession session = req.getSession(false);
        if (session == null || req.getQueryString() != null || req.getContentLengthLong() > 65536
                || req.getContentType() == null || !"application/x-www-form-urlencoded".equalsIgnoreCase(req.getContentType().split(";", 2)[0])) {
            res.sendError(400); return;
        }
        String action = req.getParameter("action");
        if (action == null) { res.sendError(400); return; }
        if (admin(req)) { decide(req, res, session, action); return; }
        if (session.getAttribute("sessionRef") != null) { res.sendError(409); return; }

        boolean register = register(req);
        String path = req.getServletPath();
        Purpose purpose = register ? Purpose.REGISTER : Purpose.RESET_PASSWORD;
        String errorStage = "start";
        try {
            switch (action) {
                case "start" -> {
                    only(req, register ? Set.of("csrf", "action", "email", "name", "phone", "password", "confirmation")
                            : Set.of("csrf", "action", "email"));
                    if (!canSend(req, res, "start")) return;
                    String email = AccountLifecycleService.email(req.getParameter("email"));
                    Flow flow = flowFor(session, register, email);
                    if (register) {
                        char[] password = chars(req, "password"), confirm = chars(req, "confirmation");
                        try {
                            enqueue(accounts.register(email, req.getParameter("name"), req.getParameter("phone"),
                                    password, confirm, flow.nonce(), req.getRemoteAddr()));
                        } finally { Arrays.fill(password, '\0'); Arrays.fill(confirm, '\0'); }
                    } else {
                        enqueue(accounts.requestReset(email, flow.nonce(), req.getRemoteAddr()));
                    }
                    markSent(session, register);
                    redirect(req, res, path + "?step=otp");
                }
                case "resend" -> {
                    only(req, Set.of("csrf", "action"));
                    Flow flow = (Flow) session.getAttribute(flowKey(register));
                    if (flow == null) { redirect(req, res, path); return; }
                    if (!canSend(req, res, "otp")) return;
                    enqueue(register ? accounts.resendRegistration(flow.email(), flow.nonce(), req.getRemoteAddr())
                            : accounts.requestReset(flow.email(), flow.nonce(), req.getRemoteAddr()));
                    markSent(session, register);
                    redirect(req, res, path + "?step=otp");
                }
                case "verify" -> {
                    errorStage = "otp";
                    only(req, Set.of("csrf", "action", "otp"));
                    Flow flow = (Flow) session.getAttribute(flowKey(register));
                    if (flow == null) { redirect(req, res, path); return; }
                    String input = req.getParameter("otp");
                    String otp = input == null ? "" : input.strip();
                    if (!otp.matches("[0-9]{6}")) throw new IllegalArgumentException("Nhập đủ 6 chữ số.");
                    var checked = accounts.verify(purpose, flow.email(), flow.nonce(), req.getRemoteAddr(), otp);
                    if (!checked.accepted()) { res.setStatus(400); publicPage(req, res, "otp", BAD_CODE); return; }
                    synchronized (session) {
                        if (session.getAttribute(flowKey(register)) != flow) { redirect(req, res, path); return; }
                        session.removeAttribute(flowKey(register));
                        if (register) session.setAttribute("registrationPending", true);
                        else session.setAttribute("passwordResetGrant", checked.grant());
                    }
                    redirect(req, res, path + (register ? "?step=pending" : "?step=reset"));
                }
                case "reset" -> {
                    errorStage = "reset";
                    if (register) { res.sendError(400); return; }
                    only(req, Set.of("csrf", "action", "password", "confirmation"));
                    ResetGrant grant = (ResetGrant) session.getAttribute("passwordResetGrant");
                    if (grant == null) { redirect(req, res, path); return; }
                    char[] password = chars(req, "password"), confirm = chars(req, "confirmation");
                    AccountLifecycleService.ResetResult result;
                    try { result = accounts.reset(grant, password, confirm); }
                    finally { Arrays.fill(password, '\0'); Arrays.fill(confirm, '\0'); }
                    synchronized (session) {
                        if (session.getAttribute("passwordResetGrant") == grant) session.removeAttribute("passwordResetGrant");
                        if (result.changed()) session.setAttribute("passwordRecovered", true);
                    }
                    if (!result.changed()) {
                        res.setStatus(400); publicPage(req, res, "start", "Quyền đặt lại mật khẩu đã hết hiệu lực. Hãy yêu cầu mã mới.");
                        return;
                    }
                    revokeSockets(result.revoked());
                    redirect(req, res, "/login");
                }
                default -> res.sendError(400);
            }
        } catch (IllegalArgumentException invalid) {
            res.setStatus(400);
            publicPage(req, res, errorStage, invalid.getMessage());
        } catch (SQLException unavailable) {
            LOG.log(System.Logger.Level.WARNING, "Account request database operation failed (" + unavailable.getErrorCode() + ")");
            res.sendError(503);
        }
    }

    private boolean canSend(HttpServletRequest req, HttpServletResponse res, String stage) throws ServletException, IOException {
        if (mail != null) return true;
        res.setStatus(503);
        publicPage(req, res, stage, MAIL_UNCONFIGURED);
        return false;
    }

    private void revokeSockets(List<String> revoked) {
        if (revoked.isEmpty()) return;
        Set<String> refs = Set.copyOf(revoked);
        try { maintenance.execute(() -> {
            DashboardSockets.revokeSessions(getServletContext(), refs);
            LiveCameraSocket.revokeSessions(refs);
        }); } catch (RejectedExecutionException stopping) {
            // Socket health checks also read login_sessions and close revoked connections.
        }
    }

    private void enqueue(Delivery message) {
        if (message == null) return;
        try {
            delivery.execute(() -> {
                boolean sent = false;
                try {
                    if (!accounts.awaitingDelivery(message)) return;
                    mail.send(message.email(), message.purpose(), message.otp());
                    sent = true;
                } catch (AccountOtpMail.DeliveryFailed | SQLException | RuntimeException unavailable) {
                    LOG.log(System.Logger.Level.WARNING, "Account verification email delivery failed");
                }
                completeDelivery(message, sent);
            });
        } catch (RejectedExecutionException busy) {
            completeDelivery(message, false);
        }
    }

    private void completeDelivery(Delivery message, boolean sent) {
        try { accounts.deliveryResult(message, sent); }
        catch (SQLException | RuntimeException unavailable) {
            LOG.log(System.Logger.Level.WARNING, "Account verification email status update failed");
        }
    }

    private static void only(HttpServletRequest req, Set<String> fields) {
        for (var entry : req.getParameterMap().entrySet()) {
            if (!fields.contains(entry.getKey()) || entry.getValue().length != 1) {
                throw new IllegalArgumentException("Yêu cầu chứa trường không hợp lệ.");
            }
        }
    }

    private static char[] chars(HttpServletRequest req, String key) {
        String value = req.getParameter(key);
        return value == null ? new char[0] : value.toCharArray();
    }

    private static Flow flowFor(HttpSession session, boolean register, String email) {
        synchronized (session) {
            String key = flowKey(register);
            Flow flow = (Flow) session.getAttribute(key);
            if (flow != null && flow.email().equals(email)) return flow;
            flow = new Flow(email, AccountLifecycleService.nonce());
            session.setAttribute(key, flow);
            return flow;
        }
    }

    private static boolean register(HttpServletRequest req) { return "/register".equals(req.getServletPath()); }
    private static boolean admin(HttpServletRequest req) { return "/admin/registrations".equals(req.getServletPath()); }
    private static String flowKey(boolean register) { return register ? "registerOtpFlow" : "recoverOtpFlow"; }

    private static void markSent(HttpSession session, boolean register) {
        session.setAttribute(flowKey(register) + "Sent", System.currentTimeMillis());
    }

    private void publicPage(HttpServletRequest req, HttpServletResponse res, String stage, String error) throws ServletException, IOException {
        boolean register = register(req);
        req.setAttribute("isRegistration", register);
        req.setAttribute("stage", stage);
        req.setAttribute("formError", error);
        if ("otp".equals(stage)) {
            Long sentAt = (Long) req.getSession().getAttribute(flowKey(register) + "Sent");
            long remaining = sentAt == null ? 0 : Math.max(0, Math.min(60, (sentAt + 60_000L - System.currentTimeMillis() + 999) / 1000));
            req.setAttribute("resendSeconds", remaining);
            req.setAttribute("genericNotice", GENERIC);
        }
        req.getRequestDispatcher("/WEB-INF/views/account-lifecycle.jsp").forward(req, res);
    }

    private void showAdmin(HttpServletRequest req, HttpServletResponse res, String error) throws SQLException, ServletException, IOException {
        AuthUser actor = (AuthUser) req.getAttribute("authenticatedUser");
        String id = req.getParameter("id");
        if (id != null) {
            var row = accounts.detail(actor, Long.parseLong(id));
            if (row == null) { res.sendError(404); return; }
            req.setAttribute("row", row);
            if ("PENDING_APPROVAL".equals(row.state())) req.setAttribute("schoolClasses", accounts.classes(actor, req.getParameter("classQuery")));
        } else {
            String status = Optional.ofNullable(req.getParameter("status")).orElse("PENDING_APPROVAL");
            int page = Integer.parseInt(Optional.ofNullable(req.getParameter("page")).orElse("1"));
            req.setAttribute("registrations", accounts.registrations(actor, status, req.getParameter("q"), page));
            req.setAttribute("registrationStatus", status);
            req.setAttribute("registrationPage", page);
        }
        req.setAttribute("formError", error);
        req.getRequestDispatcher("/WEB-INF/views/admin/registrations.jsp").forward(req, res);
    }

    private void decide(HttpServletRequest req, HttpServletResponse res, HttpSession session, String action) throws IOException, ServletException {
        try {
            boolean approve = "approve".equals(action);
            if (!approve && !"reject".equals(action)) { res.sendError(400); return; }
            only(req, approve ? Set.of("csrf", "action", "id", "studentCode", "classId") : Set.of("csrf", "action", "id"));
            long id = Long.parseLong(req.getParameter("id"));
            long classId = approve ? Long.parseLong(req.getParameter("classId")) : 0;
            accounts.decide((AuthUser) req.getAttribute("authenticatedUser"), (String) session.getAttribute("sessionRef"), id,
                    approve, req.getParameter("studentCode"), classId);
            redirect(req, res, "/admin/registrations?id=" + id);
        } catch (SecurityException denied) { res.sendError(403); }
        catch (NoSuchElementException missing) { res.sendError(404); }
        catch (IllegalArgumentException invalid) { res.sendError(400); }
        catch (AccountLifecycleService.Conflict conflict) {
            res.setStatus(409);
            try { showAdmin(req, res, conflict.getMessage()); }
            catch (SQLException unavailable) { res.sendError(503); }
        } catch (SQLException unavailable) { res.sendError(503); }
    }

    private static void redirect(HttpServletRequest req, HttpServletResponse res, String path) {
        res.setStatus(303);
        res.setHeader("Location", req.getContextPath() + path);
    }
}
