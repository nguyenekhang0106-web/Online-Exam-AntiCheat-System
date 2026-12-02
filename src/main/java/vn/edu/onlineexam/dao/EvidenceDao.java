package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;

public final class EvidenceDao extends QuestionCatalogDao {
    public Map<String,Object> event(Connection c,long attempt,String key)throws SQLException {
        return one(c,"""
            SELECT v.id,v.event_code,v.detail_json->>'$.photo' photo,
                (w.id IS NOT NULL AND a.submitted_at>UTC_TIMESTAMP(3)-INTERVAL 30 SECOND) forced_trigger
            FROM proctoring_events v
            JOIN exam_attempts a ON a.id=v.attempt_id
            LEFT JOIN proctoring_warnings w ON w.id=a.trigger_warning_id AND w.source_event_id=v.id
            WHERE v.attempt_id=? AND v.client_event_id=? AND v.event_code IN ('NO_FACE','MULTIPLE_FACES')
              AND v.detail_json->>'$.source'='BROWSER'
            """,attempt,key);
    }
    public boolean present(Connection c,long event)throws SQLException {
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=?",event);
    }
    public boolean limited(Connection c,long attempt)throws SQLException {
        var limits=one(c,"SELECT COUNT(*) total,COUNT(IF(x.captured_at>UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE,1,NULL)) recent FROM proctoring_events v JOIN proctoring_evidence x ON x.event_id=v.id WHERE v.attempt_id=?",attempt);
        return ((Number)limits.get("total")).intValue()>=30 || ((Number)limits.get("recent")).intValue()>0;
    }
    public void save(Connection c,long event,String key,int size,String sha256)throws SQLException {
        update(c,"INSERT INTO proctoring_evidence(event_id,storage_key,media_type,size_bytes,sha256,captured_at,expires_at) VALUES(?,?,'image/jpeg',?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 7 DAY)",event,key,size,sha256);
    }
    public void failed(Connection c,long event)throws SQLException {
        update(c,"UPDATE proctoring_events SET detail_json=JSON_SET(detail_json,'$.photo','FAILED') WHERE id=?",event);
    }
    public Map<String,Object> readable(Connection c,long attempt,long event)throws SQLException {
        return one(c,"SELECT x.storage_key,x.size_bytes,x.sha256 FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=? AND v.id=? AND x.expires_at>UTC_TIMESTAMP(3) AND x.deleted_at IS NULL",attempt,event);
    }
    public List<Map<String,Object>> expired(Connection c,long after)throws SQLException {
        return rows(c,"SELECT id,event_id,storage_key FROM proctoring_evidence WHERE id>? AND expires_at<=UTC_TIMESTAMP(3) AND deleted_at IS NULL ORDER BY id LIMIT 200",after);
    }
    public void deleted(Connection c,Object id,String key)throws SQLException {
        update(c,"UPDATE proctoring_evidence SET deleted_at=UTC_TIMESTAMP(3) WHERE id=? AND storage_key=? AND expires_at<=UTC_TIMESTAMP(3) AND deleted_at IS NULL",id,key);
    }
    public List<Map<String,Object>> legacy(Connection c,long after)throws SQLException{
        return rows(c,"SELECT id,event_id,storage_key,size_bytes,sha256,media_type,expires_at<=UTC_TIMESTAMP(3) expired,deleted_at FROM proctoring_evidence WHERE id>? AND storage_key NOT LIKE 'evidence/%' ORDER BY id LIMIT 200",after);
    }
    public boolean migrated(Connection c,long id,String oldKey,String newKey,String sha256,long size)throws SQLException{
        try(var p=c.prepareStatement("UPDATE proctoring_evidence SET storage_key=? WHERE id=? AND storage_key=? AND sha256=? AND size_bytes=? AND media_type='image/jpeg' AND expires_at>UTC_TIMESTAMP(3) AND deleted_at IS NULL")){
            p.setString(1,newKey);p.setLong(2,id);p.setString(3,oldKey);p.setString(4,sha256);p.setLong(5,size);
            return p.executeUpdate()==1;
        }
    }
    public boolean referenced(Connection c,long event,String key)throws SQLException {
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=? AND storage_key=? AND deleted_at IS NULL",event,key);
    }
    public boolean knownKey(Connection c,long event,String key)throws SQLException{
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=? AND storage_key=?",event,key);
    }
    public boolean unexpiredReference(Connection c,long event,String key)throws SQLException{
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=? AND storage_key=? AND deleted_at IS NULL AND expires_at>UTC_TIMESTAMP(3)",event,key);
    }
    public boolean migratedSource(Connection c,long event,String filename)throws SQLException{
        return exists(c,"SELECT id FROM proctoring_evidence WHERE event_id=? AND storage_key IN (?,?)",
            event,"evidence/dev/"+filename,"evidence/prod/"+filename);
    }
    public void lockEvent(Connection c,long event)throws SQLException {
        rows(c,"SELECT id FROM proctoring_events WHERE id=? FOR UPDATE",event);
    }
}
