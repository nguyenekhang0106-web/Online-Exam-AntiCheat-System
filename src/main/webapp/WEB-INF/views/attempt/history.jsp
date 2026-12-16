<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb", "Lịch sử lượt thi"); %>
<%@ include file="../exam/header.jspf" %>
<%@ page import="vn.edu.onlineexam.service.AttemptService.*" %>

<div class="page-header" data-exam-ended>
  <div class="page-header-info">
    <h1>Lịch sử lượt thi</h1>
    <% if("STUDENT".equals(request.getAttribute("roleLabel"))){ %><a href="<%=request.getContextPath()%>/student/proctoring/warnings">Nhắc nhở trong lượt thi</a><% } %>
    <p class="page-subtitle">Theo dõi trạng thái các lượt làm bài và điểm số đã công bố.</p>
  </div>
  <% if("STUDENT".equals(request.getAttribute("roleLabel"))){ %>
  <div class="page-actions">
    <% if(Boolean.TRUE.equals(request.getAttribute("focusedExam"))){ %>
    <a class="btn btn-primary" data-return-main href="schedule" target="_top">Quay về cửa sổ chính</a>
    <% } else { %><a class="btn btn-primary" href="schedule">Xem lịch thi</a><% } %>
  </div>
  <% } %>
</div>

<% boolean studentSchedule=false; %>
<%@ include file="../exam/student-list-filters.jspf" %>

