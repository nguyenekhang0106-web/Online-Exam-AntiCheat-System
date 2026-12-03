package vn.edu.onlineexam.controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.SQLException;
import java.util.NoSuchElementException;
import java.util.Set;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.AccountProfileService;
import vn.edu.onlineexam.service.AvatarStorage;

@WebServlet({"/admin/profile/avatar", "/teacher/profile/avatar", "/student/profile/avatar"})
@MultipartConfig(fileSizeThreshold=0, maxFileSize=AvatarStorage.MAX_INPUT_BYTES,
        maxRequestSize=AvatarStorage.MAX_REQUEST_BYTES)
public final class ProfileAvatarServlet extends HttpServlet {
    private final AccountProfileService service = AccountProfileService.configured();
    private static final Set<String> FIELDS = Set.of("csrf", "version");

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        headers(res);
        AuthUser actor = (AuthUser) req.getAttribute("authenticatedUser");
        if (req.getParameterMap().size() != 1 || req.getParameterValues("v") == null
                || req.getParameterValues("v").length != 1) { res.sendError(404); return; }
        try {
            byte[] jpeg = service.avatarImage(actor, req.getParameter("v"));
            res.setContentType("image/jpeg");
            res.setContentLength(jpeg.length);
            res.getOutputStream().write(jpeg);
        } catch (NoSuchElementException | java.io.FileNotFoundException | java.nio.file.NoSuchFileException missing) {
            res.sendError(404);
        } catch (SecurityException denied) { res.sendError(403); }
        catch (IOException | IllegalStateException unavailable) { res.sendError(503); }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {
        headers(res);
        AuthUser actor = (AuthUser) req.getAttribute("authenticatedUser");
        var session = req.getSession(false);
        if (actor == null || session == null) { res.sendError(403); return; }
        if (!AvatarStorage.enabled()) { error(req, res, 503, "Dịch vụ tải ảnh chưa được cấu hình."); return; }
        try {
            if (req.getQueryString() != null || req.getContentType() == null
                    || !req.getContentType().startsWith("multipart/form-data")) throw invalidForm();
            var parts = req.getParts();
            if (parts.size() != 3 || !req.getParameterMap().keySet().equals(FIELDS)
                    || req.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) throw invalidForm();
            var file = req.getPart("avatar");
            if (file == null || file.getSubmittedFileName() == null || file.getSize() == 0) {
                throw new IllegalArgumentException("Hãy chọn ảnh JPG hoặc PNG trước khi tải.");
            }
            try (var input = file.getInputStream()) {
                service.uploadAvatar(actor, (String) session.getAttribute("sessionRef"), req.getParameter("version"), input);
            }
            if (partial(req)) res.setStatus(204);
            else {
                session.setAttribute("profileSavedMessage", "Đã cập nhật ảnh đại diện.");
                redirect(req, res);
            }
        } catch (AccountProfileService.Conflict conflict) { error(req, res, 409, conflict.getMessage()); }
        catch (NoSuchElementException missing) { res.sendError(403); }
        catch (AccountProfileService.RateLimited rate) { error(req, res, 429, rate.getMessage()); }
        catch (IllegalArgumentException invalid) { error(req, res, 400, invalid.getMessage()); }
        catch (SecurityException denied) { res.sendError(403); }
        catch (SQLException | IOException | IllegalStateException unavailable) {
            error(req, res, 503, "Chưa xác nhận được ảnh mới. Hãy kiểm tra ảnh hiện tại trước khi thử lại.");
        }
    }

    private static IllegalArgumentException invalidForm() {
        return new IllegalArgumentException("Yêu cầu tải ảnh chứa trường không hợp lệ.");
    }

    private static boolean partial(HttpServletRequest req) {
        return "crud-form".equals(req.getHeader("X-Partial-Update"));
    }

    private static void redirect(HttpServletRequest req, HttpServletResponse res) {
        String path = req.getServletPath();
        res.setStatus(303);
        res.setHeader("Location", req.getContextPath() + path.substring(0, path.lastIndexOf('/')));
    }

    private static void headers(HttpServletResponse res) {
        res.setHeader("Cache-Control", "private, no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
    }

    private static void error(HttpServletRequest req, HttpServletResponse res, int status, String message) throws IOException {
        if (partial(req)) {
            res.setStatus(status);
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().print(message);
        } else res.sendError(status, message);
    }
}
