<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8" import="vn.edu.onlineexam.dao.ProctoringEventDao.Filter,vn.edu.onlineexam.dao.ProctoringEventDao.Page,static vn.edu.onlineexam.util.Html.escape" %>
<!doctype html>
<html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Lịch sử giám sát | DUT Online Exam</title>
<link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css">
<style>
.event-filter { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,210px),1fr)); gap:14px; align-items:end }
.event-search { grid-column:1/-1 }
.event-actions,.event-meta { display:flex; flex-wrap:wrap; align-items:center; gap:10px }
.event-list { display:grid; gap:12px }
.event-list article { border-inline-start:4px solid var(--primary,#675bd3); overflow-wrap:anywhere }
.event-list h3 { margin:8px 0 }
.event-list details { margin-top:12px }
.event-list summary { cursor:pointer }
</style></head><body>
<% request.setAttribute("pageCrumb","Lịch sử giám sát"); %>
<%@ include file="../layout/app-shell-start.jspf" %>
<% var f=(Filter)request.getAttribute("filter");
   var result=(Page)request.getAttribute("result"); %>
<div class="page-header"><h1>Lịch sử giám sát</h1><% if("TEACHER".equals(request.getAttribute("roleLabel")) || "ADMIN".equals(request.getAttribute("roleLabel"))){ %><a href="reviews">Xem xét lượt thi</a><% } %> <% if("TEACHER".equals(request.getAttribute("roleLabel"))){ %><a href="dashboard">Giám sát cuộc thi</a><a href="warnings">Lịch sử nhắc nhở</a><% } %></div>
<form class="card event-filter" method="get" id="event-filter">
<input type="hidden" name="timeZone" value="VN">
<label class="event-search">Tìm theo đề thi hoặc sinh viên
<input type="search" name="q" list="event-search-options" autocomplete="off" placeholder="Nhập tên đề, mã hoặc họ tên sinh viên" value="<%=escape(f.query()==null?"":f.query())%>"></label>
<datalist id="event-search-options">
<% var terms=new java.util.LinkedHashSet<String>();
   for(var exam:result.exams()) terms.add((String)exam.get("title"));
   for(var student:result.students()){
       terms.add((String)student.get("full_name"));
       terms.add((String)student.get("user_code"));
   }
   for(String term:terms){ if(term!=null && !term.isBlank()){ %>
<option value="<%=escape(term)%>"></option>
<% }} %></datalist>
<label>Loại sự kiện<select name="code"><option value="">Tất cả sự kiện</option>
<% String[][] types={{"NO_FACE","Không thấy khuôn mặt"},{"MULTIPLE_FACES","Nhiều khuôn mặt"},{"CAMERA_READY","Camera sẵn sàng / khôi phục"},{"CAMERA_OFF","Camera đã tắt"},{"CAMERA_INTERRUPTED","Camera gián đoạn"},{"AI_UNAVAILABLE","AI không khả dụng"},{"TAB_HIDDEN","Ẩn trang thi"},{"WINDOW_BLUR","Rời cửa sổ thi"},{"FULLSCREEN_EXIT","Thoát toàn màn hình"},{"COPY_ATTEMPT","Sao chép"},{"CUT_ATTEMPT","Cắt nội dung"},{"PASTE_ATTEMPT","Dán nội dung"},{"CONNECTION_LOST","Mất kết nối"},{"CONNECTION_RESTORED","Khôi phục kết nối"},{"HEARTBEAT_TIMEOUT","Quá hạn tín hiệu"},{"SESSION_REVOKED","Thu hồi phiên"},{"SESSION_EXPIRED","Hết hạn phiên"},{"SESSION_ACCESS_CHANGED","Thay đổi quyền"},{"KEYBOARD_SHORTCUT","Phím tắt giới hạn"},{"PAGE_RELOAD","Tải lại trang thi"},{"CONCURRENT_TAB_DETECTED","Nhiều cửa sổ cùng phiên"},{"CONCURRENT_SESSION_DETECTED","Nhiều phiên đăng nhập"}};
for(var t:types){ %><option value="<%=t[0]%>" <%=t[0].equals(f.code())?"selected":""%>><%=t[1]%></option><% } %></select></label>
<label>Nguồn<select name="source"><option value="">Tất cả nguồn</option>
<% for(var source:new String[]{"BROWSER","SERVER","DERIVED"}){ %><option <%=source.equals(f.source())?"selected":""%>><%=source%></option><% } %></select></label>
<label>Từ (UTC+7)<input type="datetime-local" step="any" name="from" value="<%=vn.edu.onlineexam.util.VietnamTime.input(f.from())%>"></label>
<label>Đến trước (UTC+7)<input type="datetime-local" step="any" name="until" value="<%=vn.edu.onlineexam.util.VietnamTime.input(f.until())%>"></label>
<label>ID lượt thi<input type="number" min="1" name="attempt" value="<%=f.attempt()==null?"":f.attempt()%>"></label>
<label>Mã sinh viên<input type="search" name="studentCode" list="event-student-codes" autocomplete="off" placeholder="Nhập hoặc chọn mã sinh viên" value="<%=escape(f.studentCode()==null?"":f.studentCode())%>"></label>
<datalist id="event-student-codes">
<% for(var student:result.students()){ if(student.get("user_code")!=null){ %>
<option value="<%=escape(student.get("user_code"))%>" label="<%=escape(student.get("full_name"))%>"></option>
<% }} %></datalist>
<label>Thứ tự<select name="sort"><option value="newest">Mới nhất</option><option value="oldest" <%=f.oldest()?"selected":""%>>Cũ nhất</option></select></label>
<% if(f.id()!=null){ %><input type="hidden" name="id" value="<%=f.id()%>"><% } %>
<input type="hidden" name="size" value="<%=f.size()%>">
<div class="event-actions"><button class="btn btn-primary">Tìm kiếm</button><a href="events">Xóa bộ lọc</a></div></form>
<h2><%=result.count()%> sự kiện phù hợp</h2>
<div class="event-list">
<% if(result.rows().isEmpty()){ %><div class="empty-state">Chưa có sự kiện trong phạm vi đang xem.</div><% } %>
<% for(var event:result.rows()){ %><article class="card">
<div class="event-meta"><span class="badge badge-purple"><%=escape(event.get("event_code"))%></span>
<span class="badge"><%=escape(event.get("severity"))%></span><span><%=vn.edu.onlineexam.util.VietnamTime.display(event.get("server_received_at"))%></span></div>
<h3><%=escape(event.get("title"))%></h3><p><strong><%=escape(event.get("full_name"))%></strong> · <%=escape(event.get("user_code"))%> · Lượt #<%=event.get("attempt_id")%></p><p><%=java.util.Map.ofEntries(
java.util.Map.entry("TAB_HIDDEN", "Trang thi chuyển sang trạng thái ẩn."),
java.util.Map.entry("WINDOW_BLUR", "Cửa sổ thi mất focus trong khi trang còn hiển thị."),
java.util.Map.entry("FULLSCREEN_EXIT", "Trang thi vừa thoát chế độ toàn màn hình."),
java.util.Map.entry("COPY_ATTEMPT", "Trình duyệt phát hiện thao tác sao chép trong câu hỏi."),
java.util.Map.entry("CUT_ATTEMPT", "Trình duyệt phát hiện thao tác cắt trong câu hỏi."),
java.util.Map.entry("PASTE_ATTEMPT", "Trình duyệt phát hiện thao tác dán trong câu hỏi."),
java.util.Map.entry("CONNECTION_LOST", "Trình duyệt báo mất kết nối."),
java.util.Map.entry("HEARTBEAT_TIMEOUT", "Đã qua ngưỡng 90 giây kể từ liên lạc cuối của phiên."),
java.util.Map.entry("SESSION_REVOKED", "Máy chủ xác nhận phiên đăng nhập đã bị thu hồi."),
java.util.Map.entry("SESSION_ACCESS_CHANGED", "Tài khoản hoặc quyền sinh viên của phiên đã thay đổi."),
java.util.Map.entry("SESSION_EXPIRED", "Máy chủ xác nhận phiên đăng nhập đã hết hạn."),
java.util.Map.entry("KEYBOARD_SHORTCUT", "Trình duyệt nhận được tổ hợp phím nằm trong chính sách của đề."),
java.util.Map.entry("PAGE_RELOAD", "Navigation Timing xác định trang thi vừa được tải lại."),
java.util.Map.entry("CONCURRENT_TAB_DETECTED", "Máy chủ đã chặn một cửa sổ khác thuộc cùng phiên đăng nhập."),
java.util.Map.entry("CONCURRENT_SESSION_DETECTED", "Hai phiên đăng nhập khác nhau đã liên lạc gần nhau trong cùng lượt thi."),
java.util.Map.entry("CONNECTION_RESTORED", "SERVER".equals(event.get("source")) ? "Máy chủ đã nhận lại heartbeat của phiên." : "Trình duyệt báo kết nối trở lại.")
).getOrDefault(String.valueOf(event.get("event_code")), "Tín hiệu do trình duyệt báo cáo.")%></p>
<p><strong>Đánh giá theo lượt:</strong> <%=escape(event.get("assessment"))%></p>
<% if("FORCED_SUBMITTED".equals(event.get("attempt_state"))){ %><p>Kết thúc theo ngưỡng · <%=event.get("warning_count")%> cảnh báo · Điểm gốc <%=event.get("raw_score")%> · Trừ <%=event.get("penalty_score")%> · Cuối <%=event.get("total_score")%> · <a href="reviews/detail?attempt=<%=event.get("attempt_id")%>">Xem cảnh báo kích hoạt #<%=event.get("trigger_warning_id")%></a></p><% } %>
<details><summary>Chi tiết sự kiện</summary>
<p>Sự kiện #<%=escape(event.get("id"))%> · <%=escape(event.get("observations"))%> bản ghi cùng mã và nguồn trong lượt.</p>
<p>Mẫu khi công bố đề: <%=escape(vn.edu.onlineexam.util.PolicyLabels.display(event.get("policy_name")))%></p>
<p>Nguồn ghi nhận: <%=escape(event.get("source"))%> · Thời điểm phía sinh viên (UTC+7): <%=vn.edu.onlineexam.util.VietnamTime.display(event.get("client_occurred_at"))%></p>
<p><%=java.util.Set.of("true","1").contains(String.valueOf(event.get("reviewed")))?"Đã xem xét":"Chưa xem xét"%></p></details></article><% } %></div>
<nav class="event-actions" aria-label="Trang kết quả">
<% if(f.page()>1){ %><button form="event-filter" name="page" value="<%=f.page()-1%>">Trang trước</button><% } %>
<% if(f.page()>1 || result.count()>f.size()){ %>Trang <%=f.page()%><% } %>
<% if((long)f.page()*f.size()<result.count()){ %><button form="event-filter" name="page" value="<%=f.page()+1%>">Trang sau</button><% } %></nav>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
