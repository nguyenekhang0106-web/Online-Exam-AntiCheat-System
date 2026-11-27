package vn.edu.onlineexam.model;

import java.util.Set;

public record DashboardQuery(long examId, int page, int pageSize, String q, String status,
                             String connection, Boolean warned, String sort) {
    public DashboardQuery {
        if (examId < 1 || page < 1 || pageSize < 1 || pageSize > 100 || q.length() > 150
                || !Set.of("newest","oldest","warnings").contains(sort)
                || !Set.of("","NOT_STARTED","IN_PROGRESS","SUBMITTED","AUTO_SUBMITTED","FORCED_SUBMITTED","CANCELLED","INVALIDATED").contains(status)
                || !Set.of("","CONNECTED","DISCONNECTED","NOT_APPLICABLE","UNKNOWN").contains(connection))
            throw new IllegalArgumentException();
    }
}
