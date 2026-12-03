package vn.edu.onlineexam.model;

import java.util.Map;

/** Stored under experience in the existing exam policy snapshot. */
public record ExamExperience(int pageSize, boolean keepAudioGroups, int listenLimit,
                             boolean pauseAllowed, boolean seekAllowed, boolean speedAllowed) {
    public static final int MAX_PAGE = 100;
    public static final int MAX_LISTENS = 100;
    public static final ExamExperience DEFAULT = new ExamExperience(0, true, 0, true, true, true);
    public static final String PROJECTION = """
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.page_size' RETURNING UNSIGNED),0) page_size,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.keep_audio_groups' RETURNING UNSIGNED),1) keep_audio_groups,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.listen_limit' RETURNING UNSIGNED),0) listen_limit,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.pause_allowed' RETURNING UNSIGNED),1) pause_allowed,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.seek_allowed' RETURNING UNSIGNED),1) seek_allowed,
        COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.experience.speed_allowed' RETURNING UNSIGNED),1) speed_allowed,
        """;

    public ExamExperience {
        if (pageSize < 0 || pageSize > MAX_PAGE || listenLimit < 0 || listenLimit > MAX_LISTENS) {
            throw new IllegalArgumentException();
        }
    }

    public static ExamExperience from(Map<String, Object> row) {
        return new ExamExperience(intValue(row, "page_size", 0), intValue(row, "keep_audio_groups", 1) == 1,
            intValue(row, "listen_limit", 0), intValue(row, "pause_allowed", 1) == 1,
            intValue(row, "seek_allowed", 1) == 1, intValue(row, "speed_allowed", 1) == 1);
    }

    private static int intValue(Map<String, Object> row, String key, int fallback) {
        return row.get(key) instanceof Number value ? value.intValue() : fallback;
    }

    public boolean managedAudio() {
        return listenLimit > 0 || !pauseAllowed || !seekAllowed || !speedAllowed;
    }

    public String layoutDescription() {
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
