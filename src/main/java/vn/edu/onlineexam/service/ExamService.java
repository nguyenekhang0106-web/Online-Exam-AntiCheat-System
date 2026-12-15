package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.text.Normalizer;
import java.util.*;
import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.dao.ExamAssignmentDao.Scope;
import vn.edu.onlineexam.model.StudentExamList;
import vn.edu.onlineexam.model.ExamExperience;
import vn.edu.onlineexam.model.WarningRule;
import vn.edu.onlineexam.service.QuestionBankService.Access;

public final class ExamService {
    private final JdbcUnitOfWork jdbc;
    private final AuthDao auth=new AuthDao();
    private final ExamDao exams=new ExamDao();
    private final ExamQuestionDao questions=new ExamQuestionDao();
    private final ExamAssignmentDao assignments=new ExamAssignmentDao();
    public ExamService(JdbcUnitOfWork jdbc){this.jdbc=jdbc;}
    public record Detail(Map<String,Object> exam,List<Map<String,Object>> items,List<Map<String,Object>> choices,List<Map<String,Object>> filterSuggestions,
                         List<Map<String,Object>> schedule,List<Map<String,Object>> courses,List<Map<String,Object>> students,List<Map<String,Object>> classes,String blockReason){}
    public record Config(String title,int duration,int attempts,BigDecimal pass,String instructions,boolean shuffleQuestions,
                         boolean shuffleOptions,String scorePolicy,String resultRelease,String answerRelease,Long policy,String mode,Integer count,
                         ExamExperience experience){
        public Config(String title,int duration,int attempts,BigDecimal pass,String instructions,boolean shuffleQuestions,
                      boolean shuffleOptions,String scorePolicy,String resultRelease,String answerRelease,Long policy,String mode,Integer count){
            this(title,duration,attempts,pass,instructions,shuffleQuestions,shuffleOptions,scorePolicy,resultRelease,answerRelease,policy,mode,count,null);
        }
        public Config {
            if(!Set.of("FIXED","RANDOM_PER_ATTEMPT").contains(mode) || ("FIXED".equals(mode)?count!=null:count==null || count<1))
                throw new SelectionError("Chế độ cố định cần để trống số câu. Chế độ ngẫu nhiên cần số câu lớn hơn 0.");
            if(title==null || title.isBlank() || title.strip().codePointCount(0,title.strip().length())>200)throw new IllegalArgumentException();
            title=title.strip(); positiveShort(duration);positiveShort(attempts);decimal(pass,new BigDecimal("100"));
            if(instructions==null || instructions.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65535
                    || !Set.of("HIGHEST","LATEST","FIRST").contains(scorePolicy)
                    || !Set.of("MANUAL","IMMEDIATE","AFTER_CLOSE").contains(resultRelease)
                    || !Set.of("NEVER","AFTER_CLOSE","MANUAL","AFTER_SUBMIT","AFTER_ATTEMPTS_EXHAUSTED","AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE").contains(answerRelease))throw new IllegalArgumentException();
        }
    }
    public static final class SelectionError extends IllegalArgumentException {
        SelectionError(String message){super(message);}
    }
    private static void validatePool(List<Map<String,Object>> pool,int count){
        if(count>pool.size())throw new SelectionError("Số câu cần rút vượt số câu nguồn.");
        var ids=new HashSet<Object>();
        BigDecimal weight=(BigDecimal)pool.getFirst().get("points");
        for(var row:pool){
            if(!ids.add(row.get("question_id")))throw new SelectionError("Nguồn có nhiều phiên bản của cùng một câu.");
            if(weight.compareTo((BigDecimal)row.get("points"))!=0)throw new SelectionError("Các câu nguồn phải có cùng điểm số.");
        }
    }
    private static void positiveShort(int n){if(n<1 || n>Short.MAX_VALUE)throw new IllegalArgumentException();}
    private static void decimal(BigDecimal n,BigDecimal max){if(n==null || n.scale()>2 || n.signum()<0 || n.compareTo(max)>0)throw new IllegalArgumentException();}
    private <T>T session(Access a,Set<String> allowed,JdbcUnitOfWork.Work<T> work)throws SQLException{
        if(a==null || a.actor()==null || !allowed.contains(a.role()) || !a.actor().roles().contains(a.role()))throw new SecurityException();
        try{return jdbc.transaction(c->{
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            if(!Long.valueOf(a.actor().id()).equals(auth.active(c,a.sessionRef())) || !auth.roles(c,a.actor().id()).contains(a.role()))throw new SecurityException();
            return work.execute(c);
        });}catch(SQLException ex){if(Set.of(1062,1205,1213,1451,1452).contains(ex.getErrorCode()))throw new IllegalStateException("Conflict");throw ex;}
    }
    private static final Set<String> STAFF=Set.of("ADMIN","TEACHER"), TEACHER=Set.of("TEACHER");
    private Map<String,Object> owned(Connection c,Access a,long id)throws SQLException{
        var e=exams.exam(c,id,true);
        if("TEACHER".equals(a.role()) && number(e,"created_by")!=a.actor().id())throw new SecurityException();
        return e;
    }
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    public List<Map<String,Object>> list(Access a,String term,String status,String sort,int page)throws SQLException{
        if(page<1 || term.length()>200 || !Set.of("","DRAFT","PUBLISHED","CLOSED","ARCHIVED").contains(status))throw new IllegalArgumentException();
        return session(a,STAFF,c->exams.list(c,"TEACHER".equals(a.role())?a.actor().id():null,term,status,sort,page));
    }
    public List<String> titles(Access a,String status)throws SQLException{
        return session(a,STAFF,c->exams.titles(c,"TEACHER".equals(a.role())?a.actor().id():null,status));
    }
    public List<Map<String,Object>> subjects(Access a)throws SQLException{return session(a,TEACHER,c->QuestionCatalogDao.subjects(c,null));}
    public List<Map<String,Object>> policies(Access a)throws SQLException{return session(a,TEACHER,c->exams.policies(c,a.actor().id()));}
    public StudentExamList calendar(Access a,StudentExamList.Query query)throws SQLException{
        return session(a,Set.of("STUDENT"),c->{
            var slots=assignments.schedule(c,null,a.actor().id());
            markCalendarConflicts(slots);
            var byStatus=slots.stream().filter(slot -> query.status().isEmpty() || query.status().equals(slot.get("window_state"))).toList();
            var suggestions=byStatus.stream().map(slot -> (String)slot.get("title")).distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList();
            String term=searchTitle(query.term());
            var matching=byStatus.stream()
                .filter(slot -> searchTitle((String)slot.get("title")).contains(term))
                .sorted(Comparator.<Map<String,Object>,LocalDateTime>comparing(slot -> (LocalDateTime)slot.get("opens_at")).reversed()
                    .thenComparing(slot -> (String)slot.get("scope")).thenComparingLong(slot -> number(slot,"id")))
                .toList();
            long page=query.pageFor(matching.size());
            int start=(int)((page-1)*StudentExamList.PAGE_SIZE);
            return new StudentExamList(query,matching.subList(start,Math.min(matching.size(),start+StudentExamList.PAGE_SIZE)),
                suggestions,matching.size(),page);
        });
    }

