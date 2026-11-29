package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import vn.edu.onlineexam.dao.ViolationReviewDao;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

/**
 * 7E.3 — Teacher Violation Review.
 * <p>
 * GET  /{teacher,admin}/proctoring/reviews         — list attempts with events to review
 * GET  /{teacher,admin}/proctoring/reviews/detail   — attempt detail (events, warnings, reviews)
 * POST /teacher/proctoring/reviews/submit           — record a review decision
 */
@WebServlet({
        "/teacher/proctoring/reviews",
        "/admin/proctoring/reviews",
        "/teacher/proctoring/reviews/detail",
        "/admin/proctoring/reviews/detail",
        "/teacher/proctoring/reviews/submit"
})
public final class ViolationReviewServlet extends HttpServlet {

    private final ReviewService service = new ReviewService(
            new JdbcUnitOfWork(() -> ConnectionFactory.fromEnvironment().open()));

    // ── Helpers ──

    private static boolean partial(HttpServletRequest req) {
        return "crud-form".equals(req.getHeader("X-Partial-Update"));
    }

    private static void writeError(HttpServletRequest req, HttpServletResponse res, int status, String message)
            throws IOException {
        if (partial(req) && message != null && !message.isBlank()) {
            res.setStatus(status);
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().print(message);
            return;
        }
        res.sendError(status);
    }

    private static String blank(HttpServletRequest r, String key) {
        String v = r.getParameter(key);
        return v == null || v.isBlank() ? null : v;
    }

    private static Long longParam(HttpServletRequest r, String key) {
        String v = r.getParameter(key);
        if (v == null || v.isBlank()) return null;
        long n = Long.parseLong(v);
        if (n < 1) throw new IllegalArgumentException();
        return n;
    }

    // ── GET ──

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {
        res.setHeader("Cache-Control", "no-store");

        // Only TEACHER and ADMIN
        String role = (String) req.getAttribute("roleLabel");
        if (!"TEACHER".equals(role) && !"ADMIN".equals(role)) {
            res.sendError(403);
            return;
        }

        try {
            String path = req.getServletPath();
            if (path.endsWith("/submit")) { res.sendError(405); return; }
            if (path.endsWith("/detail")) {
                doGetDetail(req, res);
            } else {
                doGetList(req, res);
            }
        } catch (IllegalArgumentException e) {
            res.sendError(400);
        } catch (SecurityException e) {
            res.sendError(403);
        } catch (NoSuchElementException e) {
            res.sendError(404);
        } catch (SQLException e) {
            getServletContext().log("Lỗi đọc dữ liệu review.");
            res.sendError(503);
        }
    }

    private void doGetList(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException, SQLException {
        int page = Integer.parseInt(Objects.requireNonNullElse(req.getParameter("page"), "1"));
        int size = Integer.parseInt(Objects.requireNonNullElse(req.getParameter("size"), "20"));
        if (page < 1 || size < 1 || size > 50) throw new IllegalArgumentException();

        var filter = new ViolationReviewDao.ReviewFilter(
                longParam(req, "attempt"),
                longParam(req, "student"),
                blank(req, "studentCode"),
                blank(req, "status"),
                blank(req, "q"),
                page, size
        );

        var access = ProctoringEventServlet.access(req);
        var result = service.listPending(access, filter);

        req.setAttribute("filter", filter);
        req.setAttribute("result", result);
        req.setAttribute("pageNumber", page);
        req.setAttribute("pageSize", size);
        req.getRequestDispatcher("/WEB-INF/views/proctoring/reviews.jsp").forward(req, res);
    }

    private void doGetDetail(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException, SQLException {
        if (partial(req)) res.setHeader("X-CRUD-Region", "review-detail");
        Long attemptId = longParam(req, "attempt");
        if (attemptId == null) throw new IllegalArgumentException();

        var access = ProctoringEventServlet.access(req);
        int page=Integer.parseInt(Objects.requireNonNullElse(req.getParameter("page"),"1"));
        if(page<1)throw new IllegalArgumentException();
        req.setAttribute("eventPage",page);
        var detail = service.attemptDetail(access, attemptId,page,longParam(req,"event"));

        req.setAttribute("detail", detail);
        req.getRequestDispatcher("/WEB-INF/views/proctoring/review-detail.jsp").forward(req, res);
    }

    // ── POST ──

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res)
            throws IOException {
        res.setHeader("Cache-Control", "no-store");

        // Only TEACHER can submit reviews
        if (!"TEACHER".equals(req.getAttribute("roleLabel"))) {
            res.sendError(403);
            return;
        }

        if (!req.getServletPath().endsWith("/submit")) {
            res.sendError(405);
            return;
        }

        try {
            Long attemptId = longParam(req, "attempt");
            Long eventId = longParam(req, "event");
            String decision = req.getParameter("decision");
            String reason = req.getParameter("reason");

            if (attemptId == null || eventId == null || decision == null)
                throw new IllegalArgumentException();

            var access = ProctoringEventServlet.access(req);
            service.submitReview(access, attemptId, eventId, decision, reason);

            if (partial(req)) {
                res.setStatus(204);
                return;
            }
            // PRG: redirect back to detail
            res.sendRedirect(req.getContextPath() + "/teacher/proctoring/reviews/detail?attempt="
                    + attemptId + "&saved=1");

        } catch (ReviewService.Conflict e) {
            writeError(req, res, 409, e.getMessage());
        } catch (IllegalArgumentException e) {
            writeError(req, res, 400, e.getMessage() != null ? e.getMessage() : "Dữ liệu xem xét chưa hợp lệ.");
        } catch (SecurityException e) {
            res.sendError(403);
        } catch (NoSuchElementException e) {
            res.sendError(404);
        } catch (SQLException e) {
            getServletContext().log("Lỗi ghi review.");
            res.sendError(503);
        }
    }
}
