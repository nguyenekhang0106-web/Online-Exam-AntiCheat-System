package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;

public final class EvidenceDao extends QuestionCatalogDao {
    public Map<String,Object> event(Connection c,long attempt,String key)throws SQLException {
        return one(c,"SELECT id,event_code FROM proctoring_events WHERE attempt_id=? AND client_event_id=? AND event_code IN ('NO_FACE','MULTIPLE_FACES') AND detail_json->>'$.source'='BROWSER'",attempt,key);
    }
    public boolean present(Connection c,long event)throws SQLException {
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=?",event);
    }
    public boolean limited(Connection c,long attempt)throws SQLException {
        var limits=one(c,"SELECT COUNT(*) total,COUNT(IF(x.captured_at>UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE,1,NULL)) recent FROM proctoring_events v JOIN proctoring_evidence x ON x.event_id=v.id WHERE v.attempt_id=?",attempt);
        return ((Number)limits.get("total")).intValue()>=30 || ((Number)limits.get("recent")).intValue()>0;
    }
    public void save(Connection c,long event,String key,byte[] jpeg)throws SQLException {
        update(c,"INSERT INTO proctoring_evidence(event_id,storage_key,media_type,size_bytes,sha256,captured_at,expires_at) VALUES(?,?,'image/jpeg',?,SHA2(?,256),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 7 DAY)",event,key,jpeg.length,jpeg);
    }
    public void failed(Connection c,long event)throws SQLException {
        update(c,"UPDATE proctoring_events SET detail_json=JSON_SET(detail_json,'$.photo','FAILED') WHERE id=?",event);
    }
    public String readable(Connection c,long attempt,long event)throws SQLException {
        return (String)one(c,"SELECT x.storage_key FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=? AND v.id=? AND x.expires_at>UTC_TIMESTAMP(3) AND x.deleted_at IS NULL",attempt,event).get("storage_key");
    }
    public List<Map<String,Object>> expired(Connection c)throws SQLException {
        return rows(c,"SELECT id,storage_key FROM proctoring_evidence WHERE expires_at<=UTC_TIMESTAMP(3) AND deleted_at IS NULL ORDER BY expires_at LIMIT 200 FOR UPDATE SKIP LOCKED");
    }
    public void deleted(Connection c,Object id)throws SQLException {
        update(c,"UPDATE proctoring_evidence SET deleted_at=UTC_TIMESTAMP(3) WHERE id=?",id);
    }
    public boolean referenced(Connection c,long event,String key)throws SQLException {
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=? AND storage_key=? AND deleted_at IS NULL",event,key);
    }
    public void lockEvent(Connection c,long event)throws SQLException {
        rows(c,"SELECT id FROM proctoring_events WHERE id=? FOR UPDATE",event);
    }
}
