package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

import java.sql.*;
import java.util.*;
import java.time.*;
import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.model.WarningRule;
import vn.edu.onlineexam.service.QuestionBankService.Access;

public final class ProctoringService {
    public static final Set<String> CODES=Set.of("CAMERA_READY","CAMERA_OFF","CAMERA_INTERRUPTED","AI_UNAVAILABLE","NO_FACE","MULTIPLE_FACES","CONNECTION_LOST","CONNECTION_RESTORED","WINDOW_BLUR","TAB_HIDDEN","FULLSCREEN_EXIT","COPY_ATTEMPT","CUT_ATTEMPT","PASTE_ATTEMPT","KEYBOARD_SHORTCUT","PAGE_RELOAD");
    public static final class Limited extends RuntimeException {}
    private final JdbcUnitOfWork jdbc;
    private final AuthDao auth=new AuthDao();
    private final ProctoringEventDao dao=new ProctoringEventDao();
    public ProctoringService(JdbcUnitOfWork jdbc){this.jdbc=jdbc;}
    private void current(Connection c,Access a,Set<String> roles)throws SQLException{
        if(a==null || a.actor()==null || !roles.contains(a.role()) || !a.actor().roles().contains(a.role())
            || !Long.valueOf(a.actor().id()).equals(auth.active(c,a.sessionRef())) || !auth.roles(c,a.actor().id()).contains(a.role()))throw new SecurityException();
    }
    public record Receipt(boolean created,boolean forced,boolean remind){
        Receipt(boolean created,boolean forced){this(created,forced,false);}
    }
    public Receipt receive(Access a,long attempt,String key,String code,LocalDateTime occurred)throws SQLException{
        return receive(a,attempt,key,code,occurred,false);
    }
    public Receipt receive(Access a,long attempt,String key,String code,LocalDateTime occurred,boolean photoExpected)throws SQLException{
        return receive(a,attempt,key,code,occurred,photoExpected,null);
    }
    public Receipt receive(Access a,long attempt,String key,String code,LocalDateTime occurred,boolean photoExpected,String client)throws SQLException{
        if(attempt<=0 || key==null || !UUID.fromString(key).toString().equals(key) || code==null || !CODES.contains(code)
            || occurred!=null && (occurred.getNano()%1000000!=0 || occurred.getYear()<1000 || occurred.getYear()>9999))throw new IllegalArgumentException();
        return jdbc.transaction(c->{
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            current(c,a,Set.of("STUDENT"));
            var row=dao.lock(c,attempt,a.actor().id());
            var now=row.get("server_now") instanceof LocalDateTime ts ? ts : new AttemptDao().now(c);
            ExamClientLease.require(row,a.sessionRef(),client,now);
            var previous=dao.previous(c,attempt,key);
            if(!previous.isEmpty()){
                var event=previous.getFirst();
                if(!code.equals(event.get("event_code")) || !Objects.equals(occurred,event.get("client_occurred_at")))throw new IllegalStateException();
                return new Receipt(false,"FORCED_SUBMITTED".equals(row.get("status")));
            }
            if(!"IN_PROGRESS".equals(row.get("status")) || !now.isBefore((LocalDateTime)row.get("deadline_at")))throw new IllegalStateException();
            var rule=WarningRule.forCode(code);
            var mode=rule==null?null:rule.mode(row);
            if(mode==WarningRule.Mode.OFF || rule!=null && rule.extended() && mode==null)throw new IllegalStateException();
            if(Set.of("CAMERA_READY","CAMERA_OFF","CAMERA_INTERRUPTED","AI_UNAVAILABLE","NO_FACE","MULTIPLE_FACES").contains(code)){
                if(!Set.of("OPTIONAL","REQUIRED").contains(String.valueOf(row.get("camera_mode"))))throw new IllegalStateException();
                boolean none=enabled(row,WarningRule.NO_FACE,"no_face");
                boolean many=enabled(row,WarningRule.MULTIPLE_FACES,"many_faces");
                if(("NO_FACE".equals(code) && !none) || ("MULTIPLE_FACES".equals(code) && !many)
                    || ("AI_UNAVAILABLE".equals(code) && !none && !many))throw new IllegalStateException();
            }
            String policy=switch(code){case "WINDOW_BLUR","TAB_HIDDEN"->"focus_policy";case "FULLSCREEN_EXIT"->"fullscreen_policy";case "PASTE_ATTEMPT"->"paste_policy";default->null;};
            if(policy!=null && mode==null && !Set.of("true","1").contains(String.valueOf(row.get(policy))))throw new IllegalStateException();
            if("1".equals(row.get("enforcement_enabled")))new AttemptService(jdbc).entitled(c,row,a.actor().id(),now);
            if(dao.full(c,attempt))throw new Limited();
            try{
                dao.append(c,attempt,key,code,occurred);
            }catch(SQLException dup){
                if(dup.getErrorCode()==1062){
                    var raced=dao.previous(c,attempt,key);
                    if(!raced.isEmpty() && code.equals(raced.getFirst().get("event_code")) && Objects.equals(occurred,raced.getFirst().get("client_occurred_at"))){
                        return new Receipt(false,"FORCED_SUBMITTED".equals(row.get("status")));
                    }
                }
                throw dup;
            }
            if(photoExpected && Set.of("NO_FACE","MULTIPLE_FACES").contains(code) && "1".equals(String.valueOf(row.get("photo"))))dao.expectPhoto(c,attempt,key);
            long exam=AttemptDao.num(row,"exam_id");
            jdbc.changed(c,Kind.PROCTORING_EVENT_CREATED,exam,attempt);
            String limitKey=switch(code){case "TAB_HIDDEN" -> "max_tabs"; case "FULLSCREEN_EXIT" -> "max_exits"; default -> null;};
            boolean repeat="1".equals(row.get("enforcement_version"));
            boolean official=mode==WarningRule.Mode.OFFICIAL;
            if(official || limitKey!=null && (repeat || eligible((LocalDateTime)row.get("started_at")))){
                long limit;
                try { limit=official?(rule==WarningRule.PAGE_RELOAD?AttemptDao.num(row,"reload_warning_at")-1:0):Long.parseLong(String.valueOf(row.get(limitKey))); }
                catch(NumberFormatException missing){ return new Receipt(true,false); }
                boolean recent=official && rule!=WarningRule.PAGE_RELOAD && warnings.hasRecentWarning(c,attempt,code,cooldown(rule,row));
                if(limit>=0 && !recent && !warnings.hasOverlappingFocusWarning(c,attempt,code,occurred))
                    return new Receipt(true,applyWarning(c,row,a.actor().id(),code,key,limit,official || repeat,now));
            }
            return new Receipt(true,false,mode==WarningRule.Mode.REMIND);
        });
    }
    boolean applyWarning(Connection c,Map<String,Object> row,long student,String code,String key,long limit,boolean repeat,LocalDateTime now)throws SQLException{
        long attempt=AttemptDao.num(row,"id"),exam=AttemptDao.num(row,"exam_id");
        long warning=warnings.record(c,attempt,student,code,key,limit,repeat);
        if(warning==0)return false;
        jdbc.changed(c,Kind.WARNING_CREATED,exam,attempt);
        if(!"1".equals(row.get("enforcement_version")) || !"1".equals(row.get("enforcement_enabled"))
            || warnings.total(c,attempt)<Integer.parseInt((String)row.get("warning_limit")))return false;
        var attempts=new AttemptDao();
        attempts.grade(c,row,now,"FORCED_SUBMITTED","PROCTORING_THRESHOLD",warning,new java.math.BigDecimal((String)row.get("penalty_points")));
        attempts.audit(c,null,"exam_attempts",attempt,"ATTEMPT_FORCED_SUBMIT");
        jdbc.changed(c,Kind.ATTEMPT_FORCED_SUBMITTED,exam,attempt);
        return true;
    }
    static boolean enabled(Map<String,Object> row,WarningRule rule,String legacy){
        var mode=rule.mode(row);
        return mode==null?Set.of("1","true").contains(String.valueOf(row.get(legacy))):mode!=WarningRule.Mode.OFF;
    }
    private static int cooldown(WarningRule rule,Map<String,Object> row){
        String field=switch(rule){case NO_FACE -> "no_seconds";case MULTIPLE_FACES -> "many_seconds";default -> "";};
        if(field.isEmpty())return 1;
        return Math.max(1,Integer.parseInt(Objects.toString(row.get(field),rule==WarningRule.NO_FACE?"5":"3")));
    }
    private final ProctoringWarningDao warnings=new ProctoringWarningDao();
    private static boolean eligible(LocalDateTime started){
        String cutoff=System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC");
        return cutoff!=null && !cutoff.isBlank() && !started.toInstant(ZoneOffset.UTC).isBefore(Instant.parse(cutoff));
    }
    public Map<String,Object> delivery(Access access,long attempt,String ack)throws SQLException{
        return delivery(access,attempt,ack,null);
    }
    public Map<String,Object> delivery(Access access,long attempt,String ack,String client)throws SQLException{
        return jdbc.transaction(c->{
            current(c,access,Set.of("STUDENT"));
            var row=dao.lock(c,attempt,access.actor().id());
            if("FORCED_SUBMITTED".equals(row.get("status")))return Map.of("terminal",true);
            if(!"IN_PROGRESS".equals(row.get("status"))
                || !new AttemptDao().now(c).isBefore((LocalDateTime)row.get("deadline_at")))return ack==null?Map.of():Map.of("expiredClaim",true);
            ExamClientLease.require(row,access.sessionRef(),client,(LocalDateTime)row.get("server_now"));
            if(ack==null){
                long count=warnings.total(c,attempt);
                // The activation date controls creation, while existing warnings keep their claim lease.
                if(count==0 && !"1".equals(row.get("enforcement_version")) && !eligible((LocalDateTime)row.get("started_at")))
                    return Map.of("warningInactive",true);
                var receipt=new HashMap<>(warnings.claim(c,attempt));
                receipt.put("count",count);
                if("1".equals(row.get("enforcement_enabled"))){
                    receipt.put("limit",row.get("warning_limit"));
                    receipt.put("penalty",row.get("penalty_points"));
                }
                return receipt;
            }
            return warnings.acknowledge(c,attempt,ack)?Map.of():Map.of("expiredClaim",true);
        });
    }
    public List<Map<String,Object>> warningHistory(Access access,int page)throws SQLException{
        return jdbc.transaction(c->{
            current(c,access,Set.of("STUDENT","TEACHER"));
            return warnings.history(c,access.actor().id(),"TEACHER".equals(access.role()),page);
        });
    }
    public ProctoringEventDao.Page history(Access a,ProctoringEventDao.Filter filter)throws SQLException{
        if(filter.page()<1 || filter.size()<1 || filter.size()>50 || filter.code()!=null && !CODES.contains(filter.code()) && !Set.of("CONCURRENT_TAB_DETECTED","CONCURRENT_SESSION_DETECTED","HEARTBEAT_TIMEOUT","SESSION_REVOKED","SESSION_EXPIRED","SESSION_ACCESS_CHANGED").contains(filter.code())
            || filter.source()!=null && !Set.of("BROWSER","DERIVED","SERVER").contains(filter.source())
            || filter.from()!=null && filter.until()!=null && !filter.from().isBefore(filter.until()))throw new IllegalArgumentException();
        return jdbc.transaction(c->{
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            current(c,a,Set.of("TEACHER","ADMIN"));
            var page=dao.history(c,a.actor().id(),filter);
            var totals=dao.counts(c,page.rows());
            for(var row:page.rows()){
                var signal=new ProctoringEventDao.Signal(((Number)row.get("attempt_id")).longValue(),
                        (String)row.get("event_code"),(String)row.get("source"));
                long count=totals.getOrDefault(signal,0L);
                row.put("observations",count);
                row.put("assessment",evaluate(signal.code(),signal.source(),row,count));
            }
            return page;
        });
    }
    static String evaluate(String code,String source,Map<String,Object> policy,long count){
        if("DERIVED".equals(source) && "HEARTBEAT_TIMEOUT".equals(code))
            return "Gián đoạn liên lạc suy ra từ heartbeat.";
        var rule=WarningRule.forCode(code);
        if(rule!=null && rule.extended() && policy.containsKey("mode_"+code) && rule.mode(policy)!=null){
            if(Boolean.TRUE.equals(policy.get("official_warning")) || Number.class.isInstance(policy.get("official_warning")) && AttemptDao.num(policy,"official_warning")==1)
                return "Đã cộng cảnh báo chính thức.";
            if(rule.mode(policy)==WarningRule.Mode.REMIND)return "Đã ghi nhận để nhắc nhở.";
            if(rule==WarningRule.PAGE_RELOAD)return "Đề tính cảnh báo từ lần tải lại thứ "+policy.get("reload_warning_at")+".";
        }
        if("SERVER".equals(source)){
            if("CONCURRENT_SESSION_DETECTED".equals(code))return "Cần xem xét hai phiên do máy chủ ghi nhận.";
            if(Set.of("SESSION_REVOKED","SESSION_ACCESS_CHANGED","SESSION_EXPIRED","CONNECTION_RESTORED").contains(code))
                return "Thông tin phiên do máy chủ xác minh.";
        }
        if(!"BROWSER".equals(source) || !CODES.contains(code))return "Chưa có quy tắc cho tổ hợp mã và nguồn.";
        if(Set.of("MULTIPLE_FACES","NO_FACE").contains(code))return "Tín hiệu AI do trình duyệt báo cáo sau ngưỡng liên tục. Cần giảng viên xem xét.";
        if(Set.of("CAMERA_READY","CAMERA_OFF","CAMERA_INTERRUPTED","AI_UNAVAILABLE").contains(code))return "Trạng thái kỹ thuật do trình duyệt báo cáo.";
        String flag=switch(code){
            case "WINDOW_BLUR","TAB_HIDDEN" -> "focus_policy";
            case "FULLSCREEN_EXIT" -> "fullscreen_policy";
            case "PASTE_ATTEMPT" -> "paste_policy";
            default -> null;
        };
        if(flag!=null && !Set.of("true","1").contains(String.valueOf(policy.get(flag))))
            return "Snapshot không bật tín hiệu này.";
        String limitKey=switch(code){
            case "TAB_HIDDEN" -> "max_tabs";
            case "FULLSCREEN_EXIT" -> "max_exits";
            default -> null;
        };
        if(limitKey!=null){
            try{
                long limit=Long.parseLong(String.valueOf(policy.get(limitKey)));
                if(limit>=0)return (count>limit?"Cần xem xét · vượt":"Trong")+" giới hạn "+limit+" lần/lượt.";
            }catch(NumberFormatException ignored){ /* Missing limit in a legacy snapshot. */ }
        }
        return "Thông tin trình duyệt báo cáo; không áp dụng ngưỡng.";
    }}
