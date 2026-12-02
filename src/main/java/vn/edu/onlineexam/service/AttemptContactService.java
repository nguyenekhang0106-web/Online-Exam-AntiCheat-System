package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

import java.sql.*;
import java.time.*;
import java.util.*;
import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.model.WarningRule;

public final class AttemptContactService {
    public static final class InvalidSession extends RuntimeException {}
    private final JdbcUnitOfWork jdbc;
    private final AuthDao auth=new AuthDao();
    private final AttemptDao attempts=new AttemptDao();
    private final AttemptSessionDao sessions=new AttemptSessionDao();
    private final AttemptService exams;
    public AttemptContactService(JdbcUnitOfWork jdbc){this.jdbc=jdbc;exams=new AttemptService(jdbc);}

    public void heartbeat(long attempt,String ref)throws SQLException {
        heartbeat(attempt,ref,null,"");
    }

    public record Contact(boolean blocked,boolean forced,String ticket,String notice) {}
    public Contact heartbeat(long attempt,String ref,String client,String operation)throws SQLException {
        return jdbc.transaction(c->{
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            Long student=auth.active(c,ref);
            if(student==null)throw new InvalidSession();
            if(!auth.roles(c,student).contains("STUDENT"))throw new SecurityException();
            var row=attempts.lock(c,attempt,student);
            var now=row.get("server_now") instanceof LocalDateTime ts ? ts : attempts.now(c);
            if("FORCED_SUBMITTED".equals(row.get("status")) && client!=null)return new Contact(false,true,null,null);
            if(!"IN_PROGRESS".equals(row.get("status")) || !now.isBefore((LocalDateTime)row.get("deadline_at")))throw new IllegalStateException();
            exams.entitled(c,row,student,now);
            boolean guarded=WarningRule.protectedClient(row);
            String ticket=null,notice=null;
            if(guarded){
                if("release".equals(operation)){
                    if(ExamClientLease.owns(row,ref,client))ExamClientLease.store(c,attempt,null,null,null);
                    return new Contact(false,false,null,null);
                }
                if("claim".equals(operation) || "resume".equals(operation)){
                    String hash=ExamClientLease.ownerHash(client);
                    if(ExamClientLease.active(row,now) && !ExamClientLease.owns(row,ref,client)){
                        var rule=ref.equals(row.get("client_owner_ref"))?WarningRule.CONCURRENT_TAB_DETECTED:WarningRule.CONCURRENT_SESSION_DETECTED;
                        // A reload can arrive before the old document's release beacon.
                        // Resume never bypasses ownership and cannot create a warning while waiting.
                        boolean resume="resume".equals(operation);
                        return new Contact(true,!resume && recordConflict(c,row,student,rule,now),null,resume?null:rule.name());
                    }
                    ExamClientLease.store(c,attempt,ref,hash,now.plusSeconds(90));
                    ticket=ExamClientLease.viewTicket(hash);
                }else{
                    ExamClientLease.require(row,ref,client,now);
                    ExamClientLease.store(c,attempt,ref,ExamClientLease.ownerHash(client),now.plusSeconds(90));
                }
                var events=new ProctoringEventDao();
                for(var rule:List.of(WarningRule.CONCURRENT_TAB_DETECTED,WarningRule.CONCURRENT_SESSION_DETECTED)){
                    if(rule.mode(row)==WarningRule.Mode.REMIND && !events.previous(c,attempt,conflictKey(attempt,rule)).isEmpty()){
                        notice=rule.name();
                        break;
                    }
                }
            }else if(!operation.isEmpty())throw new IllegalArgumentException();
            var prior=sessions.session(c,attempt,ref);
            var cutoff=now.minusSeconds(90);
            long id;
            boolean joining;
            if(prior.isEmpty()){
                id=sessions.open(c,attempt,ref,now);
                joining=true;
            }else{
                var session=prior.getFirst();
                id=AttemptDao.num(session,"id");
                var seen=(LocalDateTime)session.get("last_seen_at");
                joining=!seen.isAfter(cutoff);
                if(joining){
                    if(session.get("close_reason")==null)sessions.event(c,attempt,id,"HEARTBEAT_TIMEOUT","DERIVED");
                    sessions.event(c,attempt,id,"CONNECTION_RESTORED","SERVER");
                }
                sessions.seen(c,id,now);
            }
            long exam=AttemptDao.num(row,"exam_id");
            jdbc.changed(c,joining ? Kind.CONNECTION_STATUS_CHANGED : Kind.HEARTBEAT_UPDATED,exam,attempt);
            if(!guarded && joining && sessions.otherRecent(c,attempt,id,cutoff)){
                sessions.event(c,attempt,id,"CONCURRENT_SESSION_DETECTED","SERVER");
                jdbc.changed(c,Kind.CONCURRENT_SESSION_CHANGED,exam,attempt);
            }
            return new Contact(false,false,ticket,notice);
        });
    }
    private static String conflictKey(long attempt,WarningRule rule){
        return UUID.nameUUIDFromBytes(("exam-client:"+attempt+":"+rule.name()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
    private boolean recordConflict(Connection c,Map<String,Object> row,long student,WarningRule rule,LocalDateTime now)throws SQLException{
        var mode=rule.mode(row);
        if(!WarningRule.active(mode))return false;
        long attempt=AttemptDao.num(row,"id");
        var events=new ProctoringEventDao();
        String key=conflictKey(attempt,rule);
        if(!events.previous(c,attempt,key).isEmpty())return false;
        events.append(c,attempt,key,rule.name(),null,"SERVER");
        jdbc.changed(c,Kind.PROCTORING_EVENT_CREATED,AttemptDao.num(row,"exam_id"),attempt);
        return mode==WarningRule.Mode.OFFICIAL
            && new ProctoringService(jdbc).applyWarning(c,events.lock(c,attempt,student),student,rule.name(),key,0,false,now);
    }
    public void inspect()throws SQLException {
        for(int batch=0;batch<10;batch++){
            var candidates=jdbc.read(sessions::pending);
            int closedCount=0;
            for(var item:candidates){
                boolean closed=jdbc.transaction(c->{
                    c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                    long attempt=AttemptDao.num(item,"attempt"), id=AttemptDao.num(item,"id");
                    var row=attempts.lock(c,attempt,AttemptDao.num(item,"student_id"));
                    String reason;
                    try{reason=sessions.reason(c,id);}catch(NoSuchElementException changed){return false;}
                    if(reason==null)return false;
                    sessions.close(c,id,reason,attempts.now(c));
                    if(!"ENDED".equals(reason))jdbc.changed(c,Kind.CONNECTION_STATUS_CHANGED,AttemptDao.num(row,"exam_id"),attempt);
                    switch(reason){
                        case "TIMEOUT" -> sessions.event(c,attempt,id,"HEARTBEAT_TIMEOUT","DERIVED");
                        case "REVOKED" -> sessions.event(c,attempt,id,"SESSION_REVOKED","SERVER");
                        case "ACCESS_CHANGED" -> sessions.event(c,attempt,id,"SESSION_ACCESS_CHANGED","SERVER");
                        case "EXPIRED" -> sessions.event(c,attempt,id,"SESSION_EXPIRED","SERVER");
                    }
                    return true;
                });
                if(closed)closedCount++;
            }
            if(candidates.size()<50 || closedCount==0)break;
        }
    }
}
