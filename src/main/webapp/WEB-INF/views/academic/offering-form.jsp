<%@ page contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.model.OfferingPage.*,vn.edu.onlineexam.util.Html" %>
<%
  var r=(Row)request.getAttribute("row");
  var c=(Choices)request.getAttribute("choices");
  boolean create=r==null;
  String title=create?"Tạo lớp học phần":"Phân công giảng viên";
  request.setAttribute("pageCrumb", title);
  boolean partial="crud-form".equals(request.getHeader("X-Partial-Update"));
%>
<% if(!partial){ %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=title%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="../../assets/css/app.css">
  <link rel="stylesheet" href="../../assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<a class="back-link" href="../offerings">← Danh sách lớp học phần</a>
<div class="page-header">
  <div class="page-header-info"><h1><%=title%></h1></div>
</div>
<% } %>

<div data-crud-region="offering-form">
<div class="card form-card">
  <form data-crud-write method="post" class="subject-form" action="<%=create?"new":"edit"%>">
    <input type="hidden" name="csrf" value="<%=Html.escape(session.getAttribute("csrf"))%>">
    <% if(create){ %>
      <div class="form-grid-2">
        <label>Môn học *
          <select name="subject" required>
            <option value="">Chọn môn</option>
            <% for(var o:c.subjects()){ %><option value="<%=o.id()%>"><%=Html.escape(o.label())%></option><% } %>
          </select>
        </label>
        <label>Lớp hành chính *
          <select name="schoolClass" required>
            <option value="">Chọn lớp</option>
            <% for(var o:c.classes()){ %><option value="<%=o.id()%>"><%=Html.escape(o.label())%></option><% } %>
          </select>
        </label>
      </div>
      <div class="form-grid-2">
        <label>Năm học *<select required name="year"><option value="">Chọn năm học</option>
          <% for(String y:vn.edu.onlineexam.model.AcademicYear.options(null)){ %><option><%=y%></option><% } %></select></label>
        <label>Học kỳ *<select required name="semester"><option value="">Chọn học kỳ</option><option value="1">Học kỳ I</option><option value="2">Học kỳ II</option><option value="HE">Học kỳ Hè</option></select></label>
      </div>
    <% } else { %>
      <p class="alert alert-info"><%=Html.escape(r.subject())%> · <%=Html.escape(r.schoolClass())%></p>
      <input type="hidden" name="id" value="<%=r.id()%>">
      <input type="hidden" name="version" value="<%=r.version()%>">
    <% } %>

    <label>Giảng viên *
      <select name="teacher" required>
        <option value="">Chọn giảng viên</option>
        <% for(var o:c.teachers()){ %><option value="<%=o.id()%>" <%=!create && o.id()==r.teacherId()?"selected":""%>><%=Html.escape(o.label())%></option><% } %>
      </select>
    </label>

    <div class="form-actions">
      <button class="btn-primary">Lưu</button>
      <a class="btn" href="../offerings">Hủy</a>
    </div>
  </form>
</div>
</div>

<% if(!partial){ %>
<script defer src="<%=request.getContextPath()%>/assets/js/async-form.js"></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
<% } %>
