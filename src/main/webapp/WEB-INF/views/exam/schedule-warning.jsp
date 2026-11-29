<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb","Trùng lịch thi"); %>
<% if(request.getAttribute("fragmentWarning")==null){ %>
<%@ include file="header.jspf" %>
<% } %>
<div class="card">
  <h1>Trùng thời gian với đề thi khác</h1>
  <% var conflicts=(List<Map<String,Object>>)request.getAttribute("conflicts");
     var labels=Map.of("PUBLIC","Thi công khai","COURSE","Lớp học phần","STUDENT","Cá nhân","CLASS","Lớp hành chính");
     var start=java.time.LocalDateTime.parse(request.getParameter("opens"));
     var end=java.time.LocalDateTime.parse(request.getParameter("closes"));
     var fmt=java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss");
  %>
  <p>Khung giờ bạn chọn: <strong><%=start.format(fmt)%> – <%=end.format(fmt)%> UTC</strong></p>
  <h2><%=conflicts.size()%> lịch trùng</h2>
  <% for(var row:conflicts){
       var opens=(java.time.LocalDateTime)row.get("opens_at");
       var closes=(java.time.LocalDateTime)row.get("closes_at");
       var from=start.isAfter(opens)?start:opens;
       var until=end.isBefore(closes)?end:closes; %>
    <article class="card" style="margin-block:.75rem;overflow-wrap:anywhere">
      <div class="task-card-tags"><span class="badge badge-purple"><%=labels.get(row.get("scope"))%></span>
        <span><%=row.get("affected")%> sinh viên thuộc cả hai lịch</span></div>
      <h3><%=escape(row.get("title"))%></h3>
      <p><%=escape(row.get("subject_code"))%> · <%=escape(row.get("subject_name"))%> · <%=row.get("duration_minutes")%> phút</p>
      <p>Giảng viên: <strong><%=escape(row.get("teacher_name"))%></strong> · Đối tượng: <strong><%=escape(row.get("target_label"))%></strong></p>
      <p>Lịch đã xếp: <%=opens.format(fmt)%> – <%=closes.format(fmt)%> UTC</p>
      <p class="schedule-conflict"><strong>Khoảng trùng:</strong> <%=from.format(fmt)%> – <%=until.format(fmt)%> UTC</p>
    </article>
  <% } %>
  <p>Lịch bạn vừa nhập chưa được lưu. Bạn có thể giữ khung giờ này nếu phù hợp.</p>
  <form data-exam-write method="post" action="exams" class="form-actions">
    <% for(String key:List.of("id","stamp","scope","target","opens","closes","limit","action")){ %>
      <input type="hidden" name="<%=key%>" value="<%=escape(Objects.toString(request.getParameter(key),""))%>">
    <% } %>
    <input type="hidden" name="csrf" value="<%=escape(session.getAttribute("csrf"))%>">
    <button class="btn btn-primary" name="confirmOverlap" value="yes">Vẫn lưu lịch</button>
    <a class="btn" href="exams?id=<%=escape(request.getParameter("id"))%>">Quay lại đề thi</a>
  </form>
</div>
<% if(request.getAttribute("fragmentWarning")==null){ %>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html><% } %>