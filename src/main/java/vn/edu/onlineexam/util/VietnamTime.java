package vn.edu.onlineexam.util;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;

/** Converts UTC database values at the UI boundary. */
public final class VietnamTime {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final java.time.format.DateTimeFormatter DISPLAY = new DateTimeFormatterBuilder()
        .appendPattern("dd/MM/uuuu HH:mm:ss").appendFraction(ChronoField.NANO_OF_SECOND,0,3,true)
        .toFormatter().withZone(VIETNAM);

    private VietnamTime() {}

    public static LocalDateTime utc(String local) {
        return LocalDateTime.parse(local).atZone(VIETNAM).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    public static String input(LocalDateTime utc) {
        return utc == null ? "" : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(VIETNAM).toLocalDateTime().toString();
    }

    public static String display(Object value) {
        return display(value, "—");
    }

    public static String display(Object value, String empty) {
        if (value == null) return empty;
        Instant instant = switch (value) {
            case LocalDateTime local -> local.toInstant(ZoneOffset.UTC);
            case Timestamp timestamp -> timestamp.toInstant();
            case Instant time -> time;
            case OffsetDateTime zoned -> zoned.toInstant();
            default -> {
                String text = value.toString().replace(' ', 'T');
                if (text.isBlank()) yield null;
                yield text.endsWith("Z") ? Instant.parse(text) : LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
            }
        };
        return instant == null ? empty : DISPLAY.format(instant) + " (UTC+7)";
    }
}
