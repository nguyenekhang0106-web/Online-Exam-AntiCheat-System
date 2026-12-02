<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" import="java.util.List,java.net.URLEncoder,java.nio.charset.StandardCharsets,vn.edu.onlineexam.dao.AccountLifecycleDao.Registration,vn.edu.onlineexam.dao.AccountLifecycleDao.SchoolClass,vn.edu.onlineexam.util.Html,vn.edu.onlineexam.util.VietnamTime" %>
<%!
  String registrationStatus(String status) {
    if ("APPROVED".equals(status)) return "Đã duyệt";
    if ("REJECTED".equals(status)) return "Từ chối";
    return "Chờ duyệt";
  }
%>
<%
  request.setAttribute("pageCrumb", "Yêu cầu đăng ký");
  String registrationCtx = request.getContextPath();
  String registrationPath = registrationCtx + "/admin/registrations";
  var registrationRow = (Registration) request.getAttribute("row");
  String registrationCsrf = Html.escape(session.getAttribute("csrf"));
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Yêu cầu đăng ký | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=registrationCtx%>/assets/css/app.css">
  <script defer src="<%=registrationCtx%>/assets/js/account-lifecycle.js"></script>
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>
<div class="page-header"><h1>Yêu cầu đăng ký</h1></div>
<% if (request.getAttribute("formError") != null) { %>
<p class="exam-feedback" role="alert"><%=Html.escape(request.getAttribute("formError"))%></p>
<% } %>
<% if (registrationRow == null) {
     var rows = (List<Registration>) request.getAttribute("registrations");
     String status = (String) request.getAttribute("registrationStatus");
     int pageNo = (Integer) request.getAttribute("registrationPage");
     String query = request.getParameter("q") == null ? "" : request.getParameter("q");
     String pageQuery = "?status=" + status + "&amp;q=" + Html.escape(URLEncoder.encode(query, StandardCharsets.UTF_8));
%>
<div class="filter-card">
  <form class="filters" method="get" action="<%=registrationPath%>">
    <label>Trạng thái
      <select name="status">
        <% for (String option : List.of("PENDING_APPROVAL", "APPROVED", "REJECTED")) { %>
        <option value="<%=option%>" <%=option.equals(status) ? "selected" : ""%>><%=registrationStatus(option)%></option>
        <% } %>
      </select>
    </label>
    <label>Tìm theo tên, email hoặc mã sinh viên
      <input name="q" maxlength="254" value="<%=Html.escape(query)%>">
    </label>
    <button class="btn btn-primary">Tìm</button>
  </form>
</div>
<% if (rows.isEmpty()) { %><p class="card" role="status">Không tìm thấy yêu cầu phù hợp.</p><% } %>
<% for (var row : rows.subList(0, Math.min(25, rows.size()))) { %>
<article class="card">
  <h2><a href="<%=registrationPath%>?id=<%=row.id()%>"><%=Html.escape(row.name())%></a></h2>
  <p><%=Html.escape(row.email())%></p>
  <p><%=registrationStatus(row.state())%> · Xác minh lúc <%=VietnamTime.display(row.verified())%></p>
</article>
<% } %>
<nav class="account-secondary-form" aria-label="Trang danh sách yêu cầu">
  <% if (pageNo > 1) { %><a class="btn btn-sm" href="<%=registrationPath + pageQuery%>&amp;page=<%=pageNo - 1%>">Trang trước</a><% } %>
  <% if (rows.size() > 25 && pageNo < 10000) { %><a class="btn btn-sm" href="<%=registrationPath + pageQuery%>&amp;page=<%=pageNo + 1%>">Trang sau</a><% } %>
</nav>
<% } else { %>
<p><a href="<%=registrationPath%>">Về danh sách yêu cầu</a></p>
<article class="card registration-details">
  <h2><%=Html.escape(registrationRow.name())%></h2>
  <dl>
    <dt>Email</dt><dd><%=Html.escape(registrationRow.email())%></dd>
    <dt>Số điện thoại</dt><dd><%=Html.escape(registrationRow.phone())%></dd>
    <dt>Đã xác thực email</dt><dd><%=VietnamTime.display(registrationRow.verified())%></dd>
    <dt>Trạng thái</dt><dd><%=registrationStatus(registrationRow.state())%></dd>
    <% if (registrationRow.reviewed() != null) { %>
    <dt>Người xử lý</dt><dd><%=Html.escape(registrationRow.reviewer())%> · <%=VietnamTime.display(registrationRow.reviewed())%></dd>
    <dt>Nhật ký quyết định</dt><dd><%="APPROVED".equals(registrationRow.state()) ? "Phê duyệt yêu cầu đăng ký" : "Từ chối yêu cầu đăng ký"%> #<%=registrationRow.id()%></dd>
    <% } %>
    <% if (registrationRow.approvedUser() != null) { %>
    <dt>Mã sinh viên</dt><dd><%=Html.escape(registrationRow.code())%></dd>
    <% } %>
  </dl>
</article>
<% if ("PENDING_APPROVAL".equals(registrationRow.state())) {
     var matches = (List<SchoolClass>) request.getAttribute("schoolClasses");
     String classQuery = request.getParameter("classQuery") == null ? "" : request.getParameter("classQuery");
%>
<section class="card">
  <h2>Đối soát học vụ và phê duyệt</h2>
  <p>Chỉ duyệt sau khi đối soát danh tính với hồ sơ học vụ. Mã sinh viên và email phải chưa được dùng.</p>
  <form class="account-secondary-form" method="get" action="<%=registrationPath%>">
    <input type="hidden" name="id" value="<%=registrationRow.id()%>">
    <label>Tìm lớp theo mã hoặc tên<input name="classQuery" maxlength="254" value="<%=Html.escape(classQuery)%>"></label>
    <button class="btn">Tìm lớp</button>
  </form>
  <form class="auth-form" method="post" action="<%=registrationPath%>" data-account-form>
    <input type="hidden" name="csrf" value="<%=registrationCsrf%>">
    <input type="hidden" name="id" value="<%=registrationRow.id()%>">
    <input type="hidden" name="action" value="approve">
    <label>Mã sinh viên<input name="studentCode" maxlength="30" pattern="[A-Za-z0-9_\-]+" required></label>
    <label>Lớp hành chính
      <select name="classId" required>
        <option value="">Chọn lớp đang hoạt động</option>
        <% for (var schoolClass : matches) { %>
        <option value="<%=schoolClass.id()%>"><%=Html.escape(schoolClass.code())%> · <%=Html.escape(schoolClass.name())%></option>
        <% } %>
      </select>
    </label>
    <% if (matches.isEmpty()) { %><p>Không tìm thấy lớp đang hoạt động.</p><% } %>
    <button class="btn-primary">Phê duyệt và tạo tài khoản</button>
  </form>
</section>
<section class="card">
  <h2>Từ chối yêu cầu</h2>
  <form method="post" action="<%=registrationPath%>" data-account-form>
    <input type="hidden" name="csrf" value="<%=registrationCsrf%>">
    <input type="hidden" name="id" value="<%=registrationRow.id()%>">
    <input type="hidden" name="action" value="reject">
    <button class="btn btn-danger">Từ chối yêu cầu</button>
  </form>
</section>
<% } } %>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
