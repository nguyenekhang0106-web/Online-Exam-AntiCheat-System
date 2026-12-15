package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;
import java.math.BigDecimal;

public final class ExamDao extends QuestionCatalogDao {
    private static final String STAMP = "e.version_stamp";
    public List<Map<String,Object>> list(Connection c, Long owner, String term, String status, String sort, int page) throws SQLException {
        String order = switch(sort) {case "title" -> "e.title,e.id"; case "latest" -> "e.created_at DESC,e.id DESC"; case "oldest" -> "e.created_at,e.id"; default -> throw new IllegalArgumentException();};
        return rows(c,"SELECT e.id,e.title,e.status,e.max_attempts,s.subject_name FROM exams e JOIN subjects s ON s.id=e.subject_id WHERE (? IS NULL OR e.created_by=?) AND LOCATE(?,e.title)>0 AND (?='' OR e.status=?) ORDER BY "+order+" LIMIT 21 OFFSET ?",owner,owner,term,status,status,(page-1L)*20);
    }
    public List<String> titles(Connection c,Long owner,String status)throws SQLException{
        return rows(c,"SELECT DISTINCT title FROM exams WHERE (? IS NULL OR created_by=?) AND (?='' OR status=?) ORDER BY title",owner,owner,status,status)
                .stream().map(row->(String)row.get("title")).toList();
    }
    public Map<String,Object> exam(Connection c,long id,boolean lock) throws SQLException {
        // Acquire the shared editing lock before reading the latest committed audit stamp.
        if(lock)one(c,"SELECT id FROM exams WHERE id=? FOR UPDATE",id);
        String projection="JSON_VALUE(e.policy_snapshot_json,'$.webcam.live') live,JSON_VALUE(e.policy_snapshot_json,'$.webcam.photo') photo,JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_face') no_face,JSON_VALUE(e.policy_snapshot_json,'$.webcam.no_seconds') no_seconds,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_faces') many_faces,JSON_VALUE(e.policy_snapshot_json,'$.webcam.many_seconds') many_seconds,JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') webcam_mode,e.policy_snapshot_json->>'$.warn_on_focus_loss' warn_on_focus_loss,e.policy_snapshot_json->>'$.require_fullscreen' require_fullscreen,e.policy_snapshot_json->>'$.detect_paste' detect_paste,e.policy_snapshot_json->>'$.max_tab_switches' max_tab_switches,e.policy_snapshot_json->>'$.max_fullscreen_exits' max_fullscreen_exits,JSON_VALUE(e.policy_snapshot_json,'$.policy_name') policy_name,";
        return one(c,"SELECT e.*,(SELECT published_at FROM exam_answer_publications WHERE exam_id=e.id) released_at,"+projection+vn.edu.onlineexam.model.ExamExperience.PROJECTION+vn.edu.onlineexam.model.WarningRule.projection()+"COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3) reload_warning_at,e.policy_snapshot_json->>'$.enforcement.enabled' enforced,e.policy_snapshot_json->>'$.enforcement.warning_limit' warn_limit,e.policy_snapshot_json->>'$.enforcement.penalty_points' penalty,s.subject_name,"+STAMP+" AS stamp FROM exams e JOIN subjects s ON s.id=e.subject_id WHERE e.id=?",id);
    }
    public long bumpStamp(Connection c,long exam) throws SQLException {
        update(c,"UPDATE exams SET version_stamp=version_stamp+1 WHERE id=?",exam);
        return ((Number)one(c,"SELECT version_stamp FROM exams WHERE id=?",exam).get("version_stamp")).longValue();
    }
    public long audit(Connection c,long actor,long exam,String action) throws SQLException {
        return insert(c,"INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code) VALUES(?,'exams',?,?)",actor,exam,action);
    }
    public boolean used(Connection c,long exam) throws SQLException {
        return exists(c,"SELECT 1 FROM exam_course_assignments WHERE exam_id=? UNION ALL SELECT 1 FROM exam_student_assignments WHERE exam_id=? UNION ALL SELECT 1 FROM exam_public_assignments WHERE exam_id=? UNION ALL SELECT 1 FROM exam_class_assignments WHERE exam_id=? UNION ALL SELECT 1 FROM exam_attempts WHERE exam_id=? LIMIT 1",exam,exam,exam,exam,exam);
    }
    public long create(Connection c,long subject,long owner,String title,int duration,int attempts,BigDecimal pass) throws SQLException {
        return insert(c,"INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage) VALUES(?,?,?,?,?,?)",subject,owner,title,duration,attempts,pass);
    }
    public void edit(Connection c,long exam,String title,int duration,int attempts,BigDecimal pass) throws SQLException {
        update(c,"UPDATE exams SET title=?,duration_minutes=?,max_attempts=?,pass_percentage=? WHERE id=?",title,duration,attempts,pass,exam);
    }
    public void enforcement(Connection c,long exam,boolean enabled,Integer limit,BigDecimal penalty)throws SQLException{
        update(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(COALESCE(policy_snapshot_json,JSON_OBJECT()),'$.enforcement',JSON_OBJECT('version',1,'enabled',?,'warning_limit',?,'penalty_points',?)) WHERE id=?",enabled?1:0,limit,penalty,exam);
    }
    public boolean supportsWarnings(Connection c,long exam)throws SQLException{
        return exists(c,"""
            SELECT e.id FROM exams e LEFT JOIN proctoring_policies p ON p.id=e.policy_id WHERE e.id=? AND (
                (p.warn_on_focus_loss=1 AND p.max_tab_switches>=0) OR (p.require_fullscreen=1 AND p.max_fullscreen_exits>=0)
                OR 'OFFICIAL' IN (e.policy_snapshot_json->>'$.warning_modes.WINDOW_BLUR',
                    e.policy_snapshot_json->>'$.warning_modes.COPY_ATTEMPT',e.policy_snapshot_json->>'$.warning_modes.CUT_ATTEMPT',
                    e.policy_snapshot_json->>'$.warning_modes.PASTE_ATTEMPT',e.policy_snapshot_json->>'$.warning_modes.KEYBOARD_SHORTCUT',
                    e.policy_snapshot_json->>'$.warning_modes.PAGE_RELOAD',e.policy_snapshot_json->>'$.warning_modes.CONCURRENT_TAB_DETECTED',
                    e.policy_snapshot_json->>'$.warning_modes.CONCURRENT_SESSION_DETECTED')
                OR (e.policy_snapshot_json->>'$.webcam.mode' IN ('OPTIONAL','REQUIRED') AND
                    'OFFICIAL' IN (e.policy_snapshot_json->>'$.warning_modes.NO_FACE',e.policy_snapshot_json->>'$.warning_modes.MULTIPLE_FACES'))
            )
            """,exam);
    }
    public void warningModes(Connection c,long exam,Map<vn.edu.onlineexam.model.WarningRule,vn.edu.onlineexam.model.WarningRule.Mode> modes)throws SQLException{
        var json=new StringJoiner(",","{","}");
        modes.forEach((rule,mode)->json.add("\""+rule.name()+"\":\""+mode.name()+"\""));
        update(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(COALESCE(policy_snapshot_json,JSON_OBJECT()),'$.warning_modes',JSON_MERGE_PATCH(CASE WHEN JSON_TYPE(policy_snapshot_json->'$.warning_modes')='OBJECT' THEN policy_snapshot_json->'$.warning_modes' ELSE JSON_OBJECT() END,CAST(? AS JSON))) WHERE id=?",json.toString(),exam);
    }
    public void reloadWarningAt(Connection c,long exam,int count)throws SQLException {
        update(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(COALESCE(policy_snapshot_json,JSON_OBJECT()),'$.reload_warning_at',?) WHERE id=?",count,exam);
    }
    public void webcam(Connection c,long exam,String mode,boolean noFace,int noSeconds,boolean many,int manySeconds,boolean photo,boolean live) throws SQLException {
        update(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(COALESCE(policy_snapshot_json,JSON_OBJECT()),'$.webcam',JSON_OBJECT('version',2,'mode',?,'no_face',?,'no_seconds',?,'many_faces',?,'many_seconds',?,'photo',?,'live',?)) WHERE id=?",mode,noFace?1:0,noSeconds,many?1:0,manySeconds,photo?1:0,live?1:0,exam);
    }
    public void transition(Connection c,long exam,String state) throws SQLException {
        if ("PUBLISHED".equals(state)) {
            // Preserve both exam configuration and the complete optional monitoring policy at publication.
            update(c,"""
                UPDATE exams e LEFT JOIN proctoring_policies p ON p.id=e.policy_id SET e.status='PUBLISHED',e.published_at=UTC_TIMESTAMP(3),
                e.policy_snapshot_json=JSON_OBJECT('webcam',COALESCE(e.policy_snapshot_json->'$.webcam',JSON_OBJECT('version',1,'mode','OFF')),'enforcement',COALESCE(e.policy_snapshot_json->'$.enforcement',JSON_OBJECT('version',1,'enabled',0)),
                'warning_modes',e.policy_snapshot_json->'$.warning_modes','extended_warning_version',1,
                'experience',COALESCE(e.policy_snapshot_json->'$.experience',JSON_OBJECT()),
                'reload_warning_at',COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.reload_warning_at' RETURNING UNSIGNED),3),
                'duration_minutes',e.duration_minutes,'max_attempts',e.max_attempts,'pass_percentage',e.pass_percentage,
                'grading_policy',e.grading_policy,'attempt_score_policy',e.attempt_score_policy,'result_release_mode',e.result_release_mode,
                'answer_release_mode',e.answer_release_mode,'shuffle_questions',e.shuffle_questions,'shuffle_options',e.shuffle_options,
                'policy_id',p.id,'policy_name',p.policy_name,'require_fullscreen',p.require_fullscreen,'warn_on_focus_loss',p.warn_on_focus_loss,
                'detect_paste',p.detect_paste,'max_tab_switches',p.max_tab_switches,'max_fullscreen_exits',p.max_fullscreen_exits,
                'max_parallel_sessions',p.max_parallel_sessions,'require_camera',p.require_camera) WHERE e.id=?
                """,exam);
        } else update(c,"UPDATE exams SET status=? WHERE id=?",state,exam);
    }
    public void selection(Connection c,long id,String mode,Integer count)throws SQLException{
        update(c,"UPDATE exams SET selection_mode=?,question_count=? WHERE id=?",mode,count,id);
    }
    public void options(Connection c,long id,String instructions,boolean shuffleQuestions,boolean shuffleOptions,
                        String scorePolicy,String resultRelease,String answerRelease)throws SQLException{
        update(c,"UPDATE exams SET instructions=NULLIF(?,''),shuffle_questions=?,shuffle_options=?,attempt_score_policy=?,result_release_mode=?,answer_release_mode=? WHERE id=?",
                instructions,shuffleQuestions,shuffleOptions,scorePolicy,resultRelease,answerRelease,id);
    }
    public List<Map<String,Object>> policies(Connection c,long owner)throws SQLException{
        return rows(c,"SELECT id,policy_name,warn_on_focus_loss,require_fullscreen,detect_paste,max_tab_switches,max_fullscreen_exits FROM proctoring_policies WHERE created_by=? ORDER BY policy_name,id",owner);
    }
    public long copyPolicy(Connection c,Long base,long owner,String name,boolean focus,int tabs,
                           boolean fullscreen,int exits,boolean paste)throws SQLException{
        var source=base==null?Map.of("max_parallel_sessions",1,"require_camera",false):
                one(c,"SELECT max_parallel_sessions,require_camera FROM proctoring_policies WHERE id=? AND created_by=? FOR UPDATE",base,owner);
        return insert(c,"""
            INSERT INTO proctoring_policies(policy_name,created_by,warn_on_focus_loss,max_tab_switches,
                require_fullscreen,max_fullscreen_exits,detect_paste,max_parallel_sessions,require_camera)
            VALUES(?,?,?,?,?,?,?,?,?)
            """,name,owner,focus,tabs,fullscreen,exits,paste,source.get("max_parallel_sessions"),source.get("require_camera"));
    }
    public void policy(Connection c,long exam,long owner,Long policy)throws SQLException{
        if(policy!=null)one(c,"SELECT id FROM proctoring_policies WHERE id=? AND created_by=? FOR UPDATE",policy,owner);
        update(c,"UPDATE exams SET policy_id=? WHERE id=?",policy,exam);
    }
    public void experience(Connection c,long exam,vn.edu.onlineexam.model.ExamExperience options)throws SQLException{
        update(c,"""
            UPDATE exams SET policy_snapshot_json=JSON_SET(COALESCE(policy_snapshot_json,JSON_OBJECT()),
            '$.experience',JSON_OBJECT('page_size',?,'keep_audio_groups',?,'listen_limit',?,
            'pause_allowed',?,'seek_allowed',?,'speed_allowed',?,'sequential',?,'review',?,'explanations',?)) WHERE id=?
            """,options.pageSize(),options.keepAudioGroups()?1:0,options.listenLimit(),
            options.pauseAllowed()?1:0,options.seekAllowed()?1:0,options.speedAllowed()?1:0,options.sequential()?1:0,options.review()?1:0,options.explanations()?1:0,exam);
    }
    public String transitionBlockReason(Connection c,long exam,boolean closing) throws SQLException {
        String stillRunning=closing?" AND deadline_at>UTC_TIMESTAMP(3)":"";
        if(exists(c,"SELECT 1 FROM exam_attempts WHERE exam_id=? AND status='IN_PROGRESS'"+stillRunning+" LIMIT 1",exam))
            return "Đề còn lượt thi đang làm. Hãy kiểm tra lại sau khi các lượt thi kết thúc.";
        if(closing)return null;
        return exists(c,"""
            SELECT 1 FROM exam_course_assignments WHERE exam_id=? AND UTC_TIMESTAMP(3)>=opens_at AND UTC_TIMESTAMP(3)<closes_at
            UNION ALL SELECT 1 FROM exam_public_assignments WHERE exam_id=? AND UTC_TIMESTAMP(3)>=opens_at AND UTC_TIMESTAMP(3)<closes_at
            UNION ALL SELECT 1 FROM exam_class_assignments WHERE exam_id=? AND UTC_TIMESTAMP(3)>=opens_at AND UTC_TIMESTAMP(3)<closes_at
            UNION ALL SELECT 1 FROM exam_student_assignments WHERE exam_id=? AND UTC_TIMESTAMP(3)>=opens_at AND UTC_TIMESTAMP(3)<closes_at LIMIT 1
            """,exam,exam,exam,exam) ? "Đề có lịch thi đang mở. Hãy xem giờ đóng (UTC) trong mục Phân công thi và kiểm tra lại sau khi lịch kết thúc." : null;
    }
}
