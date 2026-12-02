package vn.edu.onlineexam.dao;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

public final class ProctoringEventDao extends QuestionCatalogDao {
    public record Filter(Long id,Long attempt,Long student,String code,String source,LocalDateTime from,LocalDateTime until,int page,int size,boolean oldest,String query,String studentCode){}
    public record Page(long count,List<Map<String,Object>> rows,List<Map<String,Object>> exams,List<Map<String,Object>> students){}
    public Map<String,Object> lock(Connection c,long attempt,long student)throws SQLException{
        return one(c,"""
            SELECT
            """+vn.edu.onlineexam.model.WarningRule.projection()+"""
            JSON_VALUE(e.policy_snapshot_json,'$.webcam.photo') photo,JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') camera_mode,
            JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_seconds') no_seconds,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_seconds') many_seconds,
            JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_face') no_face,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_faces') many_faces,
            a.id,a.exam_id,a.grant_scope,a.grant_id,a.client_owner_ref,a.client_owner_hash,a.client_lease_until,UTC_TIMESTAMP(3) server_now,
            COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3) reload_warning_at,
            e.status exam_status,e.grading_policy,e.pass_percentage,e.policy_snapshot_json->>'$.enforcement.version' enforcement_version,
            e.policy_snapshot_json->>'$.enforcement.warning_limit' warning_limit,
            e.policy_snapshot_json->>'$.enforcement.penalty_points' penalty_points,
            e.policy_snapshot_json->>'$.enforcement.enabled' enforcement_enabled,a.status,a.started_at,a.deadline_at,e.policy_snapshot_json->>'$.max_tab_switches' max_tabs,e.policy_snapshot_json->>'$.max_fullscreen_exits' max_exits,e.policy_snapshot_json->>'$.warn_on_focus_loss' focus_policy,
            e.policy_snapshot_json->>'$.require_fullscreen' fullscreen_policy,e.policy_snapshot_json->>'$.detect_paste' paste_policy
            FROM exam_attempts a JOIN exams e ON e.id=a.exam_id WHERE a.id=? AND a.student_id=? FOR UPDATE OF a FOR SHARE OF e
            """,attempt,student);
    }
    public List<Map<String,Object>> previous(Connection c,long attempt,String key)throws SQLException{
        return rows(c,"SELECT event_code,client_occurred_at FROM proctoring_events WHERE attempt_id=? AND client_event_id=?",attempt,key);
    }
    public boolean full(Connection c,long attempt)throws SQLException{
        return exists(c,"SELECT id FROM proctoring_events WHERE attempt_id=? AND server_received_at>UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE LIMIT 1 OFFSET 29",attempt);
    }
    public void append(Connection c,long attempt,String key,String code,LocalDateTime occurred)throws SQLException{
        append(c,attempt,key,code,occurred,"BROWSER");
    }
    public void append(Connection c,long attempt,String key,String code,LocalDateTime occurred,String source)throws SQLException{
        try(var p=c.prepareStatement("""
            INSERT INTO proctoring_events(attempt_id,client_event_id,event_code,severity,client_occurred_at,server_received_at,detail_json)
            SELECT id,?,?,'INFO',?,UTC_TIMESTAMP(3),JSON_OBJECT('source',?) FROM exam_attempts
            WHERE id=? AND status='IN_PROGRESS' AND deadline_at>UTC_TIMESTAMP(3)
            """)){
            p.setString(1,key);p.setString(2,code);p.setObject(3,occurred);p.setString(4,source);p.setLong(5,attempt);
            if(p.executeUpdate()!=1)throw new IllegalStateException();
        }
    }
    public void expectPhoto(Connection c,long attempt,String key)throws SQLException{
        update(c,"UPDATE proctoring_events SET detail_json=JSON_SET(detail_json,'$.photo','PENDING') WHERE attempt_id=? AND client_event_id=?",attempt,key);
    }
    public record Signal(long attempt,String code,String source){}
    public Map<Signal,Long> counts(Connection c,List<Map<String,Object>> visible)throws SQLException{
        var attempts=visible.stream().map(row->row.get("attempt_id")).distinct().toList();
        if(attempts.isEmpty())return Map.of();
        String placeholders=String.join(",",Collections.nCopies(attempts.size(),"?"));
        var totals=new HashMap<Signal,Long>();
        for(var row:rows(c,"SELECT attempt_id,event_code,detail_json->>'$.source' source,COUNT(*) n FROM proctoring_events WHERE attempt_id IN ("+placeholders+") GROUP BY attempt_id,event_code,source",attempts.toArray())){
            totals.put(new Signal(((Number)row.get("attempt_id")).longValue(),(String)row.get("event_code"),(String)row.get("source")),((Number)row.get("n")).longValue());
        }
        return totals;
    }
    public Page history(Connection c,long owner,Filter f)throws SQLException{
        var where=new StringBuilder(" FROM proctoring_events p JOIN exam_attempts a ON a.id=p.attempt_id JOIN exams e ON e.id=a.exam_id JOIN users u ON u.id=a.student_id WHERE e.created_by=?");
        var args=new ArrayList<Object>();args.add(owner);
        Object[] values={f.id,f.attempt,f.student,f.code,f.source,f.from,f.until,f.studentCode};
        String[] clauses={"p.id=?","a.id=?","a.student_id=?","p.event_code=?","p.detail_json->>'$.source'=?","p.server_received_at>=?","p.server_received_at<?","u.user_code=?"};
        for(int i=0;i<values.length;i++)if(values[i]!=null){where.append(" AND ").append(clauses[i]);args.add(values[i]);}
        if(f.query!=null){
            where.append(" AND (LOCATE(?,e.title)>0 OR LOCATE(?,u.full_name)>0 OR LOCATE(?,u.user_code)>0)");
            args.add(f.query);
            args.add(f.query);
            args.add(f.query);
        }
        long count=((Number)one(c,"SELECT COUNT(*) n"+where,args.toArray()).get("n")).longValue();
        args.add(f.size);args.add((f.page-1L)*f.size);
        String sort=f.oldest?" ASC":" DESC";
        var events=rows(c,"SELECT a.status attempt_state,a.raw_score,a.penalty_score,a.total_score,a.trigger_warning_id,(SELECT COUNT(*) FROM proctoring_warnings pw WHERE pw.attempt_id=a.id) warning_count,p.id,p.attempt_id,a.student_id,u.full_name,u.user_code,e.title,p.event_code,p.severity,p.server_received_at,p.client_occurred_at,p.detail_json->>'$.source' source,"+
            vn.edu.onlineexam.model.WarningRule.projection()+
            """
            EXISTS(SELECT 1 FROM proctoring_warnings w WHERE w.source_event_id=p.id) official_warning,
            COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3) reload_warning_at,
            COALESCE((SELECT IF(x.deleted_at IS NULL AND x.expires_at>UTC_TIMESTAMP(3),'AVAILABLE','EXPIRED') FROM proctoring_evidence x WHERE x.event_id=p.id LIMIT 1),IF(p.detail_json->>'$.photo'='PENDING' AND p.server_received_at<UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,'INCOMPLETE',p.detail_json->>'$.photo'),'NONE') photo_state,
            JSON_VALUE(e.policy_snapshot_json,'$.policy_name') policy_name,
            e.policy_snapshot_json->>'$.warn_on_focus_loss' focus_policy,
            e.policy_snapshot_json->>'$.require_fullscreen' fullscreen_policy,
            e.policy_snapshot_json->>'$.detect_paste' paste_policy,
            e.policy_snapshot_json->>'$.max_tab_switches' max_tabs,
            e.policy_snapshot_json->>'$.max_fullscreen_exits' max_exits,
            """+
            "EXISTS(SELECT 1 FROM violation_reviews v WHERE v.related_event_id=p.id AND v.attempt_id=a.id) reviewed"+where+" ORDER BY p.server_received_at"+sort+",p.id"+sort+" LIMIT ? OFFSET ?",args.toArray());
        var exams=rows(c,"SELECT DISTINCT title FROM exams WHERE created_by=? ORDER BY title",owner);
        var students=rows(c,"""
            SELECT DISTINCT u.user_code,u.full_name FROM exams e
            JOIN exam_attempts a ON a.exam_id=e.id JOIN users u ON u.id=a.student_id
            WHERE e.created_by=? ORDER BY u.full_name,u.user_code
            """,owner);
        return new Page(count,events,exams,students);
    }
}