<%
  var history=(List<Map<String,Object>>)request.getAttribute("history");
  boolean student="STUDENT".equals(request.getAttribute("roleLabel"));
  if(history.isEmpty()){ %>
  <div class="empty-state"><%=student?"Không có lượt thi phù hợp.":"Chưa có lượt thi."%></div>
<% } else if(!student){
   var exams=new LinkedHashMap<Object,List<Map<String,Object>>>();
   for(var attempt:history) exams.computeIfAbsent(attempt.get("exam_id"), key->new ArrayList<>()).add(attempt); %>
<div class="attempt-list">
<% for(var entry:exams.entrySet()){
   var attempts=entry.getValue();
   var examId=entry.getKey();
   var title=attempts.get(0).get("title");
   long count=attempts.stream().map(row->row.get("student_id")).distinct().count(); %>
  <article>
    <h2><%=escape(title)%></h2>
    <p class="cell-sub"><%=count%> sinh viên · <%=attempts.size()%> lượt thi</p>
    <button class="btn btn-primary btn-sm" type="button" data-history-dialog="exam-<%=examId%>" aria-haspopup="dialog">Xem danh sách sinh viên</button>
    <dialog class="history-dialog" id="exam-<%=examId%>" aria-labelledby="exam-title-<%=examId%>">
      <header><h2 id="exam-title-<%=examId%>"><%=escape(title)%></h2><form method="dialog"><button class="btn" autofocus>Đóng</button></form></header>
      <div class="history-scroll" tabindex="0" aria-label="Danh sách lượt thi">
        <table><thead><tr><th>Sinh viên</th><th>Lớp hành chính hiện tại</th><th>Lượt thi</th><th>Thời gian (UTC+7)</th><th>Điểm và kết quả</th></tr></thead>
        <tbody><% for(var a:attempts){ %><tr>
          <td><strong><%=escape(a.get("full_name"))%></strong><small><%=escape(a.get("user_code"))%></small><small><%=escape(a.get("email"))%></small></td>
          <td><%=escape(Objects.requireNonNullElse(a.get("current_classes"),"Chưa có lớp"))%></td>
          <td>Lượt <%=a.get("attempt_no")%><small><%=escape(a.get("status"))%></small></td>
          <td>Bắt đầu: <%=vn.edu.onlineexam.util.VietnamTime.display(a.get("started_at"))%><small>Nộp: <%=vn.edu.onlineexam.util.VietnamTime.display(a.get("submitted_at"),"Chưa nộp")%></small></td>
          <td><% if(a.get("score")!=null){ %><strong><%=a.get("score")%> / <%=a.get("maximum")%></strong>
            <small><%=a.get("percentage")%>% · <%=Set.of("true","1").contains(a.get("passed").toString())?"Đạt":"Chưa đạt"%></small>
            <% if("1".equals(a.get("chosen").toString())){ %><small>Kết quả được chọn</small><% } %>
          <% } else { %>Chưa có điểm được phép hiển thị.<% } %></td>
        </tr><% } %></tbody></table>
      </div>
    </dialog>
  </article>
<% } %>
</div><% } else { %>
<div class="attempt-list">
<% for(var a:history){ %>
  <article>
    <div class="task-card-tags">
      <span class="<%=uiBadge(a.get("status"))%>"><%=escape(a.get("status"))%></span>
      <% if(a.get("score")!=null){
         boolean passed=Set.of("true","1").contains(a.get("passed").toString()); %>
        <span class="<%=passed?"badge badge-green":"badge badge-red"%>"><%=passed?"Đạt":"Chưa đạt"%></span>
        <% if("1".equals(a.get("chosen").toString())){ %><span class="badge badge-purple">Kết quả được chọn</span><% } %>
      <% } %>
    </div>
    <h2 style="font-size:1.05rem;margin-bottom:.35rem"><%=escape(a.get("title"))%></h2>
    <p class="cell-sub" style="margin-bottom:.65rem">
      Lượt <%=a.get("attempt_no")%> · <%=vn.edu.onlineexam.util.VietnamTime.display(Objects.requireNonNullElse(a.get("submitted_at"),a.get("started_at")))%>
    </p>
    <% if(a.get("score")!=null){ %>
      <p class="result-score">
        Điểm <strong><%=escape(a.get("score"))%></strong>
        <span>/ <%=escape(a.get("maximum"))%> · <%=escape(a.get("percentage"))%>%</span>
      </p>
    <% } else if(student && "IN_PROGRESS".equals(a.get("status"))){ %>
      <a class="btn btn-primary btn-sm" href="?action=take&amp;id=<%=a.get("id")%>">Mở lượt thi</a>
    <% } else { %>
      <p class="cell-sub" style="margin-bottom:0">Chưa có điểm được phép hiển thị.</p>
    <% } %>
    <% if(student && "1".equals(String.valueOf(a.get("allow_review")))){ %>
    <a class="btn btn-primary btn-sm" target="_top" href="?action=review&amp;id=<%=a.get("id")%>">Xem lại bài thi</a>
    <% } %>
    <button type="button" class="btn btn-sm" data-history-dialog="attempt-<%=a.get("id")%>" aria-haspopup="dialog">Xem chi tiết lượt thi</button>
    <dialog class="history-dialog" id="attempt-<%=a.get("id")%>" aria-labelledby="attempt-title-<%=a.get("id")%>">
      <header><h2 id="attempt-title-<%=a.get("id")%>"><%=escape(a.get("title"))%> · Lượt <%=a.get("attempt_no")%></h2><form method="dialog"><button class="btn" autofocus>Đóng</button></form></header>
      <dl class="detail-grid">
        <div><dt>Họ tên sinh viên</dt><dd><%=escape(a.get("full_name"))%></dd></div>
        <div><dt>Mã sinh viên</dt><dd><%=escape(a.get("user_code"))%></dd></div>
        <div><dt>Email</dt><dd><%=escape(a.get("email"))%></dd></div>
        <div><dt>Lớp hành chính hiện tại</dt><dd><%=escape(Objects.requireNonNullElse(a.get("current_classes"),"Chưa có lớp"))%></dd></div>
        <div><dt>Bắt đầu (UTC+7)</dt><dd><%=vn.edu.onlineexam.util.VietnamTime.display(a.get("started_at"))%></dd></div>
        <div><dt>Nộp bài (UTC+7)</dt><dd><%=vn.edu.onlineexam.util.VietnamTime.display(a.get("submitted_at"),"Chưa nộp")%></dd></div>
        <div><dt>Điểm đạt được</dt><dd>
          <% if(a.get("score")!=null){ %>
            <%=escape(a.get("score"))%> / <%=escape(a.get("maximum"))%> (<%=escape(a.get("percentage"))%>%)
          <% } else { %>Chưa có điểm được phép hiển thị.<% } %>
        </dd></div>
      </dl>
    </dialog>
  </article>
<% } %>
</div>
<% } %>

<%@ include file="../exam/student-list-pagination.jspf" %>
<%@ include file="../layout/app-shell-end.jspf" %>
<script>
for (const button of document.querySelectorAll("[data-history-dialog]")) {
  button.addEventListener("click", () => document.getElementById(button.dataset.historyDialog).showModal());
}
</script>
</body>
</html>
