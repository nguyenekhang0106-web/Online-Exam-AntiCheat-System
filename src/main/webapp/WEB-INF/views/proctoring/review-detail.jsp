<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8"
    import="java.util.*,vn.edu.onlineexam.service.ReviewService.AttemptDetail,vn.edu.onlineexam.dao.ProctoringEventDao,vn.edu.onlineexam.service.ProctoringService,static vn.edu.onlineexam.util.Html.escape" %>
<%
    var detail = (AttemptDetail) request.getAttribute("detail");
    var attempt = detail.attempt();
    var events = detail.events();
    var warnings = detail.warnings();
    var reviews = detail.reviews();
    int eventPage=(Integer)request.getAttribute("eventPage");
    boolean isTeacher = "TEACHER".equals(request.getAttribute("roleLabel"));
    String ctx = request.getContextPath();
    boolean partial = "crud-form".equals(request.getHeader("X-Partial-Update"));

    // Build a set of event IDs that already have reviews
    var reviewedEventIds = new java.util.HashSet<Long>();
    var warningEventIds = new java.util.HashSet<Long>();
    for(var warning:warnings){
        Object sourceId=warning.get("source_event_id");
        if(sourceId instanceof Number)warningEventIds.add(((Number)sourceId).longValue());
    }
    for (var rv : reviews) {
        Object eid = rv.get("related_event_id");
        if (eid != null) reviewedEventIds.add(((Number) eid).longValue());
    }
