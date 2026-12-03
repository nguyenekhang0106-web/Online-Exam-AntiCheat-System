package vn.edu.onlineexam.dao;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

public final class ExamAssignmentDao extends QuestionCatalogDao {
    public enum Scope {
        COURSE("exam_course_assignments","offering_id"), STUDENT("exam_student_assignments","student_id"),
        CLASS("exam_class_assignments","class_id"), PUBLIC("exam_public_assignments","exam_id");
        final String table,column;
        Scope(String table,String column){this.table=table;this.column=column;}
    }
    private static final String ENROLLED = """
        FROM course_enrollments n JOIN course_offerings o ON o.id=n.offering_id JOIN users u ON u.id=n.student_id
        WHERE n.status='ENROLLED' AND o.status='ACTIVE' AND u.status='ACTIVE'
        AND EXISTS(SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=u.id AND r.role_code='STUDENT')
        """;
    public List<Map<String,Object>> targets(Connection c,long subject,long teacher,Scope scope) throws SQLException {
        if(scope==Scope.CLASS)return rows(c,"SELECT id,CONCAT(class_code,' · ',class_name) label FROM classes WHERE status='ACTIVE' ORDER BY class_code");
        if(scope==Scope.COURSE)return rows(c,"SELECT co.id,CONCAT(cl.class_name,' · ',co.academic_year,' · ',co.semester,' (#',co.id,')') label FROM course_offerings co JOIN classes cl ON cl.id=co.class_id WHERE co.subject_id=? AND co.teacher_id=? AND co.status='ACTIVE' AND EXISTS(SELECT 1 "+ENROLLED+" AND n.offering_id=co.id) ORDER BY label",subject,teacher);
        return rows(c,"SELECT DISTINCT u.id,u.full_name label "+ENROLLED+" AND o.subject_id=? AND o.teacher_id=? ORDER BY label",subject,teacher);
    }
    public void validateTarget(Connection c,long subject,long teacher,Scope scope,long target) throws SQLException {
        if(scope==Scope.PUBLIC)return;
        if(scope==Scope.CLASS){
            one(c,"SELECT id FROM classes WHERE id=? AND status='ACTIVE' FOR UPDATE",target);
            return;
        }
        one(c,"SELECT n.student_id "+ENROLLED+" AND o.subject_id=? AND o.teacher_id=? AND "+(scope==Scope.COURSE?"o.id":"u.id")+"=? LIMIT 1 FOR UPDATE",subject,teacher,target);
    }
    public List<Map<String,Object>> schedule(Connection c,Long exam,Long student) throws SQLException {
        String fields="SELECT e.id exam_id,e.title,a.id,a.opens_at,a.closes_at,a.max_attempts_override,e.max_attempts,"
            +"e.duration_minutes,JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') webcam_mode,"
            +"CASE WHEN UTC_TIMESTAMP(3)<a.opens_at THEN 'UPCOMING' WHEN UTC_TIMESTAMP(3)>=a.closes_at THEN 'ENDED' ELSE 'OPEN' END window_state,";
        String courses=fields+"'COURSE' scope,a.offering_id target FROM exam_course_assignments a JOIN exams e ON e.id=a.exam_id JOIN course_offerings o ON o.id=a.offering_id WHERE (? IS NULL OR e.id=?) AND (? IS NULL OR (e.status='PUBLISHED' AND o.status='ACTIVE' AND EXISTS(SELECT 1 FROM course_enrollments n WHERE n.offering_id=o.id AND n.student_id=? AND n.status='ENROLLED')))";
        String students=fields+"'STUDENT' scope,a.student_id target FROM exam_student_assignments a JOIN exams e ON e.id=a.exam_id WHERE (? IS NULL OR e.id=?) AND (? IS NULL OR (e.status='PUBLISHED' AND a.student_id=?))";
        String classes=fields+"'CLASS' scope,a.class_id target FROM exam_class_assignments a JOIN exams e ON e.id=a.exam_id JOIN classes cl ON cl.id=a.class_id WHERE (? IS NULL OR e.id=?) AND (? IS NULL OR (e.status='PUBLISHED' AND cl.status='ACTIVE' AND EXISTS(SELECT 1 FROM class_students cs WHERE cs.class_id=cl.id AND cs.student_id=? AND cs.status='ACTIVE')))";
        String publicExams=fields+"'PUBLIC' scope,e.id target FROM exam_public_assignments a JOIN exams e ON e.id=a.exam_id WHERE (? IS NULL OR e.id=?) AND (? IS NULL OR e.status='PUBLISHED')";
        return rows(c,String.join(" UNION ALL ",courses,students,classes,publicExams)+" ORDER BY opens_at,scope,id",
            exam,exam,student,student,exam,exam,student,student,exam,exam,student,student,exam,exam,student);
    }
    public List<Map<String,Object>> overlappingSchedules(Connection c,long exam,Scope scope,long target,
                                                         LocalDateTime opens,LocalDateTime closes)throws SQLException{
        String audience=switch(scope){
            case PUBLIC -> "";
            case STUDENT -> " AND u.id=?";
            case CLASS -> " AND EXISTS(SELECT 1 FROM class_students cs WHERE cs.student_id=u.id AND cs.class_id=? AND cs.status='ACTIVE')";
            case COURSE -> " AND EXISTS(SELECT 1 FROM course_enrollments n WHERE n.student_id=u.id AND n.offering_id=? AND n.status='ENROLLED')";
        };
        String sql="""
            WITH audience AS (
                SELECT u.id FROM users u WHERE u.status='ACTIVE'
                AND EXISTS(SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=u.id AND r.role_code='STUDENT')
            """+audience+"""
            ), overlapping_slots AS (
                SELECT a.id slot_id,a.exam_id,a.opens_at,a.closes_at,'PUBLIC' scope,'Tất cả sinh viên' target_label,
                       (SELECT COUNT(*) FROM audience) affected FROM exam_public_assignments a
                UNION ALL
                SELECT a.id,a.exam_id,a.opens_at,a.closes_at,'STUDENT',CONCAT_WS(' · ',u.user_code,u.full_name),1
                FROM exam_student_assignments a JOIN audience s ON s.id=a.student_id JOIN users u ON u.id=s.id
                UNION ALL
                SELECT a.id,a.exam_id,a.opens_at,a.closes_at,'CLASS',CONCAT_WS(' · ',cl.class_code,cl.class_name),
                       (SELECT COUNT(*) FROM class_students cs JOIN audience s ON s.id=cs.student_id
                        WHERE cs.class_id=cl.id AND cs.status='ACTIVE')
                FROM exam_class_assignments a JOIN classes cl ON cl.id=a.class_id AND cl.status='ACTIVE'
                UNION ALL
                SELECT a.id,a.exam_id,a.opens_at,a.closes_at,'COURSE',
                       CONCAT_WS(' · ',cl.class_code,cl.class_name,o.academic_year,CONCAT('Kỳ ',o.semester),CONCAT('#',o.id)),
                       (SELECT COUNT(*) FROM course_enrollments n JOIN audience s ON s.id=n.student_id
                        WHERE n.offering_id=o.id AND n.status='ENROLLED')
                FROM exam_course_assignments a JOIN course_offerings o ON o.id=a.offering_id AND o.status='ACTIVE'
                JOIN classes cl ON cl.id=o.class_id
            )
            SELECT w.*,e.title,e.duration_minutes,sub.subject_code,sub.subject_name,teacher.full_name teacher_name
            FROM overlapping_slots w JOIN exams e ON e.id=w.exam_id JOIN subjects sub ON sub.id=e.subject_id
            JOIN users teacher ON teacher.id=e.created_by
            WHERE e.status='PUBLISHED' AND e.id<>? AND w.opens_at<? AND w.closes_at>? AND w.affected>0
            ORDER BY w.opens_at,w.closes_at,e.id,w.scope,w.slot_id
            """;
        return scope==Scope.PUBLIC ? rows(c,sql,exam,closes,opens) : rows(c,sql,target,exam,closes,opens);
    }
    public void change(Connection c,long exam,long actor,Scope scope,long target,LocalDateTime start,LocalDateTime end,Integer attempts,String action) throws SQLException {
        if(exists(c,"SELECT 1 FROM exam_attempts WHERE exam_id=? LIMIT 1",exam))throw new IllegalStateException();
        String match=" WHERE exam_id=? AND "+scope.column+"=?";
        if(!action.equals("assign")){
            one(c,"SELECT id FROM "+scope.table+match+" FOR UPDATE",exam,target);
            if(exists(c,"SELECT 1 FROM "+scope.table+match+" AND opens_at<=UTC_TIMESTAMP(3)",exam,target))throw new IllegalStateException();
        }
        if(action.equals("cancel"))update(c,"DELETE FROM "+scope.table+match,exam,target);
        else if(action.equals("reschedule"))update(c,"UPDATE "+scope.table+" SET opens_at=?,closes_at=?,max_attempts_override=?"+match,start,end,attempts,exam,target);
        else if(scope==Scope.PUBLIC)insert(c,"INSERT INTO exam_public_assignments(exam_id,opens_at,closes_at,max_attempts_override,assigned_by) VALUES(?,?,?,?,?)",exam,start,end,attempts,actor);
        else insert(c,"INSERT INTO "+scope.table+"(exam_id,"+scope.column+",opens_at,closes_at,max_attempts_override,assigned_by) VALUES(?,?,?,?,?,?)",exam,target,start,end,attempts,actor);
    }
}
