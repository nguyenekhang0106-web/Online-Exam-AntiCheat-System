package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;

/**
 * Data access for {@code violation_reviews}. Caller owns the connection and transaction.
 * <p>
 * Review target: a specific proctoring event ({@code related_event_id} set) or
 * a general attempt-level decision ({@code related_event_id} NULL).
 * V6 has no UNIQUE constraint on (attempt_id, related_event_id), so the Service
 * must check for existing reviews before inserting.
 */
public final class ViolationReviewDao extends QuestionCatalogDao {

    /** Allowed decision values per V6 CHECK constraint. */
    public static final Set<String> DECISIONS = Set.of(
            "VALID_EVENT", "FALSE_POSITIVE", "WARNING");

    /**
     * Check whether a review already exists for the given event within the attempt.
     * Uses SELECT ... FOR UPDATE to serialize concurrent inserts.
     */
    public boolean existsForEvent(Connection c, long attemptId, long eventId) throws SQLException {
        return exists(c,
                "SELECT id FROM violation_reviews WHERE attempt_id=? AND related_event_id=? FOR UPDATE",
                attemptId, eventId);
    }

    /**
     * Insert a new review. Returns the generated id.
     */
    public long insert(Connection c, long attemptId, Long relatedEventId,
                       long reviewerId, String decision, String reason) throws SQLException {
        return QuestionCatalogDao.insert(c, """
                INSERT INTO violation_reviews(attempt_id, related_event_id, reviewer_id,
                    decision, reason, reviewed_at)
                VALUES (?, ?, ?, ?, ?, UTC_TIMESTAMP(3))
                """, attemptId, relatedEventId, reviewerId, decision, reason);
    }

    /**
     * Write an audit log entry for a review action.
     */
    public void audit(Connection c, long actorId, long reviewId, String action) throws SQLException {
        update(c, "INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code) VALUES(?,?,?,?)",
                actorId, "violation_reviews", reviewId, action);
    }

