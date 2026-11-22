package vn.edu.onlineexam.service;

import java.util.Map;

public class VerifyPolicyEvaluation {
    private static void expect(String code,String source,Map<String,Object> snapshot,long count,String text){
        String result=ProctoringService.evaluate(code,source,snapshot,count);
        if(!result.contains(text))throw new AssertionError(code+" / "+source+" / "+result);
    }
    public static void main(String[] args){
        var enabled=Map.<String,Object>of("focus_policy","1","fullscreen_policy","true","paste_policy","true","max_tabs","1","max_exits","0");
        expect("TAB_HIDDEN","BROWSER",enabled,1,"Trong giới hạn 1");
        expect("TAB_HIDDEN","BROWSER",enabled,2,"vượt giới hạn 1");
        expect("WINDOW_BLUR","BROWSER",enabled,5,"không áp dụng ngưỡng");
        expect("FULLSCREEN_EXIT","BROWSER",enabled,1,"vượt giới hạn 0");
        expect("FULLSCREEN_EXIT","BROWSER",Map.of(),1,"không bật");
        expect("TAB_HIDDEN","BROWSER",Map.of("focus_policy","1"),3,"không áp dụng ngưỡng");
        expect("PASTE_ATTEMPT","BROWSER",enabled,1,"Thông tin trình duyệt");
        expect("PASTE_ATTEMPT","BROWSER",Map.of(),1,"không bật");
        for(String code:new String[]{"COPY_ATTEMPT","CONNECTION_LOST","CONNECTION_RESTORED"})
            expect(code,"BROWSER",enabled,9,"Thông tin trình duyệt");
        expect("CONNECTION_RESTORED","SERVER",enabled,1,"máy chủ xác minh");
        expect("HEARTBEAT_TIMEOUT","DERIVED",enabled,1,"suy ra");
        expect("CONCURRENT_SESSION_DETECTED","SERVER",enabled,1,"Cần xem xét");
        expect("CONCURRENT_SESSION_DETECTED","BROWSER",enabled,1,"Chưa có quy tắc");
        expect("SESSION_ANOMALY","SERVER",enabled,1,"Chưa có quy tắc");
        System.out.println("PASS policy flags, explicit limits, legacy snapshots and signal provenance");
    }
}