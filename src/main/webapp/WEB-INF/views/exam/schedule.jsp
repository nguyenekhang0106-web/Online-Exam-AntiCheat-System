<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb", "Lịch thi của tôi"); %>
<%@ include file="header.jspf" %>

<div class="page-header">
  <div class="page-header-info">
    <h1>Lịch thi của tôi</h1>
    <p class="page-subtitle">Lịch thi sắp xếp theo thời điểm mở, mới nhất trước (giờ Việt Nam, UTC+7).</p>
  </div>
  <div class="page-actions">
    <a class="btn" href="attempts">Lịch sử lượt thi</a>
  </div>
</div>

<% boolean studentSchedule=true; %>
<%@ include file="student-list-filters.jspf" %>
<%@ include file="calendar.jspf" %>
<%@ include file="student-list-pagination.jspf" %>

<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
