<%@ page contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.model.OfferingPage.Row,vn.edu.onlineexam.util.Html" %>
<%
  var r=(Row)request.getAttribute("row");
  request.setAttribute("pageCrumb", "Chi tiết lớp học phần");
  boolean partial="crud-form".equals(request.getHeader("X-Partial-Update"));
%>
<% if(!partial){ %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Chi tiết lớp học phần | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="../../assets/css/app.css">
  <link rel="stylesheet" href="../../assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<a class="back-link" href="../offerings">← Danh sách lớp học phần</a>
<% } %>
<div data-crud-region="offering-detail">
<div class="page-header">
  <div class="page-header-info">
    <h1>Lớp học phần #<%=r.id()%></h1>
    <div class="inline-meta">
      <span class="badge badge-purple"><%=Html.escape(r.year())%> / <%=Html.escape(r.semester())%></span>
      <span class="<%=uiBadge(r.status())%>"><%=Html.escape(r.status())%></span>
    </div>
  </div>
  <% if("ADMIN".equals(request.getAttribute("roleLabel")) && "ACTIVE".equals(r.status())){ %>
  <div class="page-actions">
    <a class="btn btn-primary" href="edit?id=<%=r.id()%>">Phân công giảng viên</a>
    <details class="confirm-box">
      <summary>Đóng lớp học phần</summary>
      <div class="confirm-panel">
        <form data-crud-write method="post" action="close">
          <input type="hidden" name="csrf" value="<%=Html.escape(session.getAttribute("csrf"))%>">
          <input type="hidden" name="id" value="<%=r.id()%>">
          <input type="hidden" name="version" value="<%=r.version()%>">
          <p style="font-size:.85rem">Xác nhận đóng lớp học phần này?</p>
          <button class="btn btn-sm btn-danger">Xác nhận đóng lớp</button>
        </form>
      </div>
    </details>
  </div>
  <% } %>
</div>

<% if(request.getAttribute("notice")!=null){ %><p role="status"><%=Html.escape(request.getAttribute("notice"))%></p><% } %>

<div class="card">
  <dl class="detail-grid">
    <div class="detail-item"><dt>Môn học</dt><dd><a href="../subjects/detail?id=<%=r.subjectId()%>"><%=Html.escape(r.subject())%></a></dd></div>
    <div class="detail-item"><dt>Lớp hành chính</dt><dd><%=Html.escape(r.schoolClass())%></dd></div>
    <div class="detail-item"><dt>Giảng viên</dt><dd><%=Html.escape(r.teacher())%></dd></div>
    <div class="detail-item"><dt>Năm học / học kỳ</dt><dd><%=Html.escape(r.year())%> / <%=Html.escape(r.semester())%></dd></div>
    <div class="detail-item"><dt>Trạng thái</dt><dd><span class="<%=uiBadge(r.status())%>"><%=Html.escape(r.status())%></span></dd></div>
  </dl>
</div>
</div>

<% if(!partial){ %>
<% var roster=(vn.edu.onlineexam.model.EnrollmentPage)request.getAttribute("roster");
   if(roster!=null){ %>
<section class="card" id="students">
  <div class="card-header"><h2 class="card-title">Sinh viên đang ghi danh (<%=roster.total()%>)</h2></div>
  <% if(roster.rows().isEmpty()){ %>
    <p class="empty-state">Chưa có sinh viên đang ghi danh trong lớp học phần này.</p>
  <% }else{ %>
    <div style="overflow-x:auto">
      <table class="data-table">
        <thead><tr><th>Mã sinh viên</th><th>Họ tên</th><th>Email</th><th>Ngày ghi danh (UTC+7)</th></tr></thead>
        <tbody>
        <%
           for(var student:roster.rows()){ %>
          <tr><td><strong><%=Html.escape(student.code())%></strong></td>
            <td><%=Html.escape(student.name())%></td><td><%=Html.escape(student.email())%></td>
            <td><%=vn.edu.onlineexam.util.VietnamTime.display(student.enrolledAt())%></td></tr>
        <% } %>
        </tbody>
      </table>
    </div>
    <% if(roster.pages()>1){ %>
      <nav aria-label="Phân trang sinh viên" class="form-actions">
        <% if(roster.page()>1){ %><a class="btn" href="?id=<%=r.id()%>&amp;rosterPage=<%=roster.page()-1%>#students">Trang trước</a><% } %>
        <span>Trang <%=roster.page()%> / <%=roster.pages()%></span>
        <% if(roster.page()<roster.pages()){ %><a class="btn" href="?id=<%=r.id()%>&amp;rosterPage=<%=roster.page()+1%>#students">Trang sau</a><% } %>
      </nav>
    <% } %>
  <% } %>
</section>
<% } %>
<script defer src="<%=request.getContextPath()%>/assets/js/async-form.js"></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
<% } %>
