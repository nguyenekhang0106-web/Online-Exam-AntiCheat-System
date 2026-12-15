package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;

public final class ReviewDao extends QuestionCatalogDao {
    public boolean published(Connection c,long exam)throws SQLException{
        return !rows(c,"SELECT exam_id FROM exam_answer_publications WHERE exam_id=?",exam).isEmpty();
    }
    public void publish(Connection c,long exam,long actor)throws SQLException{
        update(c,"INSERT INTO exam_answer_publications VALUES(?,?,UTC_TIMESTAMP(3))",exam,actor);
    }
    public void explain(Connection c,long exam,long version,String text)throws SQLException{
        var item=one(c,"SELECT id FROM exam_questions WHERE exam_id=? AND question_version_id=?",exam,version);
        update(c,"INSERT INTO exam_question_explanations VALUES(?,?) ON DUPLICATE KEY UPDATE explanation=?",
            item.get("id"),text,text);
    }
    public List<Map<String,Object>> shared(Connection c,long attempt,long exam)throws SQLException{
        return rows(c,"""
            SELECT DISTINCT e.id,e.max_attempts FROM attempt_questions aq
            JOIN exam_questions x ON x.id=aq.exam_question_id
            JOIN exam_questions other ON other.question_version_id=x.question_version_id
            JOIN exams e ON e.id=other.exam_id
            WHERE aq.attempt_id=? AND e.id<>? AND e.status='PUBLISHED' ORDER BY e.id
            """,attempt,exam);
    }
    // Deliberately omit all grading columns until the caller authorizes release.
    public Map<Long,List<Map<String,Object>>> choices(Connection c,long attempt,boolean keys,boolean explanations)throws SQLException{
        var result=new LinkedHashMap<Long,List<Map<String,Object>>>();
        String fields=keys?",o.is_correct+0 correct_key,ans.is_correct+0 graded,ans.awarded_points":"";
        if(keys && explanations)fields+=",COALESCE(extra.explanation,v.explanation) explanation";
        for(var row:rows(c,"SELECT aq.id qid,o.option_content,(ch.option_id IS NOT NULL)+0 selected"+fields+" "+"""
             FROM attempt_questions aq JOIN exam_questions eq ON eq.id=aq.exam_question_id
             JOIN question_versions v ON v.id=eq.question_version_id
             JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id
             JOIN question_version_options o ON o.id=ord.option_id AND o.question_version_id=v.id
             LEFT JOIN attempt_answers ans ON ans.attempt_question_id=aq.id
             LEFT JOIN attempt_answer_choices ch ON ch.answer_id=ans.id AND ch.option_id=o.id
             LEFT JOIN exam_question_explanations extra ON extra.exam_question_id=eq.id
             WHERE aq.attempt_id=? ORDER BY aq.display_order,ord.display_order
             """,attempt)){
            result.computeIfAbsent(AttemptDao.num(row,"qid"),k->new ArrayList<>()).add(row);
        }
        return result;
    }
}
