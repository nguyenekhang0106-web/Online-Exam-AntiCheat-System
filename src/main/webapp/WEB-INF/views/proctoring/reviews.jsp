<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8"
    import="java.util.*,vn.edu.onlineexam.dao.ViolationReviewDao.ReviewFilter,vn.edu.onlineexam.dao.ViolationReviewDao.ReviewPage,static vn.edu.onlineexam.util.Html.escape" %>
<!doctype html>
<html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Xem xét lượt thi | DUT Online Exam</title>
<link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
<link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css">
<style>
.review-filter { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,210px),1fr)); gap:14px; align-items:end }
.review-search { grid-column:1/-1 }
.review-actions { display:flex; flex-wrap:wrap; align-items:center; gap:10px }
.review-list { display:grid; gap:12px }
.review-list article { border-inline-start:4px solid var(--primary,#675bd3); overflow-wrap:anywhere }
.review-list .counts { display:flex; flex-wrap:wrap; gap:16px }
.review-list .counts span { white-space:nowrap }
.pending-badge { background:#e74c3c; color:#fff; padding:2px 8px; border-radius:4px; font-size:0.85em }
.done-badge { background:#27ae60; color:#fff; padding:2px 8px; border-radius:4px; font-size:0.85em }
</style></head><body>
<% request.setAttribute("pageCrumb","Xem xét lượt thi"); %>
<%@ include file="../layout/app-shell-start.jspf" %>
<% var f = (ReviewFilter) request.getAttribute("filter");
   var result = (ReviewPage) request.getAttribute("result");
   int pageNum = (Integer) request.getAttribute("pageNumber");
   int pageSize = (Integer) request.getAttribute("pageSize");
   String roleBase = String.valueOf(request.getAttribute("roleLabel")).toLowerCase(java.util.Locale.ROOT);
%>
<div class="page-header"><h1>Xem xét lượt thi</h1>
<a href="events">Lịch sử giám sát</a> <% if("teacher".equals(roleBase)){ %><a href="warnings">Lịch sử nhắc nhở</a><% } %></div>

<form class="card review-filter" method="get" id="review-filter">
<label class="review-search">Tìm theo đề thi hoặc sinh viên
<input type="search" name="q" autocomplete="off" placeholder="Nhập tên đề, mã hoặc họ tên sinh viên" value="<%=escape(f.query()==null?"":f.query())%>"></label>
<label>Trạng thái review<select name="status">
<option value="">Tất cả</option>
<option value="pending" <%="pending".equals(f.reviewStatus())?"selected":""%>>Chưa xem xét</option>
<option value="reviewed" <%="reviewed".equals(f.reviewStatus())?"selected":""%>>Đã xem xét</option>
</select></label>
<label>ID lượt thi<input type="number" min="1" name="attempt" value="<%=f.attemptId()==null?"":f.attemptId()%>"></label>
<label>Mã sinh viên<input type="search" name="studentCode" autocomplete="off" value="<%=escape(f.studentCode()==null?"":f.studentCode())%>"></label>
<input type="hidden" name="size" value="<%=pageSize%>">
<div class="review-actions"><button class="btn btn-primary">Tìm kiếm</button><a href="reviews">Xóa bộ lọc</a></div>
</form>

<h2><%=result.count()%> lượt thi có sự kiện</h2>
<div class="review-list">
<% if (result.rows().isEmpty()) { %><div class="empty-state">Chưa có lượt thi nào trong phạm vi đang xem.</div><% } %>
<% for (var row : result.rows()) {
    long pending = ((Number) row.get("pending_count")).longValue();
    long reviewed = ((Number) row.get("review_count")).longValue();
%>
<article class="card">
<h3><%=escape(row.get("title"))%></h3>
<p><strong><%=escape(row.get("full_name"))%></strong> · <%=escape(row.get("user_code"))%> · Lượt #<%=row.get("attempt_id")%></p>
<div class="counts">
<span>Sự kiện: <%=row.get("event_count")%></span>
<span>Cảnh báo: <%=row.get("warning_count")%></span>
<span>Đã review: <%=reviewed%></span>
<% if (pending > 0) { %><span class="pending-badge">Chưa xem: <%=pending%></span><% }
   else { %><span class="done-badge">Đã xem xét</span><% } %>
</div>
<p>Trạng thái: <span class="<%=uiBadge(row.get("attempt_status"))%>"><%=escape(row.get("attempt_status"))%></span>
 · Bắt đầu: <%=vn.edu.onlineexam.util.VietnamTime.display(row.get("started_at"))%></p>
<div class="review-actions" style="margin-top:8px">
<a class="btn btn-primary" href="reviews/detail?attempt=<%=row.get("attempt_id")%>">Xem chi tiết</a>
</div></article>
<% } %>
</div>

<nav class="review-actions" aria-label="Trang kết quả">
<% if (pageNum > 1) { %><button form="review-filter" name="page" value="<%=pageNum-1%>">Trang trước</button><% } %>
<% if (pageNum > 1 || result.count() > pageSize) { %>Trang <%=pageNum%><% } %>
<% if ((long) pageNum * pageSize < result.count()) { %><button form="review-filter" name="page" value="<%=pageNum+1%>">Trang sau</button><% } %>
</nav>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
