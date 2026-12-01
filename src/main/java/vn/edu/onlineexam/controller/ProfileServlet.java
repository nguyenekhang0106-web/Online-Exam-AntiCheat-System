package vn.edu.onlineexam.controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import vn.edu.onlineexam.model.AccountProfile;
import vn.edu.onlineexam.model.AccountProfile.EditableInput;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.AccountProfileService;
import vn.edu.onlineexam.websocket.DashboardSockets;
import vn.edu.onlineexam.websocket.LiveCameraSocket;

@WebServlet({"/admin/profile", "/teacher/profile", "/student/profile"})
public final class ProfileServlet extends HttpServlet {
    private static final String CSP_POLICY =
            "default-src 'self'; img-src 'self' https:; style-src 'self'; script-src 'self'; "
            + "connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'";

    private static final Set<String> PROFILE_ALLOWED_FIELDS =
            Set.of("csrf", "action", "version", "name", "phone", "avatarUrl");
    private static final Set<String> PASSWORD_ALLOWED_FIELDS =
            Set.of("csrf", "action", "currentPassword", "newPassword", "confirmPassword");

    private final AccountProfileService service;

    public ProfileServlet() {
        this(AccountProfileService.configured());
    }

    ProfileServlet(AccountProfileService service) {
        this.service = service;
    }

    private static boolean partial(HttpServletRequest req) {
        return "crud-form".equals(req.getHeader("X-Partial-Update"));
    }

    private static void applySecurityHeaders(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Content-Security-Policy", CSP_POLICY);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        applySecurityHeaders(req, res);
        if (partial(req)) {
            res.setHeader("X-CRUD-Region", "my-profile");
        }
        try {
            AuthUser actor = (AuthUser) req.getAttribute("authenticatedUser");
            String role = String.valueOf(req.getAttribute("roleLabel"));
            AccountProfile profile = service.view(actor, role);
            req.setAttribute("accountProfile", profile);

            var session = req.getSession(false);
            if (session != null && session.getAttribute("profileSavedMessage") != null) {
                req.setAttribute("profileSavedMessage", session.getAttribute("profileSavedMessage"));
                session.removeAttribute("profileSavedMessage");
            }
            req.getRequestDispatcher("/WEB-INF/views/profile.jsp").forward(req, res);
        } catch (SecurityException denied) {
            res.sendError(403);
        } catch (NoSuchElementException missing) {
            res.sendError(404);
        } catch (SQLException | IllegalStateException unavailable) {
            res.sendError(503);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        applySecurityHeaders(req, res);
        var session = req.getSession(false);
        if (session == null) {
            res.sendError(403);
            return;
        }
        AuthUser actor = (AuthUser) req.getAttribute("authenticatedUser");
        String sessionRef = (String) session.getAttribute("sessionRef");
        String role = String.valueOf(req.getAttribute("roleLabel"));
        String action = req.getParameter("action");
        if (action == null || action.isBlank()) action = "profile";

        try {
            if (req.getQueryString() != null && !req.getQueryString().isBlank()) {
                throw new IllegalArgumentException("Không chấp nhận tham số truy vấn trên thao tác cập nhật.");
            }
            switch (action) {
                case "profile", "clearAvatar" -> {
                    ensureAllowedFields(req, PROFILE_ALLOWED_FIELDS);
                    boolean clearAvatar = "clearAvatar".equals(action);
                    req.setAttribute("draftInput", new EditableInput(
                            req.getParameter("name"),
                            req.getParameter("phone"),
                            clearAvatar ? "" : req.getParameter("avatarUrl")));
                    req.setAttribute("draftVersion", req.getParameter("version"));
                    service.updateProfile(
                            actor,
                            sessionRef,
                            req.getParameter("name"),
                            req.getParameter("phone"),
                            req.getParameter("avatarUrl"),
                            clearAvatar,
                            req.getParameter("version"));
                    completeSuccess(req, res, clearAvatar
                            ? "Đã xóa ảnh đại diện và chuyển về chữ viết tắt."
                            : "Đã cập nhật thông tin cá nhân.");
                }
                case "password" -> {
                    ensureAllowedFields(req, PASSWORD_ALLOWED_FIELDS);
                    char[] current = chars(req, "currentPassword");
                    char[] next = chars(req, "newPassword");
                    char[] confirm = chars(req, "confirmPassword");
                    List<String> revoked;
                    try {
                        revoked = service.changePassword(actor, sessionRef, current, next, confirm);
                    } finally {
                        Arrays.fill(current, '\0');
                        Arrays.fill(next, '\0');
                        Arrays.fill(confirm, '\0');
                    }
                    if (!revoked.isEmpty()) {
                        Set<String> refs = Set.copyOf(revoked);
                        DashboardSockets.revokeSessions(getServletContext(), refs);
                        LiveCameraSocket.revokeSessions(refs);
                    }
                    completeSuccess(req, res, "Đã đổi mật khẩu thành công. Các phiên đăng nhập khác đã được thu hồi.");
                }
                default -> throw new IllegalArgumentException("Thao tác không hợp lệ.");
            }
        } catch (SecurityException denied) {
            res.sendError(403);
        } catch (NoSuchElementException missing) {
            res.sendError(404);
        } catch (AccountProfileService.RateLimited limited) {
            writeError(req, res, actor, role, 429, limited.getMessage());
        } catch (AccountProfileService.Conflict conflict) {
            writeError(req, res, actor, role, 409, conflict.getMessage());
        } catch (IllegalArgumentException invalid) {
            writeError(req, res, actor, role, 400, invalid.getMessage());
        } catch (SQLException | IllegalStateException unavailable) {
            res.sendError(503);
        }
    }

    private void applySecurityHeaders(HttpServletRequest req, HttpServletResponse res) {
        applySecurityHeaders(res);
    }

    private static void ensureAllowedFields(HttpServletRequest req, Set<String> allowed) {
        for (var entry : req.getParameterMap().entrySet()) {
            if (!allowed.contains(entry.getKey()) || entry.getValue().length != 1) {
                throw new IllegalArgumentException("Yêu cầu chứa trường không được phép cập nhật.");
            }
        }
    }

    private static char[] chars(HttpServletRequest req, String key) {
        String value = req.getParameter(key);
        return value == null ? new char[0] : value.toCharArray();
    }

    private static void completeSuccess(HttpServletRequest req, HttpServletResponse res, String flashMessage)
            throws IOException {
        if (partial(req)) {
            res.setStatus(204);
            return;
        }
        req.getSession().setAttribute("profileSavedMessage", flashMessage);
        res.setStatus(303);
        res.setHeader("Location", req.getContextPath() + req.getServletPath());
    }

    private void writeError(
            HttpServletRequest req,
            HttpServletResponse res,
            AuthUser actor,
            String role,
            int status,
            String message) throws ServletException, IOException {
        res.setStatus(status);
        if (partial(req)) {
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().print(message);
            return;
        }
        try {
            req.setAttribute("accountProfile", service.view(actor, role));
            req.setAttribute("profileError", message);
            req.getRequestDispatcher("/WEB-INF/views/profile.jsp").forward(req, res);
        } catch (SQLException | RuntimeException fallbackErr) {
            res.sendError(status, message);
        }
    }
}
