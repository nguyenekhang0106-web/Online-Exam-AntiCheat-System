package vn.edu.onlineexam.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record StudentExamList(Query query, List<Map<String,Object>> rows, List<String> suggestions, long total, long page) {
    public static final int PAGE_SIZE = 9;

    public record Query(String term, String status, long page) {
        public static Query schedule(String term, String status, String page) {
            return parse(term, Objects.requireNonNullElse(status, "OPEN"), page, Set.of("OPEN","UPCOMING","ENDED"));
        }

        public static Query history(String term, String status, String page) {
            return parse(term, status, page, Set.of("IN_PROGRESS","SUBMITTED","AUTO_SUBMITTED","FORCED_SUBMITTED","CANCELLED","INVALIDATED"));
        }

        private static Query parse(String term, String status, String page, Set<String> statuses) {
            String search = Objects.requireNonNullElse(term, "").strip();
            if (search.codePointCount(0, search.length()) > 200) search = search.substring(0, search.offsetByCodePoints(0, 200));
            long requested = 1;
            if (page != null) {
                try { requested = Math.max(1, Long.parseLong(page)); }
                catch (NumberFormatException ignored) { }
            }
            return new Query(search, status != null && statuses.contains(status) ? status : "", requested);
        }

        public long pageFor(long total) {
            return Math.min(page, pageCount(total));
        }
    }

    private static long pageCount(long total) {
        return total == 0 ? 1 : 1 + (total - 1) / PAGE_SIZE;
    }

    public long pages() {
        return pageCount(total);
    }

    public long offset() {
        return (page - 1) * PAGE_SIZE;
    }
}