    /**
     * Find a single review by id. Returns empty if not found.
     */
    public Optional<Map<String, Object>> findById(Connection c, long id) throws SQLException {
        var rows = rows(c, """
                SELECT vr.id, vr.attempt_id, vr.related_event_id, vr.reviewer_id,
                       vr.decision, vr.reason, vr.reviewed_at,
                       u.full_name AS reviewer_name
                FROM violation_reviews vr
                JOIN users u ON u.id = vr.reviewer_id
                WHERE vr.id = ?
                """, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    /**
     * List reviews for a specific attempt. Used in the detail view.
     */
    public List<Map<String, Object>> byAttempt(Connection c, long attemptId) throws SQLException {
        return rows(c, """
                SELECT vr.id, vr.related_event_id, vr.reviewer_id,
                       vr.decision, vr.reason, vr.reviewed_at,
                       u.full_name AS reviewer_name,
                       pe.event_code, pe.server_received_at AS event_time
                FROM violation_reviews vr
                JOIN users u ON u.id = vr.reviewer_id
                LEFT JOIN proctoring_events pe ON pe.id = vr.related_event_id
                WHERE vr.attempt_id = ?
                ORDER BY vr.reviewed_at DESC, vr.id DESC
                """, attemptId);
    }

    /**
     * Page of attempts that have events or warnings, scoped to exams owned by the teacher.
     * Each row contains attempt info, event/warning counts and review status.
     */
    public List<Map<String,Object>> warnings(Connection c,long attemptId)throws SQLException {
        return rows(c,"SELECT id, rule_code, observed_count, applied_limit, created_at, source_event_id FROM proctoring_warnings WHERE attempt_id=? ORDER BY id",attemptId);
    }

    public record ReviewFilter(Long attemptId, Long studentId, String studentCode,
                                String reviewStatus, String query,
                                int page, int size) {}

    public record ReviewPage(long count, List<Map<String, Object>> rows) {}

    public ReviewPage pendingAttempts(Connection c, long ownerId, ReviewFilter f) throws SQLException {
        var where = new StringBuilder("""
                FROM exam_attempts a
                JOIN exams e ON e.id = a.exam_id
                JOIN users u ON u.id = a.student_id
                WHERE e.created_by = ?
                  AND EXISTS (SELECT 1 FROM proctoring_events pe WHERE pe.attempt_id = a.id)
                """);
        var args = new ArrayList<Object>();
        args.add(ownerId);

        if (f.attemptId != null) {
            where.append(" AND a.id = ?");
            args.add(f.attemptId);
        }
        if (f.studentId != null) {
            where.append(" AND a.student_id = ?");
            args.add(f.studentId);
        }
        if (f.studentCode != null) {
            where.append(" AND u.user_code = ?");
            args.add(f.studentCode);
        }
        if (f.query != null && !f.query.isBlank()) {
            String pattern = "%" + f.query.replace("!", "!!")
                    .replace("%", "!%").replace("_", "!_") + "%";
            where.append(" AND (e.title LIKE ? ESCAPE '!' OR u.full_name LIKE ? ESCAPE '!' OR u.user_code LIKE ? ESCAPE '!')");
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
        }
        if ("reviewed".equals(f.reviewStatus)) {
            where.append("""
                     AND NOT EXISTS (
                       SELECT 1 FROM proctoring_events pe2
                       WHERE pe2.attempt_id = a.id
                         AND NOT EXISTS (SELECT 1 FROM violation_reviews vr2
                                         WHERE vr2.attempt_id = a.id
                                           AND vr2.related_event_id = pe2.id))
                    """);
        } else if ("pending".equals(f.reviewStatus)) {
            where.append("""
                     AND EXISTS (
                       SELECT 1 FROM proctoring_events pe2
                       WHERE pe2.attempt_id = a.id
                         AND NOT EXISTS (SELECT 1 FROM violation_reviews vr2
                                         WHERE vr2.attempt_id = a.id
                                           AND vr2.related_event_id = pe2.id))
                    """);
        }

        long count = ((Number) one(c, "SELECT COUNT(DISTINCT a.id) n " + where, args.toArray()).get("n")).longValue();

        args.add(f.size);
        args.add((long)(f.page - 1) * f.size);

        var rows = rows(c, """
                SELECT DISTINCT a.id AS attempt_id, a.student_id, u.full_name, u.user_code,
                       e.id AS exam_id, e.title,
                       a.status AS attempt_status, a.started_at, a.total_score, a.max_score,
                       (SELECT COUNT(*) FROM proctoring_events pe WHERE pe.attempt_id = a.id) AS event_count,
                       (SELECT COUNT(*) FROM proctoring_warnings pw WHERE pw.attempt_id = a.id) AS warning_count,
                       (SELECT COUNT(*) FROM violation_reviews vr WHERE vr.attempt_id = a.id) AS review_count,
                       (SELECT COUNT(*) FROM proctoring_events pe3 WHERE pe3.attempt_id = a.id
                         AND NOT EXISTS (SELECT 1 FROM violation_reviews vr3
                                         WHERE vr3.attempt_id = a.id AND vr3.related_event_id = pe3.id)
                       ) AS pending_count
                """ + where + " ORDER BY a.started_at DESC, a.id DESC LIMIT ? OFFSET ?", args.toArray());

        return new ReviewPage(count, rows);
    }

    /**
     * Verify that the event belongs to the attempt and load event details.
     * Locks the event row for the transaction.
     */
    public Map<String, Object> lockEvent(Connection c, long attemptId, long eventId) throws SQLException {
        return one(c, """
                SELECT pe.id, pe.attempt_id, pe.event_code, pe.severity,
                       pe.server_received_at, pe.client_occurred_at,
                       pe.detail_json->>'$.source' AS source
                FROM proctoring_events pe
                WHERE pe.id = ? AND pe.attempt_id = ?
                FOR UPDATE
                """, eventId, attemptId);
    }

    /**
     * Verify that the attempt belongs to an exam owned by the given teacher.
     * Returns attempt + exam info. Locks the attempt row.
     */
    public Map<String, Object> attemptForReview(Connection c, long attemptId, long ownerId, boolean lock) throws SQLException {
        return one(c, """
                SELECT a.id AS attempt_id, a.student_id, a.exam_id, a.status, a.raw_score, a.penalty_score, a.total_score, a.submit_reason, a.trigger_warning_id,
                       e.title, e.created_by,
                       u.full_name, u.user_code
                FROM exam_attempts a
                JOIN exams e ON e.id = a.exam_id
                JOIN users u ON u.id = a.student_id
                WHERE a.id = ? AND e.created_by = ?
                """ + (lock ? " FOR UPDATE OF a FOR SHARE OF e" : ""), attemptId, ownerId);
    }
}
