<%@ page contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.model.ClassDirectory,vn.edu.onlineexam.model.ClassDirectory.Member,vn.edu.onlineexam.model.bean.academic.SchoolClass,vn.edu.onlineexam.util.Html" %>
<%
  var k=(SchoolClass)request.getAttribute("schoolClass");
  var d=(ClassDirectory<?>)request.getAttribute("result");
  var q=d.query();
  boolean admin="ADMIN".equals(request.getAttribute("roleLabel")), active=k.getStatus().equals("ACTIVE");
  request.setAttribute("pageCrumb", "Chi tiết lớp hành chính");
  boolean partial="crud-form".equals(request.getHeader("X-Partial-Update"));
%>
<% if(!partial){ %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Thành viên lớp | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="../../assets/css/app.css">
  <link rel="stylesheet" href="../../assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<a class="back-link" href="../classes">← Danh sách lớp</a>
<% } %>
<div data-crud-region="class-detail" data-crud-part="header">
<div class="page-header">
  <div class="page-header-info">
    <h1><%=Html.escape(k.getClassName())%></h1>
    <div class="inline-meta">
      <span class="badge badge-purple"><%=Html.escape(k.getClassCode())%></span>
      <span><%=Html.escape(k.getAcademicYear())%></span>
      <span class="<%=uiBadge(k.getStatus())%>"><%=Html.escape(k.getStatus())%></span>
    </div>
  </div>
  <% if(admin){ %>
  <div class="page-actions">
    <a class="btn btn-primary" href="edit?id=<%=k.getId()%>">Sửa lớp</a>
    <% if(!k.getStatus().equals("ARCHIVED")){ %>
    <details class="confirm-box">
      <summary>Lưu trữ lớp</summary>
      <div class="confirm-panel">
        <form data-crud-write method="post" action="archive">
          <%@ include file="class-token.jspf" %>
          <p style="font-size:.85rem">Xác nhận lưu trữ lớp hành chính này?</p>
          <button class="btn btn-sm btn-danger">Xác nhận lưu trữ</button>
        </form>
      </div>
    </details>
    <% } %>
  </div>
  <% } %>
</div>
</div>

<% if(!partial){ %>
<% if(request.getAttribute("notice")!=null){ %><p role="status"><%=Html.escape(request.getAttribute("notice"))%></p><% } %>

<div class="card">
  <div class="card-header">
    <h2 class="card-title">Thành viên lớp</h2>
  </div>
<% } %>

  <div data-crud-region="class-detail" data-crud-part="join">
  <% if(admin && active){ %>
  <form data-crud-write data-form-key="class-join" class="filters" method="post" action="membership" style="margin-bottom:1rem;padding-bottom:1rem;border-bottom:1px solid var(--border-subtle)">
    <%@ include file="class-token.jspf" %>
    <label>Mã sinh viên
      <input id="student-code" autocomplete="off" value="<%=Html.escape(java.util.Objects.toString(request.getAttribute("submittedCode"),""))%>" <%=request.getAttribute("joinError")!=null?"aria-invalid=\"true\" aria-describedby=\"student-code-error\" autofocus":""%> required list="eligible-students" maxlength="30" name="studentCode" placeholder="Nhập mã hoặc tên để chọn sinh viên">
    </label>
    <% if(request.getAttribute("joinError")!=null){ %>
      <p id="student-code-error" class="alert alert-danger" role="alert"><%=Html.escape(request.getAttribute("joinError"))%></p>
    <% } %>
    <datalist id="eligible-students">
      <% for(var candidate:((java.util.Map<String,String>)request.getAttribute("candidates")).entrySet()){ %>
        <option value="<%=Html.escape(candidate.getKey())%>" label="<%=Html.escape(candidate.getValue())%>"></option>
      <% } %>
    </datalist>
    <button class="btn-primary" name="action" value="join">+ Thêm thành viên</button>
  </form>
  <% } %>
  </div>

<% if(!partial){ %>
  <%@ include file="class-filters.jspf" %>
</div>
<% } %>

<div data-crud-region="class-detail" data-crud-part="roster">
<% if(d.rows().isEmpty()){ %>
  <div class="empty-state">Không tìm thấy thành viên.</div>
<% } else { %>
<div class="results">
  <table class="class-roster">
    <thead>
      <tr>
        <th>Sinh viên</th>
        <th>Trạng thái</th>
        <th>Gia nhập (UTC+7)</th>
        <th>Rời lớp (UTC+7)</th>
        <% if(admin){ %><th>Thao tác</th><% } %>
      </tr>
    </thead>
    <tbody>
    <% for(Object item:d.rows()){ var m=(Member)item; boolean leave=m.status().equals("ACTIVE"); %>
      <tr data-row-key="<%=m.studentId()%>">
        <td><span class="cell-main"><%=Html.escape(m.name())%></span> <span class="cell-sub">· <%=Html.escape(m.code())%></span></td>
        <td><span class="<%=uiBadge(m.status())%>"><%=Html.escape(m.status())%></span></td>
        <td class="cell-sub"><%=vn.edu.onlineexam.util.VietnamTime.display(m.joined())%></td>
        <td class="cell-sub"><%=vn.edu.onlineexam.util.VietnamTime.display(m.left())%></td>
        <% if(admin){ %>
        <td>
          <% if(leave || active){ %>
          <form data-crud-write method="post" action="membership" style="margin:0">
            <%@ include file="class-token.jspf" %>
            <input type="hidden" name="student" value="<%=m.studentId()%>">
            <button class="btn btn-sm <%=leave?"btn-danger":"btn-success"%>" name="action" value="<%=leave?"leave":"rejoin"%>"><%=leave?"Đánh dấu rời lớp":"Tái gia nhập"%></button>
          </form>
          <% } %>
        </td>
        <% } %>
      </tr>
    <% } %>
    </tbody>
  </table>
</div>
<% } %>

<%@ include file="class-paging.jspf" %>
</div>
<% if(!partial){ %>
<script defer src="<%=request.getContextPath()%>/assets/js/async-form.js"></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
<% } %>
