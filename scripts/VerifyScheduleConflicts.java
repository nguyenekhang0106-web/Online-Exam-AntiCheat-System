package vn.edu.onlineexam.service;

import java.time.LocalDateTime;
import java.util.*;

public class VerifyScheduleConflicts {
    static Map<String,Object> slot(long exam,int start,int end,String state){
        var row=new HashMap<String,Object>();
        var day=LocalDateTime.of(2026,11,22,0,0);
        row.put("opens_at",day.plusHours(start));
        row.put("closes_at",day.plusHours(end));
        row.put("window_state",state);
        row.put("exam_id",exam);
        row.put("title","Exam "+exam);
        return row;
    }
    static void expect(Map<String,Object> slot,Long... exams){
        var actual=((Map<?,?>)slot.get("conflicts")).keySet();
        if(!actual.equals(Set.of(exams)))throw new AssertionError(actual+" for "+slot.get("title"));
    }
    public static void main(String[] args){
        var ended=slot(9,7,10,"ENDED");
        var first=slot(1,8,12,"OPEN");
        var duplicate=slot(1,9,12,"OPEN");
        var nested=slot(2,10,11,"UPCOMING");
        var partial=slot(3,11,13,"UPCOMING");
        var adjacent=slot(4,13,14,"UPCOMING");
        ExamService.markCalendarConflicts(List.of(ended,first,duplicate,nested,partial,adjacent));
        expect(ended);
        expect(first,2L,3L);
        expect(duplicate,2L,3L);
        expect(nested,1L);
        expect(partial,1L);
        expect(adjacent);
        ExamService.markCalendarConflicts(List.of());
        System.out.println("PASS student schedule overlap checks");
    }
}
