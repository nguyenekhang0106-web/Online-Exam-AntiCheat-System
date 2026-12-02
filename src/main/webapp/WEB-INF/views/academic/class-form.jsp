<%@ page contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.model.bean.academic.SchoolClass,vn.edu.onlineexam.util.Html" %>
<%
  var k=(SchoolClass)request.getAttribute("schoolClass");
  String title=k==null?"Thêm lớp hành chính":"Sửa lớp hành chính";
  request.setAttribute("pageCrumb", title);
  boolean partial="crud-form".equals(request.getHeader("X-Partial-Update"));
%>
<% if(!partial){ %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=title%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="../../assets/css/app.css">
  <link rel="stylesheet" href="../../assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<a class="back-link" href="../classes">← Danh sách lớp</a>
<div class="page-header">
  <div class="page-header-info"><h1><%=title%></h1></div>
</div>
<% } %>

<div data-crud-region="class-form">
<div class="card form-card">
  <form class="subject-form" data-crud-write method="post" action="<%=k==null?"new":"edit"%>">
    <input type="hidden" name="csrf" value="<%=Html.escape(session.getAttribute("csrf"))%>">
    <% if(k!=null){ %>
      <input type="hidden" name="id" value="<%=k.getId()%>">
      <input type="hidden" name="version" value="<%=k.getUpdatedAt()%>">
    <% } %>
    <div class="form-grid-2">
      <label>Mã lớp *
        <input name="code" required maxlength="30" placeholder="CNTT2026A" value="<%=k==null?"":Html.escape(k.getClassCode())%>">
      </label>
      <label>Năm học
        <select name="year"><option value="">Chưa chọn</option>
          <% for(String y:vn.edu.onlineexam.model.AcademicYear.options(k==null?null:k.getAcademicYear())){ %><option value="<%=Html.escape(y)%>" <%=k!=null && y.equals(k.getAcademicYear())?"selected":""%>><%=Html.escape(y)%></option><% } %>
        </select>
      </label>
    </div>
    <label>Tên lớp *
      <input name="name" required maxlength="150" placeholder="Công nghệ thông tin K2026" value="<%=k==null?"":Html.escape(k.getClassName())%>">
    </label>
    <div class="form-actions">
      <button class="btn-primary">Lưu lớp</button>
      <a class="btn" href="../classes">Hủy</a>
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
