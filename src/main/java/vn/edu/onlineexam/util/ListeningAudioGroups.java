package vn.edu.onlineexam.util;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import vn.edu.onlineexam.service.AttemptService.Item;

/** Optional first-line marker for fixed-order listening groups in existing question content. */
public final class ListeningAudioGroups {
    private static final Pattern MARKER = Pattern.compile("\\A\\[\\[LISTENING:([1-9][0-9]{0,5})-([1-9][0-9]{0,5})\\]\\]\\R");

    private ListeningAudioGroups() {}

    public record Group(int first, int last, String firstQuestionId, int prefixLength) {}

    public static boolean crossesPages(Group group,int pageSize,boolean keepTogether){
        if(group==null || pageSize==0)return false;
        if(keepTogether)return group.last()-group.first()+1>pageSize;
        return (group.first()-1)/pageSize!=(group.last()-1)/pageSize;
    }

    public static Map<Integer, Group> forPaper(List<Item> items) {
        Map<Integer, Group> groups = new HashMap<>();
        for (int index = 0; index + 2 < items.size(); index++) {
            var first = items.get(index).question();
            if (first.get("audio_id") == null) continue;
            var marker = MARKER.matcher(String.valueOf(first.get("content")));
            if (!marker.find()) continue;
            int start = Integer.parseInt(marker.group(1));
            int end = Integer.parseInt(marker.group(2));
            if (end != start + 2) continue;
            int[] prefixLengths = new int[3];
            String header = marker.group().stripTrailing();
            boolean valid = true;
            for (int offset = 0; offset < 3; offset++) {
                var question = items.get(index + offset).question();
                var member = MARKER.matcher(String.valueOf(question.get("content")));
                if (!Integer.toString(start + offset).equals(String.valueOf(question.get("display_order")))
                        || !member.find() || !header.equals(member.group().stripTrailing())
                        || (offset > 0 && question.get("audio_id") != null)) {
                    valid = false;
                    break;
                }
                prefixLengths[offset] = member.end();
            }
            if (!valid) continue;
            for (int offset = 0; offset < 3; offset++) {
                groups.put(start + offset, new Group(start, end, String.valueOf(first.get("id")), prefixLengths[offset]));
            }
            index += 2;
        }
        return groups;
    }
}
