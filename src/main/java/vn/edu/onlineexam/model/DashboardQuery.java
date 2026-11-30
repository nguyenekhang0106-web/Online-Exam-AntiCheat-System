package vn.edu.onlineexam.model;

import java.util.Set;

public record DashboardQuery(long examId, int page, int pageSize, String q, String status,
                             String connection, Boolean warned, String sort, String camera) {
    public DashboardQuery(long examId, int page, int pageSize, String q, String status,
                          String connection, Boolean warned, String sort) {
        this(examId, page, pageSize, q, status, connection, warned, sort, "");
    }
    public DashboardQuery {
        camera = camera == null ? "" : camera;
        if (examId < 1 || page < 1 || pageSize < 1 || pageSize > 100 || q.length() > 150
                || !Set.of("newest","oldest","warnings","ai").contains(sort)
                || !Set.of("","NOT_STARTED","IN_PROGRESS","SUBMITTED","AUTO_SUBMITTED","FORCED_SUBMITTED","CANCELLED","INVALIDATED").contains(status)
                || !Set.of("","CONNECTED","DISCONNECTED","NOT_APPLICABLE","UNKNOWN").contains(connection)
                || !Set.of("","READY","AI_ALERT","ISSUE").contains(camera))
            throw new IllegalArgumentException();
    }
}
