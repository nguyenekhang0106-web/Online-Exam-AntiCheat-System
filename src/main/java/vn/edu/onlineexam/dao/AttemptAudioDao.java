package vn.edu.onlineexam.dao;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Map;

/** Mutations are serialized by the existing attempt row lock. */
public final class AttemptAudioDao extends QuestionCatalogDao {
    public long count(Connection c, long attempt, String key) throws SQLException {
        return AttemptDao.num(one(c, """
            SELECT COUNT(*) used FROM attempt_audio_plays WHERE attempt_id=? AND audio_key=UNHEX(SHA2(?,256))
            """, attempt, key), "used");
    }

    public Map<String, Object> latest(Connection c, long attempt, String key) throws SQLException {
        var matches = rows(c, """
            SELECT * FROM attempt_audio_plays
            WHERE attempt_id=? AND audio_key=UNHEX(SHA2(?,256)) ORDER BY id DESC LIMIT 1
            """, attempt, key);
        return matches.isEmpty() ? Map.of() : matches.getFirst();
    }

    public boolean seen(Connection c, long attempt, String key, String request) throws SQLException {
        return !rows(c, """
            SELECT id FROM attempt_audio_plays
            WHERE attempt_id=? AND audio_key=UNHEX(SHA2(?,256)) AND request_id=?
            """, attempt, key, request).isEmpty();
    }

    public void open(Connection c, long attempt, String key, String request,
                     String token, String session, LocalDateTime now) throws SQLException {
        update(c, """
            INSERT INTO attempt_audio_plays(attempt_id,audio_key,request_id,play_token,session_ref,opened_at,touched_at)
            VALUES(?,UNHEX(SHA2(?,256)),?,?,?,?,?)
            """, attempt, key, request, token, session, now, now);
    }

    public void recover(Connection c, long id, String request, String token, String session, LocalDateTime now)
            throws SQLException {
        update(c, """
            UPDATE attempt_audio_plays SET recovery_id=?,play_token=?,session_ref=?,touched_at=? WHERE id=?
            """, request, token, session, now, id);
    }

    public void checkpoint(Connection c, long id, int millis, LocalDateTime now, boolean finished) throws SQLException {
        update(c, """
            UPDATE attempt_audio_plays SET progress_ms=GREATEST(progress_ms,?),touched_at=?,finished_at=?
            WHERE id=? AND finished_at IS NULL
            """, millis, now, finished ? now : null, id);
    }

    public boolean allows(Connection c, long attempt, String key, String token, String session) throws SQLException {
        return !rows(c, """
            SELECT id FROM attempt_audio_plays WHERE attempt_id=? AND audio_key=UNHEX(SHA2(?,256))
              AND play_token=? AND session_ref=? AND finished_at IS NULL LIMIT 1
            """, attempt, key, token, session).isEmpty();
    }
}
