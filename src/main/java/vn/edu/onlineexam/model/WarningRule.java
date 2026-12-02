package vn.edu.onlineexam.model;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public enum WarningRule {
    WINDOW_BLUR("Rời cửa sổ thi"),
    COPY_ATTEMPT("Sao chép trong câu hỏi"),
    CUT_ATTEMPT("Cắt trong câu hỏi"),
    PASTE_ATTEMPT("Dán trong câu hỏi"),
    NO_FACE("Không phát hiện khuôn mặt"),
    MULTIPLE_FACES("Phát hiện nhiều khuôn mặt"),
    KEYBOARD_SHORTCUT("Phím tắt giới hạn"),
    PAGE_RELOAD("Tải lại trang thi"),
    CONCURRENT_TAB_DETECTED("Nhiều cửa sổ cùng phiên"),
    CONCURRENT_SESSION_DETECTED("Nhiều phiên đăng nhập");

    public enum Mode { OFF, REMIND, OFFICIAL }

    public final String label;

    WarningRule(String label) { this.label = label; }

    public static String projection() {
        return Stream.of(values()).map(rule -> {
            String value="JSON_VALUE(e.policy_snapshot_json,'$.warning_modes."+rule.name()+"')";
            if(rule==PAGE_RELOAD)value="COALESCE("+value+",CASE WHEN JSON_VALUE(e.policy_snapshot_json,'$.extended_warning_version')='1' THEN 'REMIND' END)";
            return value+" AS mode_"+rule.name()+",";
        }).collect(Collectors.joining());
    }

    public boolean concurrent(){return this==CONCURRENT_TAB_DETECTED || this==CONCURRENT_SESSION_DETECTED;}
    public boolean extended(){return concurrent() || this==KEYBOARD_SHORTCUT || this==PAGE_RELOAD;}
    public static boolean protectedClient(Map<String,Object> row){
        return active(CONCURRENT_TAB_DETECTED.mode(row)) || active(CONCURRENT_SESSION_DETECTED.mode(row));
    }
    public static boolean active(Mode mode){return mode!=null && mode!=Mode.OFF;}

    public Mode mode(Map<String,Object> row) {
        Object value=row.get("mode_"+name());
        return value==null?null:Mode.valueOf(value.toString());
    }

    public static WarningRule forCode(String code) {
        for(var rule:values()) if(rule.name().equals(code)) return rule;
        return null;
    }
}
