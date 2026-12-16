package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

import java.sql.*;
import java.time.*;
import java.util.*;
import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.model.StudentExamList;
import vn.edu.onlineexam.model.ExamExperience;
import vn.edu.onlineexam.model.WarningRule;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import static vn.edu.onlineexam.dao.AttemptDao.num;

public final class AttemptService {
    private final JdbcUnitOfWork jdbc;
    private final AuthDao auth=new AuthDao();
    private final AttemptDao dao=new AttemptDao();
    private final AttemptAudioDao audio=new AttemptAudioDao();
    public AttemptService(JdbcUnitOfWork jdbc){this.jdbc=jdbc;}
    public record Admission(String title,long previous,int used,Integer limit,long open,String message,String enforcement,String webcam,boolean photo,boolean live,boolean fullscreen,ExamExperience experience,String instructions){}
    public record Item(Map<String,Object> question,List<Map<String,Object>> options){}
    public record Paper(long id,String title,String state,long seconds,List<Item> items,boolean focus,boolean fullscreen,boolean paste,String webcam,int noFaceSeconds,int manyFaceSeconds,boolean photo,boolean live,Map<WarningRule,WarningRule.Mode> warningModes,ExamExperience experience){
        public boolean watched(WarningRule rule,boolean legacy){
            var mode=warningModes.get(rule);
            return mode==null?legacy:mode!=WarningRule.Mode.OFF;
        }
        public String reminders(){
            return String.join(" ",warningModes.entrySet().stream().filter(entry -> entry.getValue()==WarningRule.Mode.REMIND
                && !entry.getKey().concurrent() && entry.getKey()!=WarningRule.NO_FACE && entry.getKey()!=WarningRule.MULTIPLE_FACES).map(entry -> entry.getKey().name()).toList());
        }
        public boolean hasReminder(){return warningModes.containsValue(WarningRule.Mode.REMIND);}
        public boolean remindsAi(WarningRule rule){return warningModes.get(rule)!=WarningRule.Mode.OFFICIAL && warningModes.get(rule)!=WarningRule.Mode.OFF;}
        public boolean guarded(){return WarningRule.active(warningModes.get(WarningRule.CONCURRENT_TAB_DETECTED))
            || WarningRule.active(warningModes.get(WarningRule.CONCURRENT_SESSION_DETECTED));}
    }
    private static boolean policy(Map<String,Object> row,String key){return Set.of("true","1").contains(String.valueOf(row.get(key)));}
    private <T>T run(Access a,boolean student,JdbcUnitOfWork.Work<T> task)throws SQLException{
        if(a==null || a.actor()==null || (student && !"STUDENT".equals(a.role())) || !a.actor().roles().contains(a.role()))throw new SecurityException();
        try{return jdbc.transaction(c->{
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            if(!Long.valueOf(a.actor().id()).equals(auth.active(c,a.sessionRef())) || !auth.roles(c,a.actor().id()).contains(a.role()))throw new SecurityException();
            return task.execute(c);
        });}catch(SQLException ex){if(Set.of(1205,1213,1062).contains(ex.getErrorCode()))throw new IllegalStateException("Dữ liệu vừa thay đổi. Hãy tải lại.");throw ex;}
    }
    private record Context(Admission admission,int nextNumber,LocalDateTime now,LocalDateTime end,Map<String,Object> exam,Map<String,Object> grant){}
    private Context admission(Connection c,long exam,long student)throws SQLException{
        var e=dao.exam(c,exam);var windows=dao.windows(c,exam,student);var attempts=dao.previous(c,exam,student);
        if(windows.isEmpty() && attempts.isEmpty())throw new SecurityException();
        var now=dao.now(c);
        var active=windows.stream().filter(w->!now.isBefore((LocalDateTime)w.get("opens_at")) && now.isBefore((LocalDateTime)w.get("closes_at"))).toList();
        boolean outsidePersonal=windows.stream().anyMatch(w->"PERSONAL".equals(w.get("scope"))) && active.stream().noneMatch(w->"PERSONAL".equals(w.get("scope")));
        long previous=attempts.isEmpty()?0:num(attempts.getFirst(),"id");
        long open=attempts.stream().filter(t->"IN_PROGRESS".equals(t.get("status"))).mapToLong(t->num(t,"id")).findFirst().orElse(0);
        Integer limit=null;LocalDateTime end=null;String message="";
        if(!"PUBLISHED".equals(e.get("status")) || e.get("policy_snapshot_json")==null || !"ALL_OR_NOTHING".equals(e.get("grading_policy")))message="Đề chưa đủ điều kiện làm bài.";
        else if(active.isEmpty() || outsidePersonal)message="Ngoài cửa sổ thi được phép.";
        else if(active.size()>1)message="Nhiều phân công đang có hiệu lực. Cần xác nhận quyền dự thi.";
        else if(attempts.stream().anyMatch(t->Set.of("CANCELLED","INVALIDATED").contains(t.get("status"))))message="Cần xác nhận cách tính lượt đã hủy hoặc vô hiệu.";
        else{
            var window=active.getFirst();limit=((Number)Objects.requireNonNullElse(window.get("max_attempts_override"),e.get("max_attempts"))).intValue();
            end=(LocalDateTime)window.get("closes_at");
            if(open==0 && attempts.size()>=limit)message="Đã sử dụng hết lượt thi.";
        }
        int next=attempts.isEmpty()?1:Math.toIntExact(num(attempts.getFirst(),"attempt_no")+1);
        if(next>Short.MAX_VALUE && open==0)message="Đã hết số thứ tự lượt thi.";
        return new Context(new Admission((String)e.get("title"),previous,attempts.size(),limit,open,message,enforcementNotice(e),webcam(e),policy(e,"photo"),policy(e,"live"),policy(e,"fullscreen_policy"),ExamExperience.from(e),(String)e.get("instructions")),next,now,end,e,active.size()==1?active.getFirst():Map.of());
    }
    private static int faceThreshold(Map<String,Object> row,Map<WarningRule,WarningRule.Mode> modes,WarningRule rule,String flag,String seconds,int fallback){
        var mode=modes.get(rule);
        if("OFF".equals(webcam(row)) || (mode==null?!policy(row,flag):mode==WarningRule.Mode.OFF))return 0;
        try{
            int n=Integer.parseInt(String.valueOf(Objects.requireNonNullElse(row.get(seconds),fallback)));
            return n>=1 && n<=120?n:0;
        }catch(NumberFormatException invalid){return 0;}
    }
    private static String webcam(Map<String,Object> row){
        String mode=String.valueOf(row.get("webcam_mode"));
        return Set.of("REQUIRED","OPTIONAL").contains(mode)?mode:"OFF";
    }
    private static String enforcementNotice(Map<String,Object> exam){
        String system="Hệ thống theo dõi liên lạc và các phiên thi đồng thời. ";
        var rules=new ArrayList<String>();
        var reminders=new ArrayList<String>();
        if(policy(exam,"focus_policy"))rules.add("ẩn trang quá "+exam.get("tabs")+" lần");
        if(policy(exam,"fullscreen_policy"))rules.add("thoát toàn màn hình quá "+exam.get("exits")+" lần");
        for(var rule:WarningRule.values())if(rule.mode(exam)==WarningRule.Mode.OFFICIAL
            && (!Set.of(WarningRule.NO_FACE,WarningRule.MULTIPLE_FACES).contains(rule) || !"OFF".equals(webcam(exam))))
            rules.add(rule==WarningRule.PAGE_RELOAD?rule.label+" từ lần thứ "+exam.get("reload_warning_at"):rule.label);
        for(var rule:WarningRule.values())if(rule.extended() && rule.mode(exam)==WarningRule.Mode.REMIND)reminders.add(rule.label);
        if(!reminders.isEmpty())system+="Chỉ nhắc nhở: "+String.join(", ",reminders)+". ";
        if(WarningRule.protectedClient(exam))system+="Chỉ một cửa sổ được làm bài tại một thời điểm. ";
        if(rules.isEmpty())return system+"Đề này không áp dụng quy tắc tạo cảnh báo chính thức.";
        if(!"1".equals(exam.get("policy_version")))return system+"Quy định giám sát theo chính sách cũ: "+String.join(" hoặc ",rules)+".";
        String notice=system+"Mỗi lần "+String.join(" hoặc ",rules)+" tạo một cảnh báo. ";
        return notice+("1".equals(exam.get("enforced"))?"Đạt "+exam.get("warn_limit")+" cảnh báo sẽ kết thúc lượt, chấm đáp án đã lưu và trừ "+exam.get("penalty")+" điểm (thấp nhất 0).":"Đề này không tự động kết thúc theo số cảnh báo.");
    }
    public Admission preview(Access a,long exam)throws SQLException{return run(a,true,c->admission(c,exam,a.actor().id()).admission);}
    public long start(Access a,long exam,long expected,boolean cameraReady)throws SQLException{
        return run(a,true,c->{
            long student=a.actor().id();var context=admission(c,exam,student);var p=context.admission;
            long openId=p.open;
            Map<String,Object> openAttempt=openId!=0?dao.lock(c,openId,student):null;
            if(openAttempt!=null && expired(openAttempt,context.now)){
                finish(c,openAttempt,student,context.now,true);return openId;
            }
            if(!p.message.isEmpty())throw new IllegalStateException(p.message);
            if(openAttempt!=null){
                if(!dao.matchesOriginalGrant(c,openAttempt,context.grant))throw new IllegalStateException("Phân công của lượt thi đã thay đổi.");
                return openId;
            }
            if("REQUIRED".equals(p.webcam()) && !cameraReady)throw new IllegalStateException("Hãy kiểm tra webcam trước khi bắt đầu.");
            if(p.previous!=expected)throw new IllegalStateException("Yêu cầu bắt đầu đã cũ. Hãy xem lại lịch sử lượt thi.");
            var deadline=context.now.plusMinutes(num(context.exam,"duration_minutes"));
            long id=dao.create(c,exam,student,context.nextNumber,context.now,deadline.isBefore(context.end)?deadline:context.end,context.grant);
            dao.snapshot(c,id,exam,enabled(context.exam.get("shuffle_questions")),enabled(context.exam.get("shuffle_options")));
            dao.auditStart(c,student,id,context.grant);
            jdbc.changed(c,Kind.ATTEMPT_STARTED,exam,id);
            return id;
        });
    }
    private static boolean enabled(Object v){return Boolean.TRUE.equals(v) || (v instanceof Number n && n.intValue()==1);}
    private static boolean expired(Map<String,Object> a,LocalDateTime now){return !now.isBefore((LocalDateTime)a.get("deadline_at"));}
    void entitled(Connection c,Map<String,Object> attempt,long student,LocalDateTime now)throws SQLException{
        entitled(c,attempt,student,now,true);
    }
    private static LocalDateTime serverNow(Connection c,Map<String,Object> row,AttemptDao dao)throws SQLException{
        return row.get("server_now") instanceof LocalDateTime ts ? ts : dao.now(c);
    }
    private void entitled(Connection c,Map<String,Object> attempt,long student,LocalDateTime now,boolean lock)throws SQLException{
        if(!"PUBLISHED".equals(attempt.get("exam_status")))throw new IllegalStateException("Đề không còn mở.");
        // The original authorization must still cover this instant. Never extend the stored deadline.
        var windows=dao.windows(c,num(attempt,"exam_id"),student,lock);
        var active=windows.stream().filter(w->!now.isBefore((LocalDateTime)w.get("opens_at")) && now.isBefore((LocalDateTime)w.get("closes_at"))).toList();
        if(active.isEmpty())throw new SecurityException();
        if(active.size()!=1 || (windows.stream().anyMatch(w->"PERSONAL".equals(w.get("scope"))) && !"PERSONAL".equals(active.getFirst().get("scope"))))throw new IllegalStateException("Cần xác nhận phân công đang hiệu lực.");
        if(!dao.matchesOriginalGrant(c,attempt,active.getFirst()))throw new IllegalStateException("Phân công của lượt thi đã thay đổi.");
    }
    public Paper paper(Access a,long id)throws SQLException{
        return paper(a,id,null);
    }
    public Paper paper(Access a,long id,String client)throws SQLException{
        if(a==null || a.actor()==null || !"STUDENT".equals(a.role()) || !a.actor().roles().contains(a.role()))throw new SecurityException();
        return jdbc.read(c->{
            var active=auth.activeReadOnly(c,a.sessionRef());
            if(active==null || active.userId()!=a.actor().id() || !auth.roles(c,a.actor().id()).contains(a.role()))throw new SecurityException();
            var attempt=dao.readDetail(c,id,a.actor().id());var now=serverNow(c,attempt,dao);String state=(String)attempt.get("status");
            var items=new ArrayList<Item>();long seconds=0;
            if("IN_PROGRESS".equals(state)){
                if(expired(attempt,now))state="EXPIRED";
                else{
                    entitled(c,attempt,a.actor().id(),now,false);
                    seconds=(Duration.between(now,(LocalDateTime)attempt.get("deadline_at")).toMillis()+999)/1000;
                    if(client!=null || !WarningRule.protectedClient(attempt)){
                        ExamClientLease.require(attempt,a.sessionRef(),client,now);
                        if(ExamExperience.from(attempt).sequential()){
                            var current=currentQuestion(c,attempt);
                            items.add(new Item(current,dao.options(c,id,num(current,"id"))));
                        }else{
                        var optionsByQuestion=dao.allOptions(c,id);
                        for(var question:dao.questions(c,id))items.add(new Item(question,optionsByQuestion.getOrDefault(num(question,"id"),List.of())));
                        }
                    }
                }
            }
            var modes=new EnumMap<WarningRule,WarningRule.Mode>(WarningRule.class);
            for(var rule:WarningRule.values())if(rule.mode(attempt)!=null)modes.put(rule,rule.mode(attempt));
            return new Paper(id,(String)attempt.get("title"),state,seconds,items,policy(attempt,"monitor_focus"),policy(attempt,"monitor_fullscreen"),
                policy(attempt,"monitor_paste"),webcam(attempt),faceThreshold(attempt,modes,WarningRule.NO_FACE,"no_face","no_seconds",5),
                faceThreshold(attempt,modes,WarningRule.MULTIPLE_FACES,"many_faces","many_seconds",3),policy(attempt,"photo"),policy(attempt,"live"),Map.copyOf(modes),ExamExperience.from(attempt));
        });
    }
    // Resolve group membership from the complete immutable order, never from a client ID.
    private Map<String,Object> currentQuestion(Connection c,Map<String,Object> row)throws SQLException{
        var list=dao.questions(c,num(row,"id"));
        int position=Math.toIntExact(num(row,"current_position"));
        var question=list.get(position-1);
        if(num(question,"display_order")!=position)throw new IllegalStateException();
        var groups=vn.edu.onlineexam.util.ListeningAudioGroups.forPaper(list.stream().map(q->new Item(q,List.of())).toList());
        var group=groups.get(position);
        if(group!=null){
            question.put("audio_id",list.get(group.first()-1).get("audio_id"));
            question.put("audio_group",group);
        }
        question.put("total",list.size());
        return question;
    }
    private void checkPosition(Connection c,Map<String,Object> row,long attachment)throws SQLException{
        if(!ExamExperience.from(row).sequential())return;
        var current=currentQuestion(c,row);
        for(String key:List.of("image_id","audio_id"))
            if(current.get(key)!=null && num(current,key)==attachment)return;
        throw new SecurityException();
    }
    public Map<String,Object> questionMedia(Access a,long attempt,long attachment)throws SQLException{
        return questionMedia(a,attempt,attachment,null);
    }
    public Map<String,Object> questionMedia(Access a,long attempt,long attachment,String viewTicket)throws SQLException{
        return questionMedia(a,attempt,attachment,viewTicket,null);
    }
    public Map<String,Object> questionMedia(Access a,long attempt,long attachment,String viewTicket,String playToken)throws SQLException{
        if(a==null || a.actor()==null || !"STUDENT".equals(a.role()))throw new SecurityException();
        return jdbc.read(c->{
            var active=auth.activeReadOnly(c,a.sessionRef());
            if(active==null || active.userId()!=a.actor().id() || !auth.roles(c,a.actor().id()).contains("STUDENT"))throw new SecurityException();
            var row=dao.readDetail(c,attempt,a.actor().id());
            var now=serverNow(c,row,dao);
            if(!"IN_PROGRESS".equals(row.get("status")) || expired(row,now))throw new SecurityException();
            ExamClientLease.requireView(row,a.sessionRef(),viewTicket,now);
            entitled(c,row,a.actor().id(),now,false);
            checkPosition(c,row,attachment);
            var media = dao.questionMedia(c,attempt,attachment);
            if(ExamExperience.from(row).managedAudio() && String.valueOf(media.get("media_type")).startsWith("audio/")){
                String key=audioKey(media);
                if(playToken==null || !audio.allows(c,attempt,key,uuid(playToken),a.sessionRef()))throw new SecurityException();
            }
            media.put("media_deadline", ((LocalDateTime) row.get("deadline_at")).toInstant(java.time.ZoneOffset.UTC));
            return media;
        });
    }

