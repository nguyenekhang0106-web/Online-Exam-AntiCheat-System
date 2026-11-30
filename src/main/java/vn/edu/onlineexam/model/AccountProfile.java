package vn.edu.onlineexam.model;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Safe, read-only view projection for the authenticated user's profile page.
 * Never carries password hashes, session tokens, or internal security secrets.
 */
public record AccountProfile(
        String fullName,
        String loginIdentifier,
        String email,
        boolean emailVerified,
        String userCode,
        String phone,
        String avatarUrl,
        String initials,
        String status,
        List<String> roles,
        LocalDateTime lastLoginAt,
        LocalDateTime createdAt,
        LocalDateTime version,
        List<StudentClassItem> studentClasses,
        List<StudentEnrollmentItem> studentEnrollments,
        List<TeachingOfferingItem> teachingOfferings) {

    public AccountProfile {
        roles = List.copyOf(roles);
        studentClasses = List.copyOf(studentClasses);
        studentEnrollments = List.copyOf(studentEnrollments);
        teachingOfferings = List.copyOf(teachingOfferings);
    }

    public record StudentClassItem(
            String classCode,
            String className,
            String academicYear,
            LocalDateTime joinedAt) {}

    public record StudentEnrollmentItem(
            String subjectCode,
            String subjectName,
            String classCode,
            String semester,
            String academicYear,
            String status) {}

    public record TeachingOfferingItem(
            String subjectCode,
            String subjectName,
            String classCode,
            String semester,
            String academicYear,
            String status) {}

    public record EditableInput(String name, String phone, String avatarUrl) {}
}