    private static String searchTitle(String title) {
        return Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "").replace('đ', 'd');
    }

    // schedule() returns this student's windows in ascending opens_at order.
    static void markCalendarConflicts(List<Map<String,Object>> slots){
        var active=new ArrayList<Map<String,Object>>();
        for(var slot:slots){
            var conflicts=new LinkedHashMap<Long,String>();
            slot.put("conflicts",conflicts);
            if("ENDED".equals(slot.get("window_state")))continue;
            var start=(LocalDateTime)slot.get("opens_at");
            active.removeIf(previous -> !((LocalDateTime)previous.get("closes_at")).isAfter(start));
            for(var previous:active){
                long exam=number(slot,"exam_id"),other=number(previous,"exam_id");
                if(exam==other)continue;
                conflicts.put(other,(String)previous.get("title"));
                @SuppressWarnings("unchecked")
                var opposite=(Map<Long,String>)previous.get("conflicts");
                opposite.put(exam,(String)slot.get("title"));
            }
            active.add(slot);
        }
    }
    public Detail detail(Access a,long id,String difficulty,String bank,String topic)throws SQLException{
        return session(a,STAFF,c->{
            var e=owned(c,a,id);long subject=number(e,"subject_id"),actor=a.actor().id();
            boolean teacher="TEACHER".equals(a.role()),draft=teacher && "DRAFT".equals(e.get("status")),published=teacher && "PUBLISHED".equals(e.get("status"));
            return new Detail(e,teacher?questions.items(c,id):List.of(),draft?questions.choices(c,subject,actor,difficulty,bank,topic):List.of(),
                draft?questions.filterSuggestions(c,subject,actor):List.of(),
                assignments.schedule(c,id,null),published?assignments.targets(c,subject,actor,Scope.COURSE):List.of(),published?assignments.targets(c,subject,actor,Scope.STUDENT):List.of(),published?assignments.targets(c,subject,actor,Scope.CLASS):List.of(),
                draft && exams.used(c,id)?"Đề nháp đã có phân công hoặc lượt thi nên đã khóa chỉnh sửa. Hãy tạo đề nháp mới để áp dụng quy định khác.":teacher && (published || "CLOSED".equals(e.get("status")))?exams.transitionBlockReason(c,id,published):null);
        });
    }
    private static final Set<String> AUDITED_EXAM_ACTIONS = Set.of(
        "EXAM_PUBLISHED","EXAM_CLOSED","EXAM_ARCHIVED","EXAM_ASSIGN","EXAM_RESCHEDULE","EXAM_CANCEL");
    public long create(Access a,long subject,Config cfg)throws SQLException{
        return session(a,TEACHER,c->{
            try{QuestionCatalogDao.lockSubject(c,subject,null);}
            catch(NoSuchElementException | IllegalStateException unavailable){
                throw new CreateFieldError("subject","Môn học đã chọn không còn khả dụng. Hãy chọn môn khác.");
            }
            long id=exams.create(c,subject,a.actor().id(),cfg.title,cfg.duration,cfg.attempts,cfg.pass);
            options(c,id,cfg);
            if(cfg.policy!=null){
                try{exams.policy(c,id,a.actor().id(),cfg.policy);}
                catch(NoSuchElementException unavailable){
                    throw new CreateFieldError("policy","Mẫu quy định đã chọn không còn khả dụng. Hãy chọn mẫu khác.");
                }
            }
            return id;
        });
    }
    public static final class CreateFieldError extends IllegalArgumentException {
        public final String field;
        CreateFieldError(String field,String message){super(message);this.field=field;}
    }
    @FunctionalInterface private interface Change {void apply(Connection c,Map<String,Object> e)throws SQLException;}
    private long change(Access a,long id,long stamp,String state,String action,Change work)throws SQLException{
        return session(a,TEACHER,c->{
            var e=owned(c,a,id);
            if(number(e,"stamp")!=stamp || !state.equals(e.get("status")) || (state.equals("DRAFT") && exams.used(c,id)))throw new IllegalStateException();
            work.apply(c,e);
            long nextStamp=exams.bumpStamp(c,id);
            if(AUDITED_EXAM_ACTIONS.contains(action))exams.audit(c,a.actor().id(),id,action);
            jdbc.changed(c,Kind.EXAM_UPDATED,id,null);
            return nextStamp;
        });
    }
    public long publishAnswers(Access a,long id,long stamp,boolean confirmed)throws SQLException{
        if(!confirmed)throw new IllegalArgumentException();
        return session(a,TEACHER,c->{
            var e=owned(c,a,id);
            var reviews=new ReviewDao();
            if(!Set.of("PUBLISHED","CLOSED").contains(e.get("status")) ||
               !"MANUAL".equals(e.get("answer_release_mode")) || !ExamExperience.from(e).review())throw new SecurityException();
            if(reviews.published(c,id))return number(e,"stamp");
            if(number(e,"stamp")!=stamp)throw new IllegalStateException();
            reviews.publish(c,id,a.actor().id());
            exams.audit(c,a.actor().id(),id,"EXAM_ANSWERS_RELEASED");
            return exams.bumpStamp(c,id);
        });
    }
    public long explain(Access a,long id,long stamp,long version,String text)throws SQLException{
        if(text.isBlank() || text.length()>8000)throw new IllegalArgumentException();
        return change(a,id,stamp,"DRAFT","EXAM_EDIT",(c,e)->new ReviewDao().explain(c,id,version,text.strip()));
    }
    public long edit(Access a,long id,long stamp,Config cfg)throws SQLException{
        return change(a,id,stamp,"DRAFT","EXAM_EDIT",(c,e)->{
            if("RANDOM_PER_ATTEMPT".equals(cfg.mode))validatePool(questions.items(c,id),cfg.count);
            exams.edit(c,id,cfg.title,cfg.duration,cfg.attempts,cfg.pass);
            options(c,id,cfg);
            if(!Objects.equals(e.get("policy_id"),cfg.policy))exams.policy(c,id,a.actor().id(),cfg.policy);
            if("1".equals(e.get("enforced")) && !exams.supportsWarnings(c,id))
                throw new SelectionError("Hãy tắt tự động kết thúc trước khi bỏ mẫu hoặc chọn mẫu không tạo cảnh báo.");
        });
    }
    private void options(Connection c,long id,Config cfg)throws SQLException{
        exams.selection(c,id,cfg.mode,cfg.count);
        exams.options(c,id,cfg.instructions,cfg.shuffleQuestions,cfg.shuffleOptions,cfg.scorePolicy,cfg.resultRelease,cfg.answerRelease);
        if(cfg.experience!=null)exams.experience(c,id,cfg.experience);
    }
    public long item(Access a,long id,long stamp,String action,long version,Integer order,BigDecimal points)throws SQLException{
        if(!Set.of("add","remove","revise").contains(action) || order!=null && order<0
                || action.equals("revise") && (order==null || points==null))throw new IllegalArgumentException();
        if(points!=null)decimal(points,new BigDecimal("99999.99"));
        return change(a,id,stamp,"DRAFT","EXAM_ITEM_"+action.toUpperCase(Locale.ROOT),(c,e)->{
            if(action.equals("remove"))questions.remove(c,id,version);
            else {
                BigDecimal defaultPoints=questions.validate(c,number(e,"subject_id"),a.actor().id(),version);
                long position=order==null?questions.nextPosition(c,id):order;
                if(position>Integer.MAX_VALUE)throw new SelectionError("Không thể tự đánh số tiếp. Hãy nhập thứ tự còn trống.");
                questions.save(c,id,version,(int)position,points==null?defaultPoints:points,action.equals("revise"));
            }
        });
    }
    public long enforcement(Access a,long id,long stamp,boolean enabled,Integer limit,BigDecimal penalty,Map<WarningRule,WarningRule.Mode> modes)throws SQLException{
        return enforcement(a,id,stamp,enabled,limit,penalty,modes,null);
    }
    public long enforcement(Access a,long id,long stamp,boolean enabled,Integer limit,BigDecimal penalty,Map<WarningRule,WarningRule.Mode> modes,Integer reloadAt)throws SQLException{
        if(reloadAt!=null && (reloadAt<1 || reloadAt>100))throw new SelectionError("Ngưỡng tải lại phải từ 1 đến 100 lần.");
        if(enabled){
            if(limit==null || limit<1)throw new SelectionError("Tổng số cảnh báo phải là số nguyên dương.");
            decimal(penalty,new BigDecimal("9999999.99"));
        }
        return change(a,id,stamp,"DRAFT","EXAM_ENFORCEMENT",(c,e)->{
            if(!modes.isEmpty())exams.warningModes(c,id,modes);
            if(reloadAt!=null)exams.reloadWarningAt(c,id,reloadAt);
            if(enabled && !exams.supportsWarnings(c,id))throw new SelectionError("Bật ít nhất một quy tắc tạo cảnh báo chính thức.");
            if(enabled){
                var pool=questions.items(c,id);
                BigDecimal max=pool.stream().map(item->(BigDecimal)item.get("points")).reduce(BigDecimal.ZERO,BigDecimal::add);
                if("RANDOM_PER_ATTEMPT".equals(e.get("selection_mode"))){
                    validatePool(pool,Math.toIntExact(number(e,"question_count")));
                    max=((BigDecimal)pool.getFirst().get("points")).multiply(BigDecimal.valueOf(number(e,"question_count")));
                }
                if(penalty.compareTo(max)>0)throw new SelectionError("Điểm trừ vượt điểm tối đa của lượt thi.");
            }
            exams.enforcement(c,id,enabled,enabled?limit:null,enabled?penalty:null);
        });
    }
    public long webcam(Access a,long exam,long stamp,String mode,boolean noFace,int noSeconds,boolean many,int manySeconds,boolean photo,boolean live)throws SQLException {
        if(noSeconds<1 || noSeconds>120 || manySeconds<1 || manySeconds>120 || !Set.of("OFF","OPTIONAL","REQUIRED").contains(mode))throw new IllegalArgumentException();
        return change(a,exam,stamp,"DRAFT","EXAM_WEBCAM_UPDATE",(c,e)->{
            var noneMode=WarningRule.NO_FACE.mode(e);
            var manyMode=WarningRule.MULTIPLE_FACES.mode(e);
            boolean usesAi=(noneMode==null?noFace:noneMode!=WarningRule.Mode.OFF)
                || (manyMode==null?many:manyMode!=WarningRule.Mode.OFF);
            exams.webcam(c,exam,mode,noFace,noSeconds,many,manySeconds,photo && !"OFF".equals(mode) && usesAi,live && !"OFF".equals(mode));
            if("1".equals(e.get("enforced")) && !exams.supportsWarnings(c,exam))
                throw new SelectionError("Hãy tắt tự động kết thúc trước khi tắt quy tắc chính thức cuối cùng.");
        });
    }
    public long customizePolicy(Access a,long exam,long stamp,String name,boolean focus,int tabs,
                                boolean fullscreen,int exits,boolean paste)throws SQLException{
        String label=name.strip();
        if(label.isEmpty() || label.codePointCount(0,label.length())>150 || tabs<0 || exits<0)
            throw new IllegalArgumentException();
        return change(a,exam,stamp,"DRAFT","EXAM_POLICY_CREATE",(c,e)->{
            Long base=e.get("policy_id") instanceof Number n?n.longValue():null;
            long owner=a.actor().id();
            long policy=exams.copyPolicy(c,base,owner,label,focus,tabs,fullscreen,exits,paste);
            exams.policy(c,exam,owner,policy);
            if("1".equals(e.get("enforced")) && !exams.supportsWarnings(c,exam))
                throw new SelectionError("Hãy tắt tự động kết thúc trước khi tắt quy tắc chính thức cuối cùng.");
        });
    }
    public long transition(Access a,long id,long stamp,String next)throws SQLException{
        String from=switch(next){case "PUBLISHED"->"DRAFT";case "CLOSED"->"PUBLISHED";case "ARCHIVED"->"CLOSED";default->throw new IllegalArgumentException();};
        return change(a,id,stamp,from,"EXAM_"+next,(c,e)->{
            if(next.equals("PUBLISHED")){
                QuestionCatalogDao.lockSubject(c,number(e,"subject_id"),null);
                validateComposition(c,e,a.actor().id());
            }else{
                // change() holds the exam write lock, which is also used to serialize admission to an attempt.
                String reason=exams.transitionBlockReason(c,id,next.equals("CLOSED"));
                if(reason!=null)throw new IllegalStateException(reason);
            }
            exams.transition(c,id,next);
        });
    }
    private void validateComposition(Connection c,Map<String,Object> e,long owner)throws SQLException{
        BigDecimal total=BigDecimal.ZERO;
        var pool=questions.items(c,number(e,"id"));
        if("RANDOM_PER_ATTEMPT".equals(e.get("selection_mode")))validatePool(pool,Math.toIntExact(number(e,"question_count")));
        for(var item:pool){
            questions.validate(c,number(e,"subject_id"),owner,number(item,"question_version_id"));
            total=total.add((BigDecimal)item.get("points"));
        }
        if("1".equals(e.get("enforced"))){
            BigDecimal max="RANDOM_PER_ATTEMPT".equals(e.get("selection_mode"))?
                ((BigDecimal)pool.getFirst().get("points")).multiply(BigDecimal.valueOf(number(e,"question_count"))):total;
            if(!exams.supportsWarnings(c,number(e,"id")) || new BigDecimal((String)e.get("penalty")).compareTo(max)>0)
                throw new SelectionError("Kiểm tra quy tắc giám sát và điểm trừ theo số câu thực nhận.");
        }
        if(total.signum()<=0 || !"ALL_OR_NOTHING".equals(e.get("grading_policy")))throw new IllegalStateException();
    }
    public static final class ScheduleWarning extends RuntimeException {
        public final List<Map<String,Object>> conflicts;
        ScheduleWarning(List<Map<String,Object>> conflicts){this.conflicts=conflicts;}
    }
    public long assign(Access a,long id,long stamp,String action,Scope scope,long target,LocalDateTime opens,LocalDateTime closes,Integer limit,boolean confirmed)throws SQLException{
        if(!Set.of("assign","reschedule","cancel").contains(action) || target<1 || scope==Scope.PUBLIC && target!=id)throw new IllegalArgumentException();
        if(!action.equals("cancel") && (opens==null || closes==null || !opens.isBefore(closes) || opens.getYear()<1000 || closes.getYear()>9999
                || opens.getNano()%1000000!=0 || closes.getNano()%1000000!=0))throw new IllegalArgumentException();
        if(limit!=null)positiveShort(limit);
        return change(a,id,stamp,"PUBLISHED","EXAM_"+action.toUpperCase(Locale.ROOT),(c,e)->{
            if(!action.equals("cancel")){
                if(e.get("policy_snapshot_json")==null)throw new IllegalStateException();
                validateComposition(c,e,a.actor().id());
                assignments.validateTarget(c,number(e,"subject_id"),a.actor().id(),scope,target);
                if(!confirmed){
                    var conflicts=assignments.overlappingSchedules(c,id,scope,target,opens,closes);
                    if(!conflicts.isEmpty())throw new ScheduleWarning(conflicts);
                }
            }
            assignments.change(c,id,a.actor().id(),scope,target,opens,closes,limit,action);
        });
    }
}
