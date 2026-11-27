package vn.edu.onlineexam.model;

import java.util.List;

/** SQL projections already contain JSON objects encoded by MySQL JSON_OBJECT. */
public sealed interface DashboardResponse {
    String json();

    record Summary(String json) implements DashboardResponse {}

    record Page(int page, int pageSize, boolean hasMore, List<String> items) implements DashboardResponse {
        public Page { items = List.copyOf(items); }

        public String json() {
            return "{\"page\":" + page + ",\"pageSize\":" + pageSize + ",\"hasMore\":" + hasMore
                    + ",\"items\":[" + String.join(",",items) + "]}";
        }
    }
}
