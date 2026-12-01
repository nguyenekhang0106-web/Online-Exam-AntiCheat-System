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
    MULTIPLE_FACES("Phát hiện nhiều khuôn mặt");

    public enum Mode { OFF, REMIND, OFFICIAL }

    public final String label;

    WarningRule(String label) { this.label = label; }

    public static String projection() {
        return Stream.of(values()).map(rule -> "JSON_VALUE(e.policy_snapshot_json,'$.warning_modes."
            +rule.name()+"') AS mode_"+rule.name()+",").collect(Collectors.joining());
    }

    public Mode mode(Map<String,Object> row) {
        Object value=row.get("mode_"+name());
        return value==null?null:Mode.valueOf(value.toString());
    }

    public static WarningRule forCode(String code) {
        for(var rule:values()) if(rule.name().equals(code)) return rule;
        return null;
    }
}