    private static String audioKey(Map<String,Object> media){
        if(!String.valueOf(media.get("media_type")).startsWith("audio/") || num(media,"current_audio")==0)
            throw new SecurityException();
        return (String)media.get("storage_key");
    }

    private static String uuid(String value){
        if(value==null || value.length()!=36 || !UUID.fromString(value).toString().equals(value))
            throw new IllegalArgumentException();
        return value;
    }

    public record AudioReceipt(long used,int limit,String state,String token,String reference,int resumeMs){}

    public AudioReceipt audioPlay(Access a,long attempt,long attachment,String client,String operation,
                                  String request,String token,String reference,int progress)throws SQLException{
        if(!Set.of("status","open","recover","progress","finish","abandon").contains(operation)
            || progress<0 || progress>86_400_000)throw new IllegalArgumentException();
        if(Set.of("open","recover").contains(operation))uuid(request);
        if(Set.of("progress","finish").contains(operation))uuid(token);
        if(Set.of("recover","abandon").contains(operation))uuid(reference);
        return run(a,true,c->{
            var row=dao.lock(c,attempt,a.actor().id());
            var now=serverNow(c,row,dao);
            if(!"IN_PROGRESS".equals(row.get("status")) || expired(row,now))throw new SecurityException();
            ExamClientLease.require(row,a.sessionRef(),client,now);
            entitled(c,row,a.actor().id(),now);
            var experience=ExamExperience.from(row);
            if(!experience.managedAudio())throw new IllegalArgumentException();
            checkPosition(c,row,attachment);
            String key=audioKey(dao.questionMedia(c,attempt,attachment));
            var latest=audio.latest(c,attempt,key);
            long used=audio.count(c,attempt,key);
            int limit=experience.listenLimit();
            boolean active=!latest.isEmpty() && latest.get("finished_at")==null;
            String grant=(String)latest.get("request_id");
            String recovery=(String)latest.get("recovery_id");
            boolean owns=!latest.isEmpty() && a.sessionRef().equals(latest.get("session_ref"));
            int position=latest.isEmpty()?0:(int)num(latest,"progress_ms");
            boolean canRecover=active && recovery==null
                && !now.isAfter(((LocalDateTime)latest.get("touched_at")).plusMinutes(15));
            String state=active?(canRecover?"RESUMABLE":"INTERRUPTED")
                :limit>0 && used>=limit?"EXHAUSTED":"READY";
            switch(operation){
                case "open" -> {
                    if(active && owns && request.equals(grant) && recovery==null)
                        return new AudioReceipt(used,limit,"GRANTED",(String)latest.get("play_token"),grant,position);
                    if(audio.seen(c,attempt,key,request))return new AudioReceipt(used,limit,"STALE",null,grant,0);
                    if(!"READY".equals(state))break;
                    String fresh=UUID.randomUUID().toString();
                    audio.open(c,attempt,key,request,fresh,a.sessionRef(),now);
                    return new AudioReceipt(used+1,limit,"GRANTED",fresh,request,0);
                }
                case "recover" -> {
                    if(!active || !reference.equals(grant))break;
                    if(request.equals(recovery) && owns)
                        return new AudioReceipt(used,limit,"GRANTED",(String)latest.get("play_token"),grant,position);
                    if(!canRecover)break;
                    String fresh=UUID.randomUUID().toString();
                    audio.recover(c,num(latest,"id"),request,fresh,a.sessionRef(),now);
                    return new AudioReceipt(used,limit,"GRANTED",fresh,grant,position);
                }
                case "progress","finish","abandon" -> {
                    boolean discard=operation.equals("abandon");
                    if(discard ? !reference.equals(grant) : !owns || !token.equals(latest.get("play_token")))
                        return new AudioReceipt(used,limit,"STALE",null,grant,0);
                    if(active){
                        long elapsed=Duration.between((LocalDateTime)latest.get("opened_at"),now).toMillis();
                        int allowed=experience.seekAllowed()?progress:
                            (int)Math.min(progress,Math.max(0,elapsed)*(experience.speedAllowed()?4:1)+2500);
                        audio.checkpoint(c,num(latest,"id"),allowed,now,!operation.equals("progress"));
                    }
                    state=operation.equals("progress") && active?"TRACKED":limit>0 && used>=limit?"EXHAUSTED":"READY";
                }
                default -> { }
            }
            return new AudioReceipt(used,limit,state,null,active?grant:null,0);
        });
    }
    public static final class ForcedSubmission extends IllegalStateException {
        public final Paper paper;
        ForcedSubmission(long id,String title){
            paper=new Paper(id,title,"FORCED_SUBMITTED",0,List.of(),false,false,false,"OFF",0,0,false,false,Map.of(),ExamExperience.DEFAULT);
        }
    }
    public long save(Access a,long id,long question,long revision,Set<Long> selected)throws SQLException{
        return save(a,id,question,revision,selected,null);
    }
    public long save(Access a,long id,long question,long revision,Set<Long> selected,String client)throws SQLException{
        return save(a,id,question,revision,selected,client,false,false);
    }
    public long save(Access a,long id,long question,long revision,Set<Long> selected,String client,boolean advance,boolean skip)throws SQLException{
        return run(a,true,c->{
            var attempt=dao.lock(c,id,a.actor().id());var now=serverNow(c,attempt,dao);
            if("FORCED_SUBMITTED".equals(attempt.get("status")))throw new ForcedSubmission(id,(String)attempt.get("title"));
            if(!"IN_PROGRESS".equals(attempt.get("status")) || expired(attempt,now))throw new IllegalStateException("Đã hết thời gian lưu bài.");
            ExamClientLease.require(attempt,a.sessionRef(),client,now);
            entitled(c,attempt,a.actor().id(),now);
            var item=dao.question(c,id,question);
            boolean sequential=ExamExperience.from(attempt).sequential();
            long position=num(item,"display_order");
            if(advance && (!sequential || (selected.isEmpty() && !skip)))throw new IllegalArgumentException();
            if(sequential && position!=num(attempt,"current_position"))
                throw new IllegalStateException("Câu hỏi đã khóa. Hãy đồng bộ lại vị trí.");
            var options=dao.options(c,id,question);var allowed=new HashSet<Long>();var stored=new HashSet<Long>();
            for(var opt:options){long oid=num(opt,"id");allowed.add(oid);if(num(opt,"selected")!=0)stored.add(oid);}
            if(!allowed.containsAll(selected) || ("SINGLE_CHOICE".equals(item.get("question_type")) && selected.size()>1))throw new IllegalArgumentException();
            if(!advance && stored.equals(selected))return num(item,"revision");
            if(num(item,"revision")!=revision)throw new IllegalStateException("Câu này đã được lưu ở phiên khác. Hãy tải lại.");
            long nextRevision=stored.equals(selected)?revision:dao.save(c,id,question,selected,now);
            if(advance)dao.advance(c,id,position);
            jdbc.changed(c,Kind.ATTEMPT_PROGRESS_UPDATED,num(attempt,"exam_id"),id);
            return nextRevision;
        });
    }
    private void finish(Connection c,Map<String,Object> attempt,long student,LocalDateTime now,boolean timeout)throws SQLException{
        dao.grade(c,attempt,now,timeout);dao.audit(c,student,"exam_attempts",num(attempt,"id"),timeout?"ATTEMPT_TIMEOUT":"ATTEMPT_SUBMIT");
        jdbc.changed(c,Kind.ATTEMPT_SUBMITTED,num(attempt,"exam_id"),num(attempt,"id"));
    }
    public void submit(Access a,long id,boolean timeoutOnly)throws SQLException{
        submit(a,id,timeoutOnly,null);
    }
    public void submit(Access a,long id,boolean timeoutOnly,String client)throws SQLException{
        run(a,true,c->{
            long student=a.actor().id();var attempt=dao.lock(c,id,student);var now=serverNow(c,attempt,dao);
            if(Set.of("SUBMITTED","AUTO_SUBMITTED","FORCED_SUBMITTED").contains(attempt.get("status")))return null;
            if(!"IN_PROGRESS".equals(attempt.get("status")))throw new IllegalStateException("Trạng thái lượt thi không cho phép nộp.");
            boolean timeout=expired(attempt,now);if(timeoutOnly && !timeout)throw new IllegalStateException("Lượt thi vẫn còn thời gian.");if(!timeout)entitled(c,attempt,student,now);
            if(!timeout)ExamClientLease.require(attempt,a.sessionRef(),client,now);
            finish(c,attempt,student,now,timeout);return null;
        });
    }
    public record Review(Map<String,Object> summary,List<Item> items,boolean released,String reason){}
    private record Availability(boolean running,boolean closed,boolean exhausted,List<Map<String,Object>> grants){}
    private Availability availability(Connection c,long exam,long student,long limit,LocalDateTime now)throws SQLException{
        var grants=dao.windows(c,exam,student,true);
        var attempts=dao.previous(c,exam,student);
        boolean running=attempts.stream().anyMatch(t->"IN_PROGRESS".equals(t.get("status")));
        long finished=attempts.stream().filter(t->Set.of("SUBMITTED","FORCED_SUBMITTED","AUTO_SUBMITTED").contains(t.get("status"))).count();
        var remaining=grants.stream().filter(g->now.isBefore((LocalDateTime)g.get("closes_at"))).toList();
        var applicable=remaining.isEmpty()?grants:remaining;
        boolean exhausted=!applicable.isEmpty() && applicable.stream().allMatch(g->
            finished>=((Number)Objects.requireNonNullElse(g.get("max_attempts_override"),limit)).longValue());
        return new Availability(running,remaining.isEmpty(),exhausted,grants);
    }
    private String releaseBlock(Connection c,Map<String,Object> row,long student,Availability own,LocalDateTime now)throws SQLException{
        long exam=num(row,"exam_id");
        if(own.running)return "Bạn vẫn đang làm bài trong đề này.";
        boolean closed=(!"PUBLISHED".equals(row.get("exam_status")) || own.closed());
        String mode=String.valueOf(row.get("answer_release_mode"));
        boolean allowed=switch(mode){
            case "AFTER_SUBMIT" -> true;
            case "AFTER_CLOSE" -> closed;
            case "AFTER_ATTEMPTS_EXHAUSTED" -> own.exhausted();
            case "AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE" -> closed || own.exhausted();
            case "MANUAL" -> reviews.published(c,exam);
            default -> false;
        };
        if(!allowed)return switch(mode){
            case "AFTER_CLOSE", "AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE" -> {
                var end=own.grants().stream().map(g->(LocalDateTime)g.get("closes_at")).max(Comparator.naturalOrder()).orElseThrow();
                String condition=mode.equals("AFTER_CLOSE")?"Kỳ thi chưa kết thúc.":
                    "Bạn chưa dùng hết lượt thi và kỳ thi chưa kết thúc. Hệ thống sẽ kiểm tra lại khi một trong hai điều kiện được đáp ứng.";
                yield condition+" Lịch thi của bạn đóng lúc "+vn.edu.onlineexam.util.VietnamTime.display(end)+"."
                    +(reviews.shared(c,num(row,"id"),exam).isEmpty()?"":" Việc mở đáp án còn phụ thuộc vào quyền thi các đề dùng chung câu hỏi.");
            }
            case "AFTER_ATTEMPTS_EXHAUSTED" -> "Bạn chưa sử dụng hết số lượt thi được phép.";
            case "MANUAL" -> "Giảng viên chưa công bố đáp án.";
            default -> "Đề thi này không cho phép xem đáp án.";
        };
        for(var other:reviews.shared(c,num(row,"id"),exam)){
            var access=availability(c,num(other,"id"),student,num(other,"max_attempts"),now);
            if(access.running() || (!access.closed() && !access.exhausted()))
                return "Tạm hoãn đáp án vì bạn còn có thể thi đề khác sử dụng chung câu hỏi.";
        }
        return "";
    }
    private final ReviewDao reviews=new ReviewDao();
    private Map<String,Object> reviewable(Connection c,long id,long student)throws SQLException{
        var row=dao.lock(c,id,student);
        if(!ExamExperience.from(row).review() || row.get("graded_at")==null ||
           !Set.of("SUBMITTED","FORCED_SUBMITTED","AUTO_SUBMITTED").contains(row.get("status")))throw new SecurityException();
        return row;
    }
    public Review review(Access a,long id)throws SQLException{
        return run(a,true,c->{
            long student=a.actor().id();
            var row=reviewable(c,id,student);
            var now=dao.now(c);
            var own=availability(c,num(row,"exam_id"),student,num(row,"max_attempts"),now);
            var reason=releaseBlock(c,row,student,own,now);
            var summary=new LinkedHashMap<>(dao.history(c,"STUDENT",student).stream().filter(r->num(r,"id")==id).findFirst().orElseThrow());
            for(var grant:own.grants()){
                if(dao.matchesOriginalGrant(c,row,grant)){
                    summary.put("limit",Objects.requireNonNullElse(grant.get("max_attempts_override"),row.get("max_attempts")));
                    break;
                }
            }
            summary.put("warnings",new ProctoringWarningDao().total(c,id));
            var submitted=(LocalDateTime)row.get("submitted_at");
            var deadline=(LocalDateTime)row.get("deadline_at");
            summary.put("seconds",Duration.between((LocalDateTime)row.get("started_at"),submitted.isAfter(deadline)?deadline:submitted).toSeconds());
            var options=reviews.choices(c,id,reason.isEmpty(),ExamExperience.from(row).explanations());
            var items=dao.questions(c,id).stream().map(q->new Item(q,options.get(num(q,"id")))).toList();
            return new Review(summary,items,reason.isEmpty(),reason);
        });
    }
    public Map<String,Object> reviewMedia(Access a,long id,long attachment)throws SQLException{
        return run(a,true,c->{
            var row=reviewable(c,id,a.actor().id());
            var media=dao.questionMedia(c,id,attachment);
            if(!String.valueOf(media.get("media_type")).startsWith("image/")){
                var now=dao.now(c);
                var own=availability(c,num(row,"exam_id"),a.actor().id(),num(row,"max_attempts"),now);
                if(!releaseBlock(c,row,a.actor().id(),own,now).isEmpty())throw new SecurityException();
            }
            return media;
        });
    }
    public List<Map<String,Object>> history(Access a)throws SQLException{return run(a,false,c->dao.history(c,a.role(),a.actor().id()));}
    public StudentExamList studentHistory(Access a,StudentExamList.Query query)throws SQLException{
        return run(a,true,c->dao.studentHistory(c,a.actor().id(),query));
    }
    /** The container invokes this independently of a student's browser or login session. */
    public long expireBatch(long cursor)throws SQLException{
        var due=jdbc.read(c->dao.due(c,cursor));
        for(var row:due){
            long id=num(row,"id");
            try{jdbc.transaction(c->{
                var attempt=dao.lock(c,id,num(row,"student_id"));var now=dao.now(c);
                if("IN_PROGRESS".equals(attempt.get("status")) && expired(attempt,now)){
                    dao.grade(c,attempt,now,true);dao.audit(c,null,"exam_attempts",id,"ATTEMPT_TIMEOUT");
                    jdbc.changed(c,Kind.ATTEMPT_SUBMITTED,num(attempt,"exam_id"),id);
                }
                return null;
            });}catch(SQLException | IllegalStateException failure){
                System.getLogger(AttemptService.class.getName()).log(System.Logger.Level.WARNING,
                    "Lượt hết hạn chưa chấm được, sẽ thử lại sau. ID: "+id);
            }
        }
        return due.size()<50?0:num(due.getLast(),"id");
    }
}
