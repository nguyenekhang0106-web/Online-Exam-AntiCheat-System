package vn.edu.onlineexam.dao;

import java.sql.*;
import java.time.LocalDateTime;
import vn.edu.onlineexam.model.WarningRule;
import java.util.*;

public final class ProctoringWarningDao extends QuestionCatalogDao {
    private final NotificationDao notifications = new NotificationDao();

    public long record(Connection c,long attempt,long student,String code,String key,long limit,boolean repeat) throws SQLException {
        if(!repeat && exists(c,"SELECT id FROM proctoring_warnings WHERE attempt_id=? AND rule_code=?",attempt,code)) return 0;
        var sourceEvents=rows(c,"""
            SELECT e.id FROM proctoring_events e
            WHERE e.attempt_id=? AND e.client_event_id=?
              AND NOT EXISTS (SELECT 1 FROM proctoring_warnings w WHERE w.source_event_id=e.id)
            LIMIT 1
            """,attempt,key);
        if(sourceEvents.isEmpty()) return 0;
        long sourceEventId=((Number)sourceEvents.getFirst().get("id")).longValue();
        long count=((Number)one(c,"SELECT COUNT(*) n FROM proctoring_events WHERE attempt_id=? AND event_code=? AND client_event_id IS NOT NULL",attempt,code).get("n")).longValue();
        if(count<=limit) return 0;
        var custom=WarningRule.forCode(code);
        String action=code.equals("TAB_HIDDEN")?"rời trang thi":"thoát toàn màn hình";
        String body=custom==null?"Bạn đã "+action+" "+count+" lần. Giới hạn của đề là "+limit+" lần."
            :custom.label+" · "+count+" lần ghi nhận. Đề thi quy định tính cảnh báo chính thức cho hành vi này.";
        long notification=notifications.createWarningNotification(c,student,body,sourceEventId);
        try{
            return insert(c,"""
                INSERT INTO proctoring_warnings(attempt_id,rule_code,source_event_id,observed_count,applied_limit,notification_id,created_at)
                VALUES (?,?,?,?,?,?,UTC_TIMESTAMP(3))
                """,attempt,code,sourceEventId,count,limit,notification);
        }catch(SQLException ex){
            if(ex.getErrorCode()==1062) return 0;
            throw ex;
        }
    }

    public long total(Connection c,long attempt)throws SQLException {
        return ((Number)one(c,"SELECT COUNT(*) n FROM proctoring_warnings WHERE attempt_id=?",attempt).get("n")).longValue();
    }

    public boolean hasOverlappingFocusWarning(Connection c,long attempt,String code,LocalDateTime occurred)throws SQLException {
        if(occurred==null || !Set.of("TAB_HIDDEN","FULLSCREEN_EXIT","WINDOW_BLUR").contains(code)) return false;
        return exists(c,"""
            SELECT 1 FROM proctoring_warnings w JOIN proctoring_events e ON e.id=w.source_event_id
            WHERE w.attempt_id=? AND w.rule_code IN ('TAB_HIDDEN','FULLSCREEN_EXIT','WINDOW_BLUR') AND w.rule_code<>?
              AND e.server_received_at >= UTC_TIMESTAMP(3)-INTERVAL 10 SECOND
              AND ABS(TIMESTAMPDIFF(MICROSECOND,e.client_occurred_at,?))<=400000
            """,attempt,code,occurred);
    }

    public boolean hasRecentWarning(Connection c,long attempt,String code,int seconds)throws SQLException {
        return exists(c,"SELECT 1 FROM proctoring_warnings WHERE attempt_id=? AND rule_code=? AND created_at>TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(3))",
            attempt,code,-seconds);
    }
    public Map<String,Object> claim(Connection c,long attempt) throws SQLException {
        var available=rows(c,"""
            SELECT w.id,w.rule_code,n.body FROM proctoring_warnings w JOIN notifications n ON n.id=w.notification_id
            WHERE w.attempt_id=? AND w.displayed_at IS NULL AND (w.claim_until IS NULL OR w.claim_until<=UTC_TIMESTAMP(3))
            ORDER BY w.id LIMIT 1 FOR UPDATE
            """,attempt);
        if(available.isEmpty()) return Map.of();
        var row=available.getFirst();
        String token=UUID.randomUUID().toString();
        update(c,"UPDATE proctoring_warnings SET claim_token=?,claim_until=UTC_TIMESTAMP(3)+INTERVAL 30 SECOND WHERE id=?",token,row.get("id"));
        row.put("token",token);
        return row;
    }

    public boolean acknowledge(Connection c,long attempt,String token)throws SQLException {
        update(c,"UPDATE proctoring_warnings SET displayed_at=UTC_TIMESTAMP(3),claim_until=NULL WHERE attempt_id=? AND claim_token=? AND claim_until>UTC_TIMESTAMP(3) AND displayed_at IS NULL",attempt,token);
        var acked=rows(c,"SELECT notification_id FROM proctoring_warnings WHERE attempt_id=? AND claim_token=? AND displayed_at IS NOT NULL LIMIT 1",attempt,token);
        if(acked.isEmpty()) return false;
        notifications.markReadById(c,((Number)acked.getFirst().get("notification_id")).longValue());
        return true;
    }

    public List<Map<String,Object>> history(Connection c,long actor,boolean teacher,int page)throws SQLException {
        return rows(c,"""
            SELECT w.id,w.rule_code,w.attempt_id,w.observed_count,w.applied_limit,w.source_event_id,w.created_at,e.title,u.full_name,u.user_code,n.body FROM proctoring_warnings w
            JOIN exam_attempts a ON a.id=w.attempt_id JOIN exams e ON e.id=a.exam_id
            JOIN users u ON u.id=a.student_id JOIN notifications n ON n.id=w.notification_id
            WHERE """+" "+(teacher?"e.created_by":"a.student_id")+"=? ORDER BY w.id DESC LIMIT 21 OFFSET ?",actor,(page-1L)*20);
    }
}
