<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8" import="java.util.List,vn.edu.onlineexam.dao.DashboardDao.ExamChoice,static vn.edu.onlineexam.util.Html.escape" %>
<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Giám sát cuộc thi | Online Exam</title>
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css">
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/proctoring-dashboard.css">
<script type="module" src="<%=request.getContextPath()%>/assets/js/live-camera.js"></script>
<script defer src="<%=request.getContextPath()%>/assets/js/proctoring-dashboard.js"></script></head><body>
<% request.setAttribute("pageCrumb","Giám sát cuộc thi"); %>
<%@ include file="../layout/app-shell-start.jspf" %>
<% var choices=(List<ExamChoice>)request.getAttribute("exams"); long selected=(Long)request.getAttribute("selectedExam"); %>
<div id="monitor" data-base="<%=uiBase%>/proctoring/" data-ws="<%=request.getContextPath()%>/ws/teacher/proctoring/dashboard">
<h1>Giám sát cuộc thi</h1>
<div class="card picker"><label>Đề thi<select id="exam-choice"><option value="">Chọn đề thi</option>
<% for(var item:choices){ %><option value="<%=item.id()%>" data-public="<%=item.publicExam()%>" data-live="<%=item.live()%>" <%=selected==item.id()?"selected":""%>><%=escape(item.title())%> · <%=escape(item.status())%></option><% } %>
</select></label><button class="btn btn-primary" id="refresh" disabled>Làm mới dữ liệu</button>
<div class="rt-meta"><span id="rt-status" class="rt-status" role="status" aria-live="polite" hidden></span><span id="rt-stale" class="rt-stale" hidden>Dữ liệu có thể đã cũ</span><span id="updated" role="status"></span></div></div>
<p id="choose-help"><%=choices.isEmpty()?"Bạn chưa có đề thi để giám sát.":"Chọn một đề thi để xem tình hình làm bài."%></p>
<section id="live-view" data-endpoint="<%=request.getContextPath()%>/ws/live" hidden><h2>Camera trực tiếp</h2><p role="status"></p><video autoplay muted playsinline width="320"></video><button type="button">Dừng xem</button></section>
<div id="reports" hidden>
<section class="card"><h2>Tổng quan</h2><div id="summary" aria-live="polite"></div></section>
<section class="card"><h2>Sinh viên và lượt thi</h2>
<form id="filters"><label>Tên hoặc mã sinh viên<input type="search" name="q" maxlength="150"></label>
<label>Trạng thái lượt<select name="status"></select></label><label>Kết nối<select name="connection"></select></label>
<label>Cảnh báo<select name="warned"><option value="">Tất cả</option><option value="true">Có cảnh báo</option><option value="false">Chưa có cảnh báo</option></select></label>
<label>Sắp xếp<select name="sort"><option value="newest">Mới nhất</option><option value="oldest">Cũ nhất</option><option value="warnings">Nhiều cảnh báo nhất</option></select></label>
<label>Số dòng/trang<select name="pageSize"><option>20</option><option>50</option><option>100</option></select></label>
<button class="btn">Tìm kiếm</button></form><div id="participants" aria-live="polite"></div></section>
<section class="card"><h2>Sự kiện giám sát gần đây</h2><div id="events" aria-live="polite"></div></section>
</div></div>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
