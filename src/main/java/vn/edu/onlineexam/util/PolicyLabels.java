package vn.edu.onlineexam.util;

public final class PolicyLabels {
    private PolicyLabels() {}

    public static String display(Object name) {
        if (name == null || name.toString().isBlank()) return "Không áp dụng mẫu";
        if ("Chính sách thử nghiệm".equalsIgnoreCase(name.toString().strip())) return "Chính sách giảng viên";
        return name.toString();
    }
}
