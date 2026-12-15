package vn.edu.onlineexam.dao;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.math.BigDecimal;
import vn.edu.onlineexam.model.StudentExamList;

/** All locks and writes belong to the service transaction. */
public final class AttemptDao extends QuestionCatalogDao {
    public static long num(Map<String,Object> row,String key){
        Object value=row.get(key);
        return value instanceof Boolean flag ? (flag?1:0) : ((Number)value).longValue();
    }
    public LocalDateTime now(Connection c)throws SQLException{
        try(var p=c.prepareStatement("SELECT UTC_TIMESTAMP(3)");var r=p.executeQuery()){r.next();return r.getObject(1,LocalDateTime.class);}
    }
    public Map<String,Object> exam(Connection c,long id)throws SQLException{
        return one(c,"SELECT id,title,instructions,status,"+vn.edu.onlineexam.model.ExamExperience.PROJECTION+vn.edu.onlineexam.model.WarningRule.projection()+"JSON_VALUE(policy_snapshot_json,'$.webcam.live') live,JSON_VALUE(policy_snapshot_json,'$.webcam.photo') photo,JSON_VALUE(policy_snapshot_json,'$.webcam.mode') webcam_mode,policy_snapshot_json->>'$.max_tab_switches' tabs,policy_snapshot_json->>'$.warn_on_focus_loss' focus_policy,policy_snapshot_json->>'$.max_fullscreen_exits' exits,policy_snapshot_json->>'$.require_fullscreen' fullscreen_policy,COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3) reload_warning_at,policy_snapshot_json->>'$.enforcement.version' policy_version,policy_snapshot_json->>'$.enforcement.enabled' enforced,policy_snapshot_json->>'$.enforcement.warning_limit' warn_limit,policy_snapshot_json->>'$.enforcement.penalty_points' penalty,max_attempts,duration_minutes,grading_policy,policy_snapshot_json,shuffle_questions,shuffle_options FROM exams e WHERE id=? FOR SHARE",id);
    }
    public List<Map<String,Object>> windows(Connection c,long exam,long student)throws SQLException{
        return windows(c,exam,student,true);
    }
    public List<Map<String,Object>> windows(Connection c,long exam,long student,boolean lock)throws SQLException{
        if(!lock){
            return rows(c,"""
                SELECT id grant_id,opens_at,closes_at,max_attempts_override,'PERSONAL' scope
                FROM exam_student_assignments WHERE exam_id=? AND student_id=?
                UNION ALL
                SELECT a.id grant_id,a.opens_at,a.closes_at,a.max_attempts_override,'COURSE' scope
                FROM exam_course_assignments a
                JOIN course_offerings o ON o.id=a.offering_id
                JOIN course_enrollments n ON n.offering_id=o.id
                JOIN exams e ON e.id=a.exam_id AND e.subject_id=o.subject_id
                WHERE a.exam_id=? AND n.student_id=? AND n.status='ENROLLED' AND o.status='ACTIVE'
                UNION ALL
                SELECT a.id grant_id,a.opens_at,a.closes_at,a.max_attempts_override,'CLASS' scope
                FROM exam_class_assignments a
                JOIN classes cl ON cl.id=a.class_id
                JOIN class_students cs ON cs.class_id=cl.id
                WHERE a.exam_id=? AND cs.student_id=? AND cs.status='ACTIVE' AND cl.status='ACTIVE'
                UNION ALL
                SELECT id grant_id,opens_at,closes_at,max_attempts_override,'PUBLIC' scope
                FROM exam_public_assignments WHERE exam_id=?
                """,exam,student,exam,student,exam,student,exam);
        }
        String suffix=" FOR SHARE";
        var personal=rows(c,"SELECT id grant_id,opens_at,closes_at,max_attempts_override,'PERSONAL' scope FROM exam_student_assignments WHERE exam_id=? AND student_id=?"+suffix,exam,student);
        personal.addAll(rows(c,"""
            SELECT a.id grant_id,a.opens_at,a.closes_at,a.max_attempts_override,'COURSE' scope FROM exam_course_assignments a
            JOIN course_offerings o ON o.id=a.offering_id JOIN course_enrollments n ON n.offering_id=o.id
            JOIN exams e ON e.id=a.exam_id AND e.subject_id=o.subject_id
            WHERE a.exam_id=? AND n.student_id=? AND n.status='ENROLLED' AND o.status='ACTIVE'"""+suffix,exam,student));
        personal.addAll(rows(c,"""
            SELECT a.id grant_id,a.opens_at,a.closes_at,a.max_attempts_override,'CLASS' scope FROM exam_class_assignments a
            JOIN classes cl ON cl.id=a.class_id JOIN class_students cs ON cs.class_id=cl.id
            WHERE a.exam_id=? AND cs.student_id=? AND cs.status='ACTIVE' AND cl.status='ACTIVE'"""+suffix,exam,student));
        personal.addAll(rows(c,"SELECT id grant_id,opens_at,closes_at,max_attempts_override,'PUBLIC' scope FROM exam_public_assignments WHERE exam_id=?"+suffix,exam));
        return personal;
    }
    public List<Map<String,Object>> previous(Connection c,long exam,long student)throws SQLException{
        return rows(c,"SELECT id,attempt_no,status,deadline_at FROM exam_attempts WHERE exam_id=? AND student_id=? ORDER BY attempt_no DESC FOR UPDATE",exam,student);
    }
    public Map<String,Object> lock(Connection c,long id,long student)throws SQLException{
        return attemptDetail(c,id,student,true);
    }
    public Map<String,Object> readDetail(Connection c,long id,long student)throws SQLException{
        return attemptDetail(c,id,student,false);
    }
    private Map<String,Object> attemptDetail(Connection c,long id,long student,boolean lock)throws SQLException{
        return one(c,"""
            SELECT a.*,e.answer_release_mode,e.max_attempts,UTC_TIMESTAMP(3) server_now,e.title,e.status exam_status,e.pass_percentage,e.grading_policy,
            """+vn.edu.onlineexam.model.ExamExperience.PROJECTION+vn.edu.onlineexam.model.WarningRule.projection()+"""
            COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3) reload_warning_at,
            e.policy_snapshot_json->>'$.warn_on_focus_loss' monitor_focus,
            e.policy_snapshot_json->>'$.require_fullscreen' monitor_fullscreen,
            JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_face') no_face,JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_seconds') no_seconds,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_faces') many_faces,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_seconds') many_seconds,JSON_VALUE(e.policy_snapshot_json,'$.webcam.live') live,JSON_VALUE(e.policy_snapshot_json,'$.webcam.photo') photo,JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') webcam_mode,e.policy_snapshot_json->>'$.detect_paste' monitor_paste FROM exam_attempts a JOIN exams e ON e.id=a.exam_id
            WHERE a.id=? AND a.student_id=?""" + (lock ? " FOR UPDATE OF a FOR SHARE OF e" : ""),id,student);
    }
    public long audit(Connection c,Long student,String type,long id,String action)throws SQLException{
        return insert(c,"INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code) VALUES(?,?,?,?)",student,type,id,action);
    }
    public void auditStart(Connection c,long student,long attempt,Map<String,Object> grant)throws SQLException{
        update(c,"""
            INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code,detail_json)
            VALUES(?,'exam_attempts',?,'ATTEMPT_START',JSON_OBJECT('scope',?,'assignment',?))
            """,student,attempt,grant.get("scope"),grant.get("grant_id"));
    }
    public boolean matchesOriginalGrant(Connection c,Map<String,Object> attempt,Map<String,Object> grant)throws SQLException{
        Object storedScope=attempt.get("grant_scope");
        Object storedId=attempt.get("grant_id");
        if(storedScope!=null && storedId!=null){
            return Objects.equals(storedScope,grant.get("scope")) && ((Number)storedId).longValue()==num(grant,"grant_id");
        }
        return originalGrant(c,num(attempt,"id"),grant);
    }
    public boolean originalGrant(Connection c,long attempt,Map<String,Object> grant)throws SQLException{
        return exists(c,"""
            SELECT id FROM audit_logs WHERE target_type='exam_attempts' AND target_id=? AND action_code='ATTEMPT_START'
            AND detail_json->>'$.scope'=? AND detail_json->>'$.assignment'=? LIMIT 1
            """,attempt,grant.get("scope"),grant.get("grant_id").toString());
    }
    public List<Map<String,Object>> due(Connection c,long after)throws SQLException{
        return rows(c,"""
            SELECT a.id,a.student_id FROM exam_attempts a JOIN exams e ON e.id=a.exam_id
            WHERE a.id>? AND a.status='IN_PROGRESS' AND a.deadline_at<=UTC_TIMESTAMP(3)
            AND e.grading_policy='ALL_OR_NOTHING' AND EXISTS(SELECT 1 FROM attempt_questions q WHERE q.attempt_id=a.id)
            ORDER BY a.id LIMIT 50
            """,after);
    }
    public long create(Connection c,long exam,long student,int sequence,LocalDateTime now,LocalDateTime deadline,Map<String,Object> grant)throws SQLException{
        String scope=grant==null?null:(String)grant.get("scope");
        Long grantId=grant==null || grant.get("grant_id")==null?null:num(grant,"grant_id");
        return insert(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,grant_scope,grant_id) VALUES(?,?,?,?,?,?,?)",
                exam,student,sequence,now,deadline,scope,grantId);
    }
    private static final java.security.SecureRandom RANDOM=new java.security.SecureRandom();
    public void snapshot(Connection c,long attempt,long exam,boolean shuffleQuestions,boolean shuffleOptions)throws SQLException{
        var items=rows(c,"""
            SELECT x.id,x.fixed_order,x.points,x.question_version_id,v.question_id,e.selection_mode,e.question_count,q.question_type,b.subject_id=e.subject_id same_subject,
            EXISTS(SELECT 1 FROM question_attachments f WHERE f.question_version_id=v.id
                AND (f.option_id IS NOT NULL OR f.storage_key NOT LIKE 'question-media/%')) attachment
            FROM exam_questions x JOIN exams e ON e.id=x.exam_id JOIN question_versions v ON v.id=x.question_version_id
            JOIN questions q ON q.id=v.question_id JOIN question_banks b ON b.id=q.bank_id WHERE x.exam_id=? ORDER BY x.fixed_order
            """,exam);
        if(!items.isEmpty() && "RANDOM_PER_ATTEMPT".equals(items.getFirst().get("selection_mode"))){
            int count=Math.toIntExact(num(items.getFirst(),"question_count"));
            var ids=new HashSet<Object>();var weight=(BigDecimal)items.getFirst().get("points");
            if(count<1 || count>items.size())throw new IllegalStateException("Số câu rút không hợp lệ.");
            for(var item:items){
                if(!ids.add(item.get("question_id")) || weight.compareTo((BigDecimal)item.get("points"))!=0)
                    throw new IllegalStateException("Tập nguồn không hợp lệ.");
            }
            Collections.shuffle(items,RANDOM);
            items=items.subList(0,count);
            if(!shuffleQuestions)items.sort(Comparator.comparingLong(row->num(row,"fixed_order")));
        }else if(shuffleQuestions)Collections.shuffle(items,RANDOM);
        int order=0;BigDecimal total=BigDecimal.ZERO;
        if(items.isEmpty())throw new IllegalStateException("Tổng điểm đề chưa hợp lệ.");
        var versionIds=items.stream().map(i->i.get("question_version_id")).distinct().toList();
        var optionsByVersion=new HashMap<Long,List<Map<String,Object>>>();
        String inPlaceholders=String.join(",",Collections.nCopies(versionIds.size(),"?"));
        for(var opt:rows(c,"SELECT question_version_id,id,CAST(is_correct AS UNSIGNED) correct FROM question_version_options WHERE question_version_id IN ("+inPlaceholders+") ORDER BY question_version_id,display_order",versionIds.toArray())){
            optionsByVersion.computeIfAbsent(num(opt,"question_version_id"),k->new ArrayList<>()).add(opt);
        }
        var preparedOptions=new ArrayList<List<Map<String,Object>>>(items.size());
        for(var item:items){
            if(num(item,"same_subject")!=1 || num(item,"attachment")!=0)throw new IllegalStateException("Nội dung đề chưa đủ điều kiện.");
            var options=new ArrayList<>(optionsByVersion.getOrDefault(num(item,"question_version_id"),List.of()));
            long correct=options.stream().filter(o->num(o,"correct")==1).count();
            if(options.size()<2 || options.size()>32768 || correct==0 || ("SINGLE_CHOICE".equals(item.get("question_type")) && correct!=1))throw new IllegalStateException("Cấu hình phương án chưa hợp lệ.");
            if(shuffleOptions)Collections.shuffle(options,RANDOM);
            preparedOptions.add(options);
            total=total.add((BigDecimal)item.get("points"));
        }
        if(total.signum()<=0 || total.compareTo(new BigDecimal("9999999.99"))>0)throw new IllegalStateException("Tổng điểm đề chưa hợp lệ.");
        // Single multi-row INSERT for attempt_questions + single multi-row INSERT for attempt_option_orders
        var aqSql=new StringBuilder("INSERT INTO attempt_questions(attempt_id,exam_question_id,display_order,points_snapshot) VALUES ");
        for(int i=0;i<items.size();i++){if(i>0)aqSql.append(',');aqSql.append("(?,?,?,?)");}
        long[] aqIds=new long[items.size()];
        try(var ps=c.prepareStatement(aqSql.toString(),Statement.RETURN_GENERATED_KEYS)){
            int p=1;
            for(var item:items){
                ps.setLong(p++,attempt);ps.setObject(p++,item.get("id"));ps.setInt(p++,++order);ps.setObject(p++,item.get("points"));
            }
            ps.executeUpdate();
            try(var keys=ps.getGeneratedKeys()){
                for(int i=0;i<items.size();i++){
                    if(!keys.next())throw new SQLException("Missing generated attempt_question key");
                    aqIds[i]=keys.getLong(1);
                }
            }
        }
        int totalOptRows=preparedOptions.stream().mapToInt(List::size).sum();
        if(totalOptRows>0){
            var optSql=new StringBuilder("INSERT INTO attempt_option_orders(attempt_question_id,option_id,display_order) VALUES ");
            for(int i=0;i<totalOptRows;i++){if(i>0)optSql.append(',');optSql.append("(?,?,?)");}
            try(var ps=c.prepareStatement(optSql.toString())){
                int p=1;
                for(int i=0;i<items.size();i++){
                    int optionOrder=0;
                    for(var opt:preparedOptions.get(i)){
                        ps.setLong(p++,aqIds[i]);ps.setObject(p++,opt.get("id"));ps.setInt(p++,optionOrder++);
                    }
                }
                ps.executeUpdate();
            }
        }
    }
    private static final String ITEMS="""
        FROM attempt_questions aq JOIN exam_attempts a ON a.id=aq.attempt_id
        JOIN exam_questions x ON x.id=aq.exam_question_id AND x.exam_id=a.exam_id
        JOIN question_versions v ON v.id=x.question_version_id JOIN questions q ON q.id=v.question_id
        """;
    public List<Map<String,Object>> questions(Connection c,long attempt)throws SQLException{
        return rows(c,"SELECT aq.id,aq.display_order,aq.points_snapshot,v.content,q.question_type,"+
            "(SELECT MAX(id) FROM question_attachments WHERE question_version_id=v.id AND option_id IS NULL AND storage_key LIKE 'question-media/%' AND media_type LIKE 'image/%') image_id,"+
            "(SELECT MAX(id) FROM question_attachments WHERE question_version_id=v.id AND option_id IS NULL AND storage_key LIKE 'question-media/%' AND media_type LIKE 'audio/%') audio_id,"+
            "COALESCE(ans.revision,0) revision "+
            ITEMS+" LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id WHERE aq.attempt_id=? ORDER BY aq.display_order",attempt);
    }
    public Map<String,Object> questionMedia(Connection c,long attempt,long attachment)throws SQLException{
        return one(c,"""
            SELECT m.storage_key,m.media_type,m.size_bytes,
            (m.id=(SELECT MAX(current_media.id) FROM question_attachments current_media
              WHERE current_media.question_version_id=x.question_version_id AND current_media.option_id IS NULL
                AND current_media.storage_key LIKE 'question-media/%' AND current_media.media_type LIKE 'audio/%')) current_audio
            FROM attempt_questions aq JOIN exam_attempts a ON a.id=aq.attempt_id
            JOIN exam_questions x ON x.id=aq.exam_question_id AND x.exam_id=a.exam_id
            JOIN question_attachments m ON m.question_version_id=x.question_version_id
            WHERE aq.attempt_id=? AND m.id=? AND m.option_id IS NULL AND m.storage_key LIKE 'question-media/%'
            """,attempt,attachment);
    }
    public Map<String,Object> question(Connection c,long attempt,long questionId)throws SQLException{
        return one(c,"SELECT aq.id,aq.display_order,aq.points_snapshot,q.question_type,"+
            "COALESCE(ans.revision,0) revision "+
            ITEMS+" LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id WHERE aq.attempt_id=? AND aq.id=?",attempt,questionId);
    }
    public List<Map<String,Object>> options(Connection c,long attempt,long question)throws SQLException{
        return rows(c,"SELECT o.id,o.option_content,CAST(ch.option_id IS NOT NULL AS UNSIGNED) selected "+ITEMS+
            " JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id JOIN question_version_options o ON o.id=ord.option_id AND o.question_version_id=v.id LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id LEFT JOIN attempt_answer_choices ch ON ch.answer_id=ans.id AND ch.option_id=o.id WHERE aq.attempt_id=? AND aq.id=? ORDER BY ord.display_order",attempt,question);
    }
    public Map<Long,List<Map<String,Object>>> allOptions(Connection c,long attempt)throws SQLException{
        var grouped=new HashMap<Long,List<Map<String,Object>>>();
        for(var row:rows(c,"""
            SELECT STRAIGHT_JOIN aq.id attempt_question_id,o.id,o.option_content,CAST(ch.option_id IS NOT NULL AS UNSIGNED) selected
            FROM attempt_questions aq
            JOIN exam_attempts a ON a.id=aq.attempt_id
            JOIN exam_questions x ON x.id=aq.exam_question_id AND x.exam_id=a.exam_id
            JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id
            JOIN question_version_options o ON o.id=ord.option_id AND o.question_version_id=x.question_version_id
            LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id
            LEFT JOIN attempt_answer_choices ch ON ch.answer_id=ans.id AND ch.option_id=o.id
            WHERE aq.attempt_id=? ORDER BY aq.display_order,ord.display_order
            """,attempt)){
            grouped.computeIfAbsent(num(row,"attempt_question_id"),k->new ArrayList<>()).add(row);
        }
        return grouped;
    }
    public void advance(Connection c,long attempt,long position)throws SQLException{
        // The caller holds the attempt row lock. A stale request cannot move the cursor.
        if(rows(c,"SELECT id FROM attempt_questions WHERE attempt_id=? AND display_order=?",attempt,position+1).isEmpty())
            throw new IllegalStateException("Đây là câu cuối.");
        update(c,"UPDATE exam_attempts SET current_position=current_position+1 WHERE id=? AND current_position=?",attempt,position);
    }
    public long save(Connection c,long attempt,long question,Set<Long> choices,LocalDateTime now)throws SQLException{
        update(c,"""
            INSERT INTO attempt_answers(attempt_question_id,last_saved_at,revision) VALUES(?,?,1) AS incoming
            ON DUPLICATE KEY UPDATE last_saved_at=incoming.last_saved_at,revision=attempt_answers.revision+1
            """,question,now);
        var ans=one(c,"SELECT id,revision FROM attempt_answers WHERE attempt_question_id=?",question);
        long answer=num(ans,"id"), nextRevision=num(ans,"revision");
        update(c,"DELETE FROM attempt_answer_choices WHERE answer_id=?",answer);
        if(!choices.isEmpty()){
            var sql=new StringBuilder("INSERT INTO attempt_answer_choices(answer_id,option_id,selected_at) VALUES ");
            Object[] params=new Object[choices.size()*3];
            int p=0;
            for(long choice:choices){
                if(p>0)sql.append(',');
                sql.append("(?,?,?)");
                params[p++]=answer;
                params[p++]=choice;
                params[p++]=now;
            }
            update(c,sql.toString(),params);
        }
        update(c,"UPDATE exam_attempts SET last_saved_at=? WHERE id=?",now,attempt);
        return nextRevision;
    }
    public void grade(Connection c,Map<String,Object> attempt,LocalDateTime now,boolean timedOut)throws SQLException{
        grade(c,attempt,now,timedOut?"AUTO_SUBMITTED":"SUBMITTED",timedOut?"TIMEOUT":"STUDENT_SUBMIT",null,BigDecimal.ZERO);
    }
    public void grade(Connection c,Map<String,Object> attempt,LocalDateTime now,String status,String reason,Long warning,BigDecimal penalty)throws SQLException{
        long id=num(attempt,"id");
        if(!"ALL_OR_NOTHING".equals(attempt.get("grading_policy")))throw new IllegalStateException("Chưa có quy tắc chấm cho lượt này.");
        var items=rows(c,"""
            SELECT aq.id,aq.points_snapshot,q.question_type,
            (SELECT COUNT(*) FROM question_version_options o WHERE o.question_version_id=v.id) option_count,
            (SELECT COUNT(*) FROM question_version_options o WHERE o.question_version_id=v.id AND o.is_correct=1) key_count,
            (SELECT COUNT(*) FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id
             WHERE ord.attempt_question_id=aq.id AND o.question_version_id=v.id) snapshot_count,
            CAST(NOT EXISTS(SELECT 1 FROM question_version_options o LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id
                 LEFT JOIN attempt_answer_choices ch ON ch.answer_id=ans.id AND ch.option_id=o.id
                 WHERE o.question_version_id=v.id AND o.is_correct<>(ch.option_id IS NOT NULL)) AS UNSIGNED) correct
            """+ITEMS+" WHERE aq.attempt_id=?",id);
        BigDecimal max=BigDecimal.ZERO,total=BigDecimal.ZERO;
        if(!items.isEmpty()){
            var ansSql=new StringBuilder("INSERT INTO attempt_answers(attempt_question_id,last_saved_at,graded_at,is_correct,awarded_points) VALUES ");
            var awards=new ArrayList<Object[]>(items.size());
            for(int i=0;i<items.size();i++){
                var item=items.get(i);
                long keys=num(item,"key_count"),count=num(item,"option_count");
                if(count<2 || num(item,"snapshot_count")!=count || keys==0 || ("SINGLE_CHOICE".equals(item.get("question_type")) && keys!=1))
                    throw new IllegalStateException("Phiên bản câu hỏi không đủ điều kiện chấm.");
                boolean correct=num(item,"correct")==1;
                var points=(BigDecimal)item.get("points_snapshot");var award=correct?points:BigDecimal.ZERO;
                max=max.add(points);total=total.add(award);
                if(i>0)ansSql.append(',');
                ansSql.append("(?,?,?,?,?)");
                awards.add(new Object[]{item.get("id"),now,now,correct,award});
            }
            ansSql.append(" AS new_ans ON DUPLICATE KEY UPDATE graded_at=new_ans.graded_at,is_correct=new_ans.is_correct,awarded_points=new_ans.awarded_points");
            try(var ps=c.prepareStatement(ansSql.toString())){
                int p=1;
                for(var row:awards){
                    for(var val:row)ps.setObject(p++,val);
                }
                ps.executeUpdate();
            }
        }
        if(max.signum()<=0)throw new IllegalStateException("Lượt thi thiếu điểm tối đa.");
        var raw=total;
        total=raw.subtract(penalty).max(BigDecimal.ZERO);
        var percent=total.movePointRight(2).divide(max,2,java.math.RoundingMode.HALF_UP);
        try(var result=c.prepareStatement("UPDATE exam_attempts SET raw_score=?,penalty_score=?,trigger_warning_id=?,status=?,submit_reason=?,submitted_at=?,graded_at=?,total_score=?,max_score=?,percentage=?,passed=? WHERE id=? AND status='IN_PROGRESS'")){
            Object[] values={raw,penalty,warning,status,reason,now,now,total,max,percent,percent.compareTo((BigDecimal)attempt.get("pass_percentage"))>=0,id};
            for(int i=0;i<values.length;i++)result.setObject(i+1,values[i]);
            if(result.executeUpdate()!=1)throw new IllegalStateException("Trạng thái lượt thi đã thay đổi.");
        }
    }
    public List<Map<String,Object>> history(Connection c,String role,long actor)throws SQLException{
        return history(c,role,List.of(actor),"scored","scored.id DESC");
    }

    public StudentExamList studentHistory(Connection c,long actor,StudentExamList.Query query)throws SQLException{
        String ownAttempts=" FROM exam_attempts a JOIN exams e ON e.id=a.exam_id WHERE a.student_id=?";
        String statusFilter=query.status().isEmpty()?"":" AND a.status=?";
        List<Object> args=new ArrayList<>();
        args.add(actor);
        if(!statusFilter.isEmpty())args.add(query.status());
        var suggestions=rows(c,"SELECT DISTINCT e.title"+ownAttempts+statusFilter+" ORDER BY e.title",args.toArray())
            .stream().map(row -> (String)row.get("title")).toList();
        String search=" AND LOCATE(?,title)>0";
        args.add(query.term());
        long total=num(one(c,"SELECT COUNT(*) total"+ownAttempts+statusFilter+search,args.toArray()),"total");
        long page=query.pageFor(total);
        if(total==0)return new StudentExamList(query,List.of(),suggestions,total,page);

        String order="COALESCE(submitted_at,started_at) DESC, id DESC";
        String selected="(SELECT * FROM scored a WHERE 1=1"+statusFilter+search
            +" ORDER BY "+order+" LIMIT ? OFFSET ?) scored";
        args.add(StudentExamList.PAGE_SIZE);
        args.add((page-1)*StudentExamList.PAGE_SIZE);
        // Apply the view filters after ranking the student's full attempt history.
        var pageRows=history(c,"STUDENT",args,selected,"COALESCE(scored.submitted_at,scored.started_at) DESC, scored.id DESC");
        return new StudentExamList(query,pageRows,suggestions,total,page);
    }

    private List<Map<String,Object>> history(Connection c,String role,List<?> args,String source,String order)throws SQLException{
        String release=role.equals("STUDENT")?"""
            (e.result_release_mode='IMMEDIATE' OR (e.result_release_mode='AFTER_CLOSE'
             AND NOT EXISTS(SELECT 1 FROM exam_student_assignments p WHERE p.exam_id=e.id AND p.student_id=a.student_id AND p.closes_at>UTC_TIMESTAMP(3))
             AND NOT EXISTS(SELECT 1 FROM exam_course_assignments p JOIN course_enrollments n ON n.offering_id=p.offering_id WHERE p.exam_id=e.id AND n.student_id=a.student_id AND n.status='ENROLLED' AND p.closes_at>UTC_TIMESTAMP(3))
             AND NOT EXISTS(SELECT 1 FROM exam_public_assignments p WHERE p.exam_id=e.id AND p.closes_at>UTC_TIMESTAMP(3))
             AND NOT EXISTS(SELECT 1 FROM exam_class_assignments p JOIN class_students cs ON cs.class_id=p.class_id JOIN classes cl ON cl.id=p.class_id WHERE p.exam_id=e.id AND cs.student_id=a.student_id AND cs.status='ACTIVE' AND cl.status='ACTIVE' AND p.closes_at>UTC_TIMESTAMP(3))
             AND NOT EXISTS(SELECT 1 FROM exam_attempts t WHERE t.exam_id=e.id AND t.student_id=a.student_id AND t.status='IN_PROGRESS')))
            """:"TRUE";
        // V1–V7 have no separate administrative assignment for reviewing an attempt.
        // Exam ownership is a verifiable duty even for an account with several roles.
        String scope=switch(role){case "ADMIN","TEACHER"->"e.created_by=?";case "STUDENT"->"a.student_id=?";default->throw new SecurityException();};
        String sql="""
            WITH scored AS (SELECT COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.review' RETURNING UNSIGNED),0) allow_review,a.id,a.exam_id,a.student_id,a.attempt_no,a.status,a.deadline_at,a.started_at,a.submitted_at,e.title,a.total_score,a.max_score,a.percentage,a.passed,
            (a.graded_at IS NOT NULL AND a.status IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED')) eligible,
            """+release+"""
             visible,ROW_NUMBER() OVER(PARTITION BY e.id,a.student_id ORDER BY (a.graded_at IS NOT NULL AND a.status IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED')) DESC,
             CASE WHEN e.attempt_score_policy='HIGHEST' THEN a.total_score END DESC,
             CASE WHEN e.attempt_score_policy='LATEST' THEN a.attempt_no END DESC,a.attempt_no) ranking
             FROM exam_attempts a JOIN exams e ON e.id=a.exam_id WHERE
            """+scope+"""
            ) SELECT IF(eligible,allow_review,0) allow_review,scored.id,scored.exam_id,student_id,attempt_no,scored.status,deadline_at,started_at,submitted_at,title,
            u.full_name,u.user_code,u.email,
            (SELECT GROUP_CONCAT(CONCAT(k.class_code,' · ',k.class_name) ORDER BY k.class_code SEPARATOR ', ')
             FROM class_students cs JOIN classes k ON k.id=cs.class_id
             WHERE cs.student_id=scored.student_id AND cs.status='ACTIVE') AS current_classes,
            IF(visible AND eligible,total_score,NULL) score,
            IF(visible AND eligible,max_score,NULL) maximum,IF(visible AND eligible,percentage,NULL) percentage,
            IF(visible AND eligible,passed,NULL) passed,IF(visible AND eligible AND ranking=1,1,0) chosen FROM
            """+source+" JOIN users u ON u.id=scored.student_id ORDER BY "+order;
        return rows(c,sql,args.toArray());
    }
}
