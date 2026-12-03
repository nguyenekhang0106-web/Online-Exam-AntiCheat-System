<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%
  request.setAttribute("pageCrumb", "Bảng điều khiển");
  String role = String.valueOf(request.getAttribute("roleLabel"));
  boolean isAdmin = "ADMIN".equals(role);
  boolean isTeacher = "TEACHER".equals(role);
  boolean isStudent = "STUDENT".equals(role);
  boolean registrationsEnabled = Boolean.TRUE.equals(application.getAttribute("accountLifecycleEnabled"));
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Bảng điều khiển | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <%@ include file="layout/theme-head.jspf" %>
</head>
<body>
<%@ include file="layout/app-shell-start.jspf" %>
<%
  String dashboardIcons = vn.edu.onlineexam.util.ExamAssets.examAsset(application,"img/ui-icons.svg");
  String[][] primaryCards = isStudent ? new String[][]{
    {"schedule","calendar","blue","Lịch thi của tôi","Xem lịch mở, hạn đóng và điều kiện tham gia."},
    {"attempts","chart","teal","Lượt thi và kết quả","Tiếp tục lượt đang mở hoặc xem điểm đã công bố."}
  } : isTeacher ? new String[][]{
    {"exams","calendar","blue","Điều hành kỳ thi","Tạo đề, cấu hình giám sát và xếp lịch thi."},
    {"proctoring/dashboard","camera","indigo","Giám sát cuộc thi","Theo dõi lượt thi, camera và tín hiệu giám sát."},
    {"proctoring/events","history","indigo","Lịch sử giám sát","Tra cứu sự kiện và mở lượt cần xem xét."},
    {"attempts","chart","teal","Lượt thi và kết quả","Xem trạng thái nộp và kết quả của các lượt thi."}
  } : new String[][]{
    {"users","person","blue","Quản lý người dùng","Quản lý tài khoản, quyền và trạng thái truy cập."},
    {"registrations","check","indigo","Yêu cầu đăng ký","Xét duyệt hồ sơ cấp tài khoản sinh viên."},
    {"exams","calendar","blue","Đề và phân công thi","Tra cứu cấu hình đề và các lịch phân công."},
    {"attempts","chart","teal","Lượt thi và kết quả","Theo dõi trạng thái nộp bài và kết quả."},
    {"proctoring/events","history","indigo","Lịch sử giám sát","Tra cứu tín hiệu kỹ thuật và sự kiện giám sát."}
  };
  String[][] catalogCards = {
    {"topics","file","blue","Chủ đề môn học","Tổ chức và phân loại nội dung theo môn."},
    {"banks","layers","indigo","Ngân hàng câu hỏi","Mở các ngân hàng câu hỏi theo môn học."},
    {"questions","check","teal","Câu hỏi và đáp án","Tra cứu câu hỏi và các phiên bản nội dung."}
  };
  String[][] academicCards = {
    {"subjects","book","blue","Môn học","Tra cứu danh mục môn học."},
    {"classes","group","indigo","Lớp hành chính","Xem thông tin lớp và danh sách thành viên."},
    {"offerings","graduate","teal","Lớp học phần","Tra cứu học phần theo môn và học kỳ."},
    {"enrollments","person","blue",isStudent ? "Ghi danh của tôi" : "Ghi danh sinh viên","Xem học phần và trạng thái ghi danh."}
  };
  String[][][] dashboardSections = {primaryCards, catalogCards, academicCards};
  String[] dashboardSectionTitles = {
    isStudent ? "Kỳ thi của tôi" : isAdmin ? "Công việc quản trị" : "Điều hành kỳ thi",
    "Ngân hàng câu hỏi", "Đào tạo và học vụ"
  };
%>
<div class="education-dashboard">
  <section class="academic-hero dashboard-hero" aria-labelledby="dashboard-heading">
    <div>
      <p class="hero-kicker"><%=uiRoleVi%></p>
      <h1 id="dashboard-heading">Xin chào, <%=vn.edu.onlineexam.util.Html.escape(uiDisplayName)%></h1>
      <p><%=isStudent ? "Xem lịch thi, tiếp tục làm bài và theo dõi kết quả." :
          isTeacher ? "Điều hành kỳ thi và quản lý học liệu trong một không gian." :
          "Quản lý người dùng, học vụ và hoạt động thi."%></p>
      <a class="btn hero-action" href="<%=uiCtaHref%>"><%=isStudent ? "Xem lịch thi" : isTeacher ? "Mở danh sách đề" : "Thêm tài khoản"%>
        <svg class="ui-icon" aria-hidden="true"><use href="<%=dashboardIcons%>#arrow"/></svg>
      </a>
    </div>
    <img src="<%=vn.edu.onlineexam.util.ExamAssets.examAsset(application,"img/academic-art.svg")%>" alt="" width="460" height="282">
  </section>
  <% for (int i = 0; i < dashboardSections.length; i++) {
      if (isStudent && i == 1) continue;
  %>
  <section class="dashboard-section" aria-labelledby="dash-section-<%=i%>">
    <h2 id="dash-section-<%=i%>"><%=dashboardSectionTitles[i]%></h2>
    <div class="quick-grid <%=i == 0 ? "quick-grid-primary" : ""%>">
      <% for (String[] card : dashboardSections[i]) {
          if (!registrationsEnabled && "registrations".equals(card[0])) continue;
      %>
      <a class="quick-card <%=i == 0 ? "quick-card-priority" : ""%>" href="<%=card[0]%>">
        <span class="icon-tile tone-<%=card[2]%>"><svg class="ui-icon" aria-hidden="true"><use href="<%=dashboardIcons%>#<%=card[1]%>"/></svg></span>
        <div class="quick-card-copy">
          <h3><%=card[3]%></h3>
          <p><%=card[4]%></p>
        </div>
        <svg class="ui-icon quick-card-arrow" aria-hidden="true"><use href="<%=dashboardIcons%>#arrow"/></svg>
      </a>
      <% } %>
    </div>
  </section>
  <% } %>
</div>
<%@ include file="layout/app-shell-end.jspf" %>
</body>
</html>
