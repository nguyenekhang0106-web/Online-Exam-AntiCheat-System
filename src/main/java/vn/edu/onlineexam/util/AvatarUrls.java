package vn.edu.onlineexam.util;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Pure validation and fallback helpers for user display names, initials, and external avatar URLs.
 * Never performs network I/O or fetches external URLs (zero SSRF).
 */
public final class AvatarUrls {
    public static final int MAX_LENGTH = 500;
    private static final String MANAGED = "avatar:";
    private static final String UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final java.util.regex.Pattern KEY = java.util.regex.Pattern.compile(
            "avatars/(?:dev|prod)/[1-9][0-9]{0,18}/" + UUID + "\\.jpg");

    private AvatarUrls() {}

    /**
     * Validates an optional user-submitted avatar URL.
     * Returns {@code null} when blank, a normalized {@code https://} URL when valid,
     * or throws {@link IllegalArgumentException} when unsafe or malformed.
     */
    public static String validate(String raw) {
        if (raw == null) return null;
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("URL ảnh đại diện tối đa 500 ký tự.");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)
                    || ch == '<' || ch == '>' || ch == '"' || ch == '\'' || ch == '`') {
                throw new IllegalArgumentException("URL ảnh đại diện chứa ký tự không hợp lệ.");
            }
        }
        final URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("URL ảnh đại diện không đúng định dạng.");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("URL ảnh đại diện phải sử dụng giao thức an toàn https://.");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("URL ảnh đại diện không được chứa thông tin xác thực.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("URL ảnh đại diện thiếu tên miền hợp lệ.");
        }
        String ascii = uri.toASCIIString();
        if (ascii.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("URL ảnh đại diện sau chuẩn hóa vượt quá 500 ký tự.");
        }
        return ascii;
    }

    /**
     * Defense-in-depth sanitizer when rendering stored database values in HTML.
     * Returns {@code null} instead of throwing if legacy data is non-HTTPS or malformed.
     */
    public static String safeForDisplay(String stored) {
        if (stored == null || stored.isBlank()) return null;
        if (managedKey(stored) != null) return stored;
        try {
            return validate(stored);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static String externalUrl(String stored) {
        return managedKey(stored) != null ? null : safeForDisplay(stored);
    }

    public static String managedReference(String key) {
        if (!KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid avatar key");
        return MANAGED + key;
    }

    public static String managedKey(String stored) {
        if (stored == null || !stored.startsWith(MANAGED)) return null;
        String key = stored.substring(MANAGED.length());
        return KEY.matcher(key).matches() ? key : null;
    }

    public static String revision(String key) {
        return key.substring(key.lastIndexOf('/') + 1, key.length() - 4);
    }

    public static String imageSource(String stored, long owner, String profilePath) {
        String key = managedKey(stored);
        if (key == null) return externalUrl(stored);
        if (!key.split("/")[2].equals(Long.toString(owner))) return null;
        return profilePath + "/avatar?v=" + revision(key);
    }

    /**
     * Computes 1-2 uppercase Unicode initials from a user's full name, falling back to role initials.
     */
    public static String initials(String fullName, String roleCode) {
        if (fullName != null) {
            String cleaned = fullName.strip();
            if (!cleaned.isEmpty()) {
                String[] parts = cleaned.split("\\s+");
                String first = firstLetter(parts[0]);
                if (parts.length >= 2) {
                    String last = firstLetter(parts[parts.length - 1]);
                    String combined = (first + last).toUpperCase(Locale.ROOT);
                    if (!combined.isEmpty()) return combined;
                }
                if (!first.isEmpty()) {
                    int firstCp = cleaned.codePointAt(0);
                    int nextIdx = Character.charCount(firstCp);
                    if (nextIdx < cleaned.length()) {
                        int secondCp = cleaned.codePointAt(nextIdx);
                        if (Character.isLetterOrDigit(secondCp)) {
                            return (first + new String(Character.toChars(secondCp))).toUpperCase(Locale.ROOT);
                        }
                    }
                    return first.toUpperCase(Locale.ROOT);
                }
            }
        }
        if ("ADMIN".equalsIgnoreCase(roleCode)) return "AD";
        if ("TEACHER".equalsIgnoreCase(roleCode)) return "GV";
        return "SV";
    }

    private static String firstLetter(String word) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return new String(Character.toChars(cp));
            }
            i += Character.charCount(cp);
        }
        return "";
    }
}
