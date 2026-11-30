<%@ page pageEncoding="UTF-8" import="java.util.*,static vn.edu.onlineexam.util.Html.escape" %>
<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Nhắc nhở trong lượt thi</title><link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css"></head><body>
<% request.setAttribute("pageCrumb","Nhắc nhở trong lượt thi"); %>
<%@ include file="../layout/app-shell-start.jspf" %>
<h1>Nhắc nhở trong lượt thi</h1>
<% var warnings=(List<Map<String,Object>>)request.getAttribute("warnings");
if(warnings.isEmpty()){ %><p>Chưa có nhắc nhở.</p><% }
for(var w:warnings){ %><article class="card"><h2><%=escape(w.get("title"))%></h2>
<p><%=escape(w.get("full_name"))%> · <%=escape(w.get("user_code"))%> · Lượt #<%=w.get("attempt_id")%></p>
<p><%=escape(w.get("rule_code"))%> · <%=w.get("observed_count")%> lần · Giới hạn <%=w.get("applied_limit")%> lần</p>
<p><%=vn.edu.onlineexam.util.VietnamTime.display(w.get("created_at"))%> · Sự kiện #<%=w.get("source_event_id")%></p></article><% }
int number=(Integer)request.getAttribute("pageNumber");
if(number>1){ %><a href="?page=<%=number-1%>">Trang trước</a><% }
if(Boolean.TRUE.equals(request.getAttribute("more"))){ %><a href="?page=<%=number+1%>">Trang sau</a><% } %>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
