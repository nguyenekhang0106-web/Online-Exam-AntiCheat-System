<%@ page contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.model.EnrollmentPage,vn.edu.onlineexam.util.Html" %>
<%
  var d=(EnrollmentPage)request.getAttribute("result");
  var q=d.query();
  boolean personal="STUDENT".equals(request.getAttribute("roleLabel"));
  String heading=personal?"Ghi danh của tôi":"Ghi danh sinh viên";
  request.setAttribute("pageCrumb", heading);
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=heading%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="../assets/css/app.css">
  <link rel="stylesheet" href="../assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<div class="page-header">
  <div class="page-header-info">
    <h1><%=heading%></h1>
    <p class="page-subtitle"><%=personal?"Theo dõi các lớp học phần bạn đã ghi danh.":"Theo dõi danh sách và trạng thái ghi danh lớp học phần."%></p>
  </div>
  <% if("ADMIN".equals(request.getAttribute("roleLabel"))){ %>
  <div class="page-actions">
    <a class="btn btn-primary" href="enrollments/new">+ Ghi danh sinh viên</a>
  </div>
  <% } %>
</div>

<div class="filter-card">
  <form id="filters" method="get" class="filters">
    <% if(!personal){ %><label>Mã, tên hoặc email sinh viên
      <input list="student-terms" name="q" maxlength="254" value="<%=Html.escape(q.keyword())%>">
    </label>
    <datalist id="student-terms">
      <% for(String term:d.suggestions()){ %><option value="<%=Html.escape(term)%>"></option><% } %>
    </datalist>
    <% } %>
    <% String selectedCode=q.offeringCode();
       if(q.offering()>0 && selectedCode.isEmpty()){
         for(var hint:d.offeringHints())if(hint.id()==q.offering())selectedCode=hint.code();
       } %>
    <label>Mã lớp học phần
      <input list="offering-codes" name="offeringCode" maxlength="100" placeholder="Tất cả" value="<%=Html.escape(selectedCode)%>">
    </label>
    <datalist id="offering-codes">
      <% for(var hint:d.offeringHints()){ %><option value="<%=Html.escape(hint.code())%>" label="<%=Html.escape(hint.label())%>"></option><% } %>
    </datalist>
    <label>Trạng thái
      <select name="status">
        <option value="">Tất cả</option>
        <% for(String s:new String[]{"ENROLLED","WITHDRAWN","COMPLETED"}){ %><option <%=q.status().equals(s)?"selected":""%>><%=s%></option><% } %>
      </select>
    </label>
    <label>Sắp xếp
      <select name="sort">
        <% for(String[] s:new String[][]{{"name","Tên sinh viên"},{"code","Mã sinh viên"},{"offering","Lớp học phần"},{"enrolled","Ngày ghi danh"}}){ %>
        <% if(personal && (s[0].equals("name") || s[0].equals("code")))continue; %>
        <option value="<%=s[0]%>" <%=q.sort().name().equals(s[0])?"selected":""%>><%=s[1]%></option><% } %>
      </select>
    </label>
    <label>Thứ tự
      <select name="direction">
        <option value="ASC">Tăng</option>
        <option value="DESC" <%=q.descending()?"selected":""%>>Giảm</option>
      </select>
    </label>
    <label>Số dòng
      <input type="number" min="1" max="100" name="size" value="<%=q.size()%>">
    </label>
    <button class="btn-primary">Tìm kiếm</button>
  </form>
</div>

<div class="results-meta"><p style="margin:0"><%=d.total()%> ghi danh phù hợp</p></div>

<% if(d.total()>0){ %>
<div class="results">
  <table>
    <thead>
      <tr>
        <% if(!personal){ %><th>Sinh viên</th><% } %>
        <th>Lớp học phần</th>
        <th>Trạng thái</th>
      </tr>
    </thead>
    <tbody>
    <% for(var r:d.rows()){ %>
      <tr>
        <% if(!personal){ %><td><a class="cell-main" href="enrollments/detail?offering=<%=r.offering()%>&amp;student=<%=r.student()%>"><%=Html.escape(r.name())%></a> <span class="cell-sub">· <%=Html.escape(r.code())%></span></td>
        <% } %><td><% if(personal){ %><a class="cell-main" href="enrollments/detail?offering=<%=r.offering()%>&amp;student=<%=r.student()%>"><% } %>#<%=r.offering()%> · <%=Html.escape(r.subject())%> · <%=Html.escape(r.schoolClass())%><% if(personal){ %></a><% } %></td>
        <td><span class="<%=uiBadge(r.status())%>"><%=Html.escape(r.status())%></span></td>
      </tr>
    <% } %>
    </tbody>
  </table>
</div>
<nav class="pagination" aria-label="Phân trang">
  <p>Trang <%=d.page()%> / <%=d.pages()%></p>
  <div class="pagination-btns">
    <% if(d.page()>1){ %><button class="btn btn-sm" form="filters" name="page" value="<%=d.page()-1%>">← Trang trước</button><% } %>
    <% if(d.page()<d.pages()){ %><button class="btn btn-sm" form="filters" name="page" value="<%=d.page()+1%>">Trang sau →</button><% } %>
  </div>
</nav>
<% } else { %>
<div class="empty-state">Không tìm thấy bản ghi ghi danh phù hợp.</div>
<% } %>

<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
