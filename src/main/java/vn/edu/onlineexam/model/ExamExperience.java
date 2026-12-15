package vn.edu.onlineexam.model;

import java.util.Map;

/** Stored under experience in the existing exam policy snapshot. */
public record ExamExperience(int pageSize, boolean keepAudioGroups, int listenLimit,
                             boolean pauseAllowed, boolean seekAllowed, boolean speedAllowed,
                             boolean sequential, boolean review, boolean explanations) {
    public ExamExperience(int size,boolean groups,int listens,boolean pause,boolean seek,boolean speed){
        this(size,groups,listens,pause,seek,speed,false,false,false);
    }
    public static final int MAX_PAGE = 100;
    public static final int MAX_LISTENS = 100;
    public static final ExamExperience DEFAULT = new ExamExperience(0, true, 0, true, true, true);
    public static final String PROJECTION = """
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.sequential' RETURNING UNSIGNED),0) sequential_mode,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.review' RETURNING UNSIGNED),0) review_enabled,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.explanations' RETURNING UNSIGNED),0) explanations_enabled,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.page_size' RETURNING UNSIGNED),0) page_size,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.keep_audio_groups' RETURNING UNSIGNED),1) keep_audio_groups,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.listen_limit' RETURNING UNSIGNED),0) listen_limit,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.pause_allowed' RETURNING UNSIGNED),1) pause_allowed,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.seek_allowed' RETURNING UNSIGNED),1) seek_allowed,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.speed_allowed' RETURNING UNSIGNED),1) speed_allowed,
        """;

    public ExamExperience {
        if (sequential) { pageSize=1; keepAudioGroups=false; }
        if (pageSize < 0 || pageSize > MAX_PAGE || listenLimit < 0 || listenLimit > MAX_LISTENS) {
            throw new IllegalArgumentException();
        }
    }

    public static ExamExperience from(Map<String, Object> row) {
        return new ExamExperience(intValue(row, "page_size", 0), intValue(row, "keep_audio_groups", 1) == 1,
            intValue(row, "listen_limit", 0), intValue(row, "pause_allowed", 1) == 1,
            intValue(row, "seek_allowed", 1) == 1, intValue(row, "speed_allowed", 1) == 1,
            intValue(row,"sequential_mode",0)==1, intValue(row,"review_enabled",0)==1, intValue(row,"explanations_enabled",0)==1);
    }

    private static int intValue(Map<String, Object> row, String key, int fallback) {
        return row.get(key) instanceof Number value ? value.intValue() : fallback;
    }

    public boolean managedAudio() {
        return listenLimit > 0 || !pauseAllowed || !seekAllowed || !speedAllowed;
    }

    public String layoutDescription() {
        if(sequential)return "Tuần tự · 1 câu/trang. Sau khi chuyển câu, bạn không thể quay lại.";
        if (pageSize == 0) return "Tất cả câu hỏi trên một trang.";
        return pageSize + " câu/trang. " + (keepAudioGroups
            ? "Giữ nhóm nghe cùng trang nếu vừa." : "Chia trang theo số câu cố định.");
    }

    public String audioDescription() {
        return (listenLimit == 0 ? "Không giới hạn số lần nghe" : "Tối đa " + listenLimit + " lần cho mỗi đoạn nghe")
            + ". " + (pauseAllowed ? "Cho phép" : "Không cho phép") + " tạm dừng, "
            + (seekAllowed ? "cho phép" : "không cho phép") + " tua, "
            + (speedAllowed ? "cho phép đổi tốc độ." : "tốc độ 1x.");
    }
}