%>
<% if (!partial) { %>
<!doctype html>
<html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Chi tiết xem xét lượt thi | DUT Online Exam</title>
<link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
<%@ include file="../layout/theme-head.jspf" %>
<style>
.detail-section { margin-bottom:24px }
.detail-section h2 { border-bottom:2px solid var(--primary,#675bd3); padding-bottom:6px; margin-bottom:12px }
.event-card { border-inline-start:4px solid var(--primary,#675bd3); margin-bottom:10px; padding:12px; overflow-wrap:anywhere }
.event-card.reviewed { border-color:#237a35 }
.event-card.pending { border-color:var(--red-solid) }
.review-form { margin-top:10px; padding:10px; background:var(--bg-subtle); border-radius:6px }
.review-form label { display:block; margin-bottom:8px }
.review-form select, .review-form textarea { width:100%; max-width:400px; box-sizing:border-box }
.review-form textarea { height:80px; resize:vertical }
.review-history { margin-top:8px; padding:8px; background:var(--bg-hover); border-radius:4px; overflow-wrap:anywhere }
.meta-grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,200px),1fr)); gap:8px 16px }
.meta-grid dt { font-weight:600; font-size:0.85em; color:var(--text-muted) }
.meta-grid dd { margin:0 0 8px }
.saved-msg { background:#237a35; color:#fff; padding:8px 16px; border-radius:4px; margin-bottom:12px }
.warning-card { border-inline-start:4px solid #e67e22; margin-bottom:10px; padding:12px }
</style></head><body>
<% request.setAttribute("pageCrumb","Chi tiết xem xét"); %>
<%@ include file="../layout/app-shell-start.jspf" %>

<% if (request.getParameter("saved") != null) { %>
<div class="saved-msg" role="status">Quyết định review đã được lưu thành công.</div>
<% } %>

<div class="page-header">
<h1>Xem xét lượt thi #<%=attempt.get("attempt_id")%></h1>
<% if (isTeacher) { %>
<a href="<%=ctx%>/teacher/proctoring/dashboard?examId=<%=attempt.get("exam_id")%>">← Quay lại giám sát cuộc thi</a>
<% } else { %>
<a href="<%=ctx%>/admin/proctoring/reviews">← Quay lại danh sách</a>
<% } %>
</div>

<%-- ═══ Attempt Info ═══ --%>
<div class="detail-section">
<h2>Thông tin lượt thi</h2>
<dl class="meta-grid">
<% if("FORCED_SUBMITTED".equals(attempt.get("status"))){ %>
<dt>Lý do</dt><dd>Đạt ngưỡng cảnh báo · Cảnh báo #<%=attempt.get("trigger_warning_id")%>
<% for(var w:warnings){ if(Objects.equals(w.get("id"),attempt.get("trigger_warning_id"))){ %> · Sự kiện #<%=w.get("source_event_id")%><% }} %></dd>
<dt>Điểm cuối</dt><dd><strong><%=escape(attempt.get("total_score"))%></strong></dd>
<dt>Điểm gốc</dt><dd><%=escape(attempt.get("raw_score"))%></dd>
<dt>Điểm phạt</dt><dd><%=escape(attempt.get("penalty_score"))%></dd>
<% } %>
<dt>Đề thi</dt><dd><%=escape(attempt.get("title"))%></dd>
<dt>Sinh viên</dt><dd><%=escape(attempt.get("full_name"))%> · <%=escape(attempt.get("user_code"))%></dd>
<dt>Trạng thái</dt><dd><span class="<%=uiBadge(attempt.get("status"))%>"><%=escape(attempt.get("status"))%></span></dd>
</dl>
</div>

<%-- ═══ Warnings from 7E.2 ═══ --%>
<% if (!warnings.isEmpty()) { %>
<div class="detail-section">
<h2>Cảnh báo đã phát (<%=warnings.size()%>)</h2>
<p style="color:var(--text-muted);font-size:0.9em">Các cảnh báo dưới đây được tạo tự động bởi hệ thống khi vượt ngưỡng chính sách. Chúng độc lập với quyết định review.</p>
<% for (var w : warnings) { %>
<div class="warning-card card">
<p><strong><%=escape(w.get("rule_code"))%></strong> · <%=w.get("observed_count")%> lần · Giới hạn <%=w.get("applied_limit")%></p>
<p>Thời điểm: <%=vn.edu.onlineexam.util.VietnamTime.display(w.get("created_at"))%> · Sự kiện #<%=w.get("source_event_id")%></p>
</div>
<% } %>
</div>
<% } %>
<% } %>

<div data-crud-region="review-detail">
<%-- ═══ Events ═══ --%>
<div class="detail-section">
<h2>Sự kiện giám sát (<%=detail.eventCount()%>)</h2>
<p style="color:var(--text-muted);font-size:0.9em">Mỗi sự kiện bên dưới là một tín hiệu được ghi nhận. "Đã xem xét" chỉ cho biết giảng viên đã ghi quyết định, không đồng nghĩa với kết luận gian lận.</p>
<% for (var event : events) {
    long eid = ((Number) event.get("id")).longValue();
    long aid = ((Number) event.get("attempt_id")).longValue();
    boolean alreadyReviewed = reviewedEventIds.contains(eid);
    String code = String.valueOf(event.get("event_code"));
    var configuredRule=vn.edu.onlineexam.model.WarningRule.forCode(code);
    String source = String.valueOf(event.get("source"));
    long count=(Long)event.get("observations");
    String assessment=(String)event.get("assessment");
    boolean officialWarning=warningEventIds.contains(eid);
%>
<div id="event-<%=eid%>" data-row-key="event-<%=eid%>" tabindex="-1" class="event-card card <%=alreadyReviewed ? "reviewed" : "pending"%>">
<div style="display:flex;flex-wrap:wrap;gap:8px;align-items:center">
<span class="badge badge-purple"><%=escape(code)%></span>
<% if(configuredRule!=null){ %><span><%=escape(configuredRule.label)%></span><% } %>
<span class="badge"><%=escape(event.get("severity"))%></span>
<% if(officialWarning){ %><span class="badge badge-purple">Đã tạo cảnh báo chính thức</span><% } %>
<% if(Set.of("NO_FACE","MULTIPLE_FACES").contains(code)){ %><span class="badge">Bất thường AI</span>
<% } else if(Set.of("CAMERA_READY","CAMERA_OFF","CAMERA_INTERRUPTED","AI_UNAVAILABLE","HEARTBEAT_TIMEOUT","CONNECTION_LOST","CONNECTION_RESTORED","SESSION_REVOKED","SESSION_EXPIRED","SESSION_ACCESS_CHANGED").contains(code)){ %><span class="badge">Trạng thái kỹ thuật</span><% } %>
<span><%=vn.edu.onlineexam.util.VietnamTime.display(event.get("server_received_at"))%></span>
<% if (alreadyReviewed) { %><span class="badge badge-green">Đã xem xét</span>
<% } else { %><span class="badge badge-red">Chưa xem xét</span><% } %>
</div>

<p><strong>Nguồn:</strong> <%=escape(source)%>
 · <strong>Số lần cùng mã/nguồn trong lượt:</strong> <%=count%></p>
<% if(Set.of("NO_FACE","MULTIPLE_FACES").contains(code)){ %>
<p class="evidence-status"><svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#camera"/></svg><strong>Ảnh bằng chứng</strong> <% switch(String.valueOf(event.get("photo_state"))){case "AVAILABLE": %>
<a class="btn btn-sm" href="../evidence?attempt=<%=aid%>&amp;event=<%=eid%>" target="_blank" rel="noopener noreferrer">Xem ảnh bằng chứng</a>
<% break; case "EXPIRED": %>Đã hết hạn<% break; case "PENDING": %>Đang chờ ảnh<% break; case "INCOMPLETE": %>Chưa nhận được ảnh từ trình duyệt<% break; case "FAILED": %>Tải ảnh thất bại<% break; default: %>Không lưu ảnh<% } %></p><% } %>
<p><strong>Đánh giá theo chính sách:</strong> <%=escape(assessment)%></p>
<% if(!officialWarning){ %><p class="cell-sub">Sự kiện này không có cảnh báo chính thức liên kết.</p><% } %>
<p><strong>Mẫu giám sát:</strong> <%=escape(vn.edu.onlineexam.util.PolicyLabels.display(event.get("policy_name")))%></p>
<p><strong>Thời điểm phía sinh viên:</strong> <%=vn.edu.onlineexam.util.VietnamTime.display(event.get("client_occurred_at"))%></p>

<% if (!alreadyReviewed && isTeacher) { %>
<details class="review-form"><summary>Ghi nhận quyết định cho sự kiện #<%=eid%></summary>
<form data-crud-write method="post" action="<%=ctx%>/teacher/proctoring/reviews/submit">
<input type="hidden" name="csrf" value="<%=escape(session.getAttribute("csrf"))%>">
<input type="hidden" name="attempt" value="<%=aid%>">
<input type="hidden" name="event" value="<%=eid%>">
<label>Quyết định
<select name="decision" required>
<option value="">— Chọn —</option>
<option value="VALID_EVENT">Sự kiện có cơ sở</option>
<option value="FALSE_POSITIVE">Bác bỏ nghi vấn</option>
<option value="WARNING">Ghi nhận nhắc nhở</option>
</select></label>
<label>Ghi chú (tùy chọn, tối đa 2000 ký tự)
<textarea name="reason" maxlength="2000"></textarea></label>
<button class="btn btn-primary" type="submit">Lưu quyết định</button>
</form></details>
<% } else if (alreadyReviewed) { %>
<%-- Show the review for this event --%>
<% for (var rv : reviews) {
    Object rvEventId = rv.get("related_event_id");
    if (rvEventId != null && ((Number)rvEventId).longValue() == eid) { %>
<div class="review-history">
<p><strong>Quyết định:</strong> <%=escape(rv.get("decision"))%></p>
<% if (rv.get("reason") != null) { %><p><strong>Ghi chú:</strong> <%=escape(rv.get("reason"))%></p><% } %>
<p><strong>Người review:</strong> <%=escape(rv.get("reviewer_name"))%> · <%=vn.edu.onlineexam.util.VietnamTime.display(rv.get("reviewed_at"))%></p>
</div>
<% }} %>
<% } %>
</div>
<% } %>
</div>

<nav aria-label="Trang sự kiện">
<% if(eventPage>1){ %><a href="?attempt=<%=attempt.get("attempt_id")%>&amp;page=<%=eventPage-1%>">Trang trước</a><% } %>
<% if(eventPage*50L<detail.eventCount()){ %><a href="?attempt=<%=attempt.get("attempt_id")%>&amp;page=<%=eventPage+1%>">Trang sau</a><% } %>
</nav>
<%-- ═══ All Reviews for this attempt ═══ --%>
<div class="detail-section">
<h2>Lịch sử quyết định review (<%=reviews.size()%>)</h2>
<% if (reviews.isEmpty()) { %>
<p class="empty-state">Chưa có quyết định review nào cho lượt thi này.</p>
<% } %>
<% for (var rv : reviews) { %>
<div class="card" style="margin-bottom:10px;padding:12px">
<p><strong>Quyết định:</strong> <span class="<%=uiBadge(rv.get("decision"))%>"><%=escape(rv.get("decision"))%></span></p>
<% if (rv.get("related_event_id") != null) { %><p>Sự kiện #<%=rv.get("related_event_id")%>
<% if (rv.get("event_code") != null) { %> · <%=escape(rv.get("event_code"))%><% } %></p><% } %>
<% if (rv.get("reason") != null) { %><p><strong>Ghi chú:</strong> <%=escape(rv.get("reason"))%></p><% } %>
<p><strong>Người review:</strong> <%=escape(rv.get("reviewer_name"))%> · <%=vn.edu.onlineexam.util.VietnamTime.display(rv.get("reviewed_at"))%></p>
</div>
<% } %>
</div>
</div>

<% if (!partial) { %>
<script defer src="<%=ctx%>/assets/js/async-form.js"></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body></html>
<% } %>
