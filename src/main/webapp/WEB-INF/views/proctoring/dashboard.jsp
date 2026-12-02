<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8" import="java.util.List,vn.edu.onlineexam.dao.DashboardDao.ExamChoice,static vn.edu.onlineexam.util.Html.escape" %>
<%@ page import="static vn.edu.onlineexam.util.ExamAssets.examAsset" %>
<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Giám sát cuộc thi | DUT Online Exam</title>
<link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css">
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/proctoring-dashboard.css">
<script type="module" src="<%=request.getContextPath()%>/assets/js/live-camera.js"></script>
<script defer src="<%=examAsset(application,"js/proctoring-dashboard.js")%>"></script></head><body>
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
<div id="reports" hidden>
<div class="dashboard-tabs" role="tablist" aria-label="Chế độ giám sát">
<button type="button" role="tab" id="tab-btn-overview" class="dashboard-tab is-active" aria-selected="true" aria-controls="tab-overview">Tổng quan &amp; Lượt thi</button>
<button type="button" role="tab" id="tab-btn-camera" class="dashboard-tab" aria-selected="false" aria-controls="tab-camera">Camera trực tiếp <span id="tab-camera-badge" class="badge badge-neutral">0/4</span></button>
</div>
<div id="tab-overview" role="tabpanel" aria-labelledby="tab-btn-overview">
<section class="card"><h2>Tổng quan</h2><div id="summary" aria-live="polite"></div></section>
<section class="card"><h2>Sinh viên và lượt thi</h2>
<form id="filters"><label>Tên hoặc mã sinh viên<input type="search" name="q" maxlength="150"></label>
<label>Trạng thái lượt<select name="status"></select></label><label>Kết nối<select name="connection"></select></label>
<label>Cảnh báo<select name="warned"><option value="">Tất cả</option><option value="true">Có cảnh báo</option><option value="false">Chưa có cảnh báo</option></select></label>
<label>Sắp xếp<select name="sort"><option value="newest">Mới nhất</option><option value="oldest">Cũ nhất</option><option value="warnings">Nhiều cảnh báo nhất</option><option value="ai">Ưu tiên bất thường AI</option></select></label>
<label>Số dòng/trang<select name="pageSize"><option>20</option><option>50</option><option>100</option></select></label>
<button class="btn">Tìm kiếm</button></form><div id="participants" aria-live="polite"></div></section>
<section class="card"><h2>Sự kiện giám sát gần đây</h2><div id="events" aria-live="polite"></div></section>
</div>
<div id="tab-camera" role="tabpanel" aria-labelledby="tab-btn-camera" hidden>
<section class="card camera-panel">
<div class="camera-header">
<div class="camera-header-copy">
<h2>Camera trực tiếp sinh viên</h2>
<p id="camera-policy-note" class="camera-policy-note">Chỉ mở video theo yêu cầu giảng viên · Tối đa 4 luồng đồng thời · Không thu âm, không ghi hình</p>
</div>
<div class="camera-counters">
<div class="camera-counter"><span>Camera sẵn sàng</span><strong id="camera-ready-count">0</strong></div>
<div class="camera-counter" id="camera-slot-counter"><span>Đang xem trực tiếp</span><strong id="camera-active-count">0 / 4</strong></div>
<button type="button" class="btn camera-stop-all" id="camera-stop-all" hidden>Dừng tất cả</button>
</div>
</div>
<form id="camera-filters" class="camera-filters">
<label>Tên hoặc MSSV<input type="search" name="q" maxlength="150" placeholder="Tìm theo tên hoặc MSSV"></label>
<label>Trạng thái thi<select name="status"></select></label>
<label>Kết nối<select name="connection"></select></label>
<label>Camera &amp; AI<select name="camera">
<option value="">Tất cả</option>
<option value="READY">Camera sẵn sàng</option>
<option value="AI_ALERT">Có bất thường AI</option>
<option value="ISSUE">Camera gián đoạn / chưa bật</option>
</select></label>
<label>Sắp xếp<select name="sort">
<option value="ai" selected>Ưu tiên bất thường AI</option>
<option value="newest">Mới nhất</option>
<option value="warnings">Nhiều cảnh báo nhất</option>
<option value="oldest">Cũ nhất</option>
</select></label>
<label>Ô/trang<select name="pageSize"><option value="8">8</option><option value="12" selected>12</option><option value="24">24</option></select></label>
<div class="camera-filter-actions">
<button type="submit" class="btn btn-primary">Tìm kiếm</button>
<button type="button" class="btn" id="camera-reset">Đặt lại</button>
</div>
</form>
<div id="live-view" class="camera-grid" data-endpoint="<%=request.getContextPath()%>/ws/live" aria-live="polite"></div>
<nav id="camera-pager" class="pager" aria-label="Phân trang camera"></nav>
</section>
</div>
</div>
<dialog id="camera-spotlight" class="camera-spotlight" aria-labelledby="spotlight-title">
<div class="camera-spotlight-shell">
<div class="camera-spotlight-head">
<div class="camera-spotlight-info">
<h3 id="spotlight-title">Camera sinh viên</h3>
<p id="spotlight-meta" class="camera-spotlight-meta"></p>
</div>
<div class="camera-spotlight-actions">
<span id="spotlight-state" class="camera-viewer-badge is-watching">Đang xem</span>
<button type="button" class="btn" id="spotlight-stop">Dừng xem</button>
<button type="button" class="btn btn-primary" id="spotlight-close">Thu nhỏ</button>
</div>
</div>
<div class="camera-spotlight-stage">
<video id="spotlight-video" autoplay muted playsinline></video>
<p id="spotlight-placeholder" class="camera-spotlight-placeholder" hidden></p>
</div>
</div>
</dialog>
</div>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
