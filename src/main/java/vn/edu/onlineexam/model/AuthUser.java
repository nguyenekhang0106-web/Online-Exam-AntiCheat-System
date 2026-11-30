package vn.edu.onlineexam.model;

import java.util.Set;

/** Safe identity projection. Role membership and display profile are reloaded for protected requests. */
public record AuthUser(long id, Set<String> roles, String fullName, String avatarUrl) {
    public AuthUser(long id, Set<String> roles) {
        this(id, roles, null, null);
    }
    public AuthUser {
        roles = Set.copyOf(roles);
        avatarUrl = vn.edu.onlineexam.util.AvatarUrls.safeForDisplay(avatarUrl);
    }
    public String landing() {
        if (roles.contains("ADMIN")) return "/admin/account";
        if (roles.contains("TEACHER")) return "/teacher/account";
        if (roles.contains("STUDENT")) return "/student/account";
        throw new IllegalStateException("No supported role");
    }
}
