package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

import java.sql.*;
import java.util.*;
import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.service.QuestionBankService.Access;

/**
 * Service for 7E.3 Teacher Violation Review.
 * <p>
 * Teachers can review individual proctoring events within attempts of exams they own.
 * Reviews are immutable once created (contract does not specify update/delete).
 * All authorization checks happen here, not just in the view layer.
 */
public final class ReviewService {

    public static final class Conflict extends RuntimeException {
        public Conflict(String msg) { super(msg); }
    }

    private final JdbcUnitOfWork jdbc;
    private final AuthDao auth = new AuthDao();
    private final ViolationReviewDao reviewDao = new ViolationReviewDao();
    private final ProctoringEventDao eventDao = new ProctoringEventDao();

    public ReviewService(JdbcUnitOfWork jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Verify actor is current, active and has the required role.
     */
    private void current(Connection c, Access a, Set<String> roles) throws SQLException {
        if (a == null || a.actor() == null || !roles.contains(a.role())
                || !a.actor().roles().contains(a.role())
                || !Long.valueOf(a.actor().id()).equals(auth.active(c, a.sessionRef()))
                || !auth.roles(c, a.actor().id()).contains(a.role()))
            throw new SecurityException();
    }

    // ── List attempts with events/warnings for review ──

    public ViolationReviewDao.ReviewPage listPending(Access a, ViolationReviewDao.ReviewFilter filter)
            throws SQLException {
        if (filter.page() < 1 || filter.size() < 1 || filter.size() > 50)
            throw new IllegalArgumentException();
        return jdbc.transaction(c -> {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            current(c, a, Set.of("TEACHER", "ADMIN"));
            return reviewDao.pendingAttempts(c, a.actor().id(), filter);
        });
    }

    // ── Attempt detail: events, warnings and reviews ──

    public record AttemptDetail(
            Map<String, Object> attempt,
            List<Map<String, Object>> events,
            List<Map<String, Object>> warnings,
            List<Map<String, Object>> reviews,
            long eventCount
    ) {}

    public AttemptDetail attemptDetail(Access a, long attemptId,int page,Long eventId) throws SQLException {
        return jdbc.transaction(c -> {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            current(c, a, Set.of("TEACHER", "ADMIN"));
            // Verify ownership
            var attempt = reviewDao.attemptForReview(c, attemptId, a.actor().id(), false);
            // Events for this attempt (all of them, paginated up to 200 for detail view)
            var eventFilter = new ProctoringEventDao.Filter(
                    eventId, attemptId, null, null, null, null, null, page, 50, true, null, null);
            var eventPage = eventDao.history(c, a.actor().id(), eventFilter);
            var totals = eventDao.counts(c, eventPage.rows());
            for(var event:eventPage.rows()){
                var code=(String)event.get("event_code");
                var source=(String)event.get("source");
                long count=totals.getOrDefault(new ProctoringEventDao.Signal(attemptId,code,source),0L);
                event.put("observations",count);
                event.put("assessment",ProctoringService.evaluate(code,source,event,count));
            }
            var attemptWarnings=reviewDao.warnings(c,attemptId);
            // Reviews already recorded
            var reviews = reviewDao.byAttempt(c, attemptId);
            return new AttemptDetail(attempt, eventPage.rows(), attemptWarnings, reviews, eventPage.count());
        });
    }

    // ── Submit a review decision ──

    /**
     * Record a review for a specific event within an attempt.
     *
     * @return the generated review id
     * @throws SecurityException if the actor lacks permission
     * @throws Conflict if a review already exists for this event
     * @throws IllegalArgumentException if decision or reason is invalid
     * @throws NoSuchElementException if attempt or event not found within scope
     */
    public long submitReview(Access a, long attemptId, long eventId,
                             String decision, String reason) throws SQLException {
        // Validate inputs
        if (!ViolationReviewDao.DECISIONS.contains(decision))
            throw new IllegalArgumentException("Trạng thái review không hợp lệ: " + decision);
        if (reason != null && reason.length() > 2000)
            throw new IllegalArgumentException("Ghi chú vượt quá 2000 ký tự.");
        if (reason != null && reason.isBlank()) reason = null;
        final String cleanReason = reason == null ? null : reason.strip();
        return jdbc.transaction(c -> {
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            current(c, a, Set.of("TEACHER"));

            // Verify exam ownership and lock attempt
            var attempt = reviewDao.attemptForReview(c, attemptId, a.actor().id(), true);

            // Verify event belongs to this attempt and lock it
            reviewDao.lockEvent(c, attemptId, eventId);

            // Check for existing review (serialized by FOR UPDATE above)
            if (reviewDao.existsForEvent(c, attemptId, eventId))
                throw new Conflict("Sự kiện này đã được xem xét trước đó.");

            // Insert review
            long reviewId = reviewDao.insert(c, attemptId, eventId,
                    a.actor().id(), decision, cleanReason);

            // Audit
            reviewDao.audit(c, a.actor().id(), reviewId, "REVIEW_CREATED");

            jdbc.changed(c,Kind.REVIEW_UPDATED,((Number)attempt.get("exam_id")).longValue(),attemptId);
            return reviewId;
        });
    }

}
