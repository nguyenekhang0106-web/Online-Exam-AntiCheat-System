package vn.edu.onlineexam.dao;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/** Centralized notification persistence with DB-key and time-window duplicate suppression. */
public final class NotificationDao extends QuestionCatalogDao {
    private static final int DEFAULT_DEDUP_WINDOW_SECONDS = 60;

    public long createWarningNotification(Connection c, long recipientId, String body, long sourceEventId) throws SQLException {
        String dedupKey = "WARN:" + sourceEventId;
        var existing = rows(c,
                "SELECT id FROM notifications WHERE recipient_id=? AND dedup_key=? LIMIT 1",
                recipientId, dedupKey);
        if (!existing.isEmpty()) {
            return ((Number) existing.getFirst().get("id")).longValue();
        }
        return insert(c, """
                INSERT INTO notifications(recipient_id,type,title,body,link_path,dedup_key,created_at)
                VALUES (?,'PROCTORING_WARNING','Nhắc nhở trong lượt thi',?,'/student/proctoring/warnings',?,UTC_TIMESTAMP(3))
                """, recipientId, body, dedupKey);
    }

    public long createDeduplicated(
            Connection c,
            long recipientId,
            String type,
            String title,
            String body,
            String linkPath,
            String dedupKey,
            int dedupWindowSeconds) throws SQLException {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
        String normalizedKey = (dedupKey == null || dedupKey.isBlank()) ? null : dedupKey.strip();
        if (normalizedKey != null) {
            var byKey = rows(c,
                    "SELECT id FROM notifications WHERE recipient_id=? AND dedup_key=? LIMIT 1",
                    recipientId, normalizedKey);
            if (!byKey.isEmpty()) {
                return ((Number) byKey.getFirst().get("id")).longValue();
            }
        }
        int window = dedupWindowSeconds > 0 ? dedupWindowSeconds : DEFAULT_DEDUP_WINDOW_SECONDS;
        var recent = rows(c, """
                SELECT id FROM notifications
                WHERE recipient_id=? AND type=? AND title=? AND body=? AND COALESCE(link_path,'')=COALESCE(?,'')
                  AND created_at >= TIMESTAMPADD(SECOND, ?, UTC_TIMESTAMP(3))
                ORDER BY id DESC LIMIT 1
                """, recipientId, type, title, body, linkPath, -window);
        if (!recent.isEmpty()) {
            return ((Number) recent.getFirst().get("id")).longValue();
        }
        try {
            return insert(c, """
                    INSERT INTO notifications(recipient_id,type,title,body,link_path,dedup_key,created_at)
                    VALUES (?,?,?,?,?,?,UTC_TIMESTAMP(3))
                    """, recipientId, type, title, body, linkPath, normalizedKey);
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1062 && normalizedKey != null) {
                return ((Number) one(c,
                        "SELECT id FROM notifications WHERE recipient_id=? AND dedup_key=?",
                        recipientId, normalizedKey).get("id")).longValue();
            }
            throw ex;
        }
    }

    public void markReadById(Connection c, long notificationId) throws SQLException {
        update(c, "UPDATE notifications SET read_at=COALESCE(read_at,UTC_TIMESTAMP(3)) WHERE id=?", notificationId);
    }
}
