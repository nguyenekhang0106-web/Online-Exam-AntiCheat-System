<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb", "Làm bài thi"); %>
<%@ include file="../exam/header.jspf" %>
<%@ page import="vn.edu.onlineexam.service.AttemptService.*" %>
<% var p=(Paper)request.getAttribute("paper");
   boolean focused=Boolean.TRUE.equals(request.getAttribute("focusedExam"));
   String focusQuery=focused?"&amp;focus=1":""; %>

<% if("IN_PROGRESS".equals(p.state())){ %>
<div class="exam-bar">
  <div style="min-width:0">
    <h1 style="font-size:1.3rem;margin:0"><%=escape(p.title())%></h1>
    <span class="cell-sub"><%=p.items().size()%> câu hỏi · Tự động lưu khi chọn đáp án</span>
  </div>
  <div class="page-actions">
    <div class="timer-pill">
      <span>Còn</span>
      <time id="remaining" data-seconds="<%=p.seconds()%>"><%=p.seconds()%> giây</time>
    </div>
    <a class="btn btn-primary" id="confirm" href="?action=confirm&amp;id=<%=p.id()%><%=focusQuery%>">Kiểm tra và nộp bài</a>
  </div>
</div>

<% if(!"OFF".equals(p.webcam())){ %><%@ include file="webcam.jspf" %>
<% } %>
<p id="warning-count" aria-live="polite"></p>
<dialog id="attempt-warning" hidden data-attempt="<%=p.id()%>" aria-labelledby="warning-title">
  <div class="exam-warning-heading">
    <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 3 2 21h20L12 3Z"/><path d="M12 9v5m0 2v2"/></svg>
    <h2 id="warning-title">Cảnh báo trong lượt thi</h2>
  </div>
  <ul id="warning-messages"></ul>
  <p id="warning-policy" aria-live="polite"></p>
  <p id="fullscreen-notice" hidden></p>
  <div class="exam-warning-actions">
    <button type="button" id="restore-fullscreen" hidden>Quay lại toàn màn hình</button>
    <button type="button" id="dismiss-warning" class="btn-primary" autofocus>Tôi đã hiểu, tiếp tục làm bài</button>
  </div>
</dialog>
<section id="monitor" aria-label="Giám sát trình duyệt" data-focus="<%=p.focus()%>" data-fullscreen="<%=p.fullscreen()%>" data-paste="<%=p.paste()%>">
<p>Bài thi đang ghi nhận tín hiệu trình duyệt. Thao tác sao chép trong phần câu hỏi được ghi nhận; nội dung clipboard không được thu thập.</p>
<% if(p.fullscreen()){ %><button type="button" id="enter-fullscreen">Vào toàn màn hình</button> <span id="fullscreen-state"></span><% } %>
<p role="status" id="contact-status">Đang xác minh kết nối với máy chủ.</p><button type="button" hidden id="retry-contact">Kiểm tra lại kết nối</button>
<p role="status" id="monitor-status"></p></section>

<nav class="q-nav" aria-label="Đi tới câu hỏi">
  <% for(var item:p.items()){
     boolean navAnswered=item.options().stream().anyMatch(o->"1".equals(o.get("selected").toString())); %>
    <a class="q-pill <%=navAnswered?"is-answered":""%>" href="#q<%=item.question().get("id")%>">Câu <%=item.question().get("display_order")%></a>
  <% } %>
</nav>

<% for(var item:p.items()){
   var q=item.question();
   boolean answered=item.options().stream().anyMatch(o->"1".equals(o.get("selected").toString())); %>
<form class="answer" id="q<%=q.get("id")%>" method="post" action="attempts">
  <input type="hidden" name="action" value="save">
  <input type="hidden" name="csrf" value="${sessionScope.csrf}">
  <input type="hidden" name="id" value="<%=p.id()%>">
  <input type="hidden" name="question" value="<%=q.get("id")%>">
  <input type="hidden" name="revision" value="<%=q.get("revision")%>">
  <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
  <fieldset>
    <legend>Câu <%=q.get("display_order")%> · <%=q.get("points_snapshot")%> điểm</legend>
    <p class="question-stem"><%=escape(q.get("content"))%></p>
    <% if(q.get("image_id")!=null){ %>
    <p><img style="max-width:100%;height:auto" alt="Ảnh minh họa câu hỏi" src="?action=media&amp;id=<%=p.id()%>&amp;attachment=<%=q.get("image_id")%>"></p>
    <% } if(q.get("audio_id")!=null){ %>
    <p><audio controls preload="none" aria-label="Âm thanh câu hỏi" src="?action=media&amp;id=<%=p.id()%>&amp;attachment=<%=q.get("audio_id")%>"></audio></p>
    <% } %>
    <% for(var o:item.options()){ %>
    <div class="option-item">
      <label class="option-card">
        <input type="<%="SINGLE_CHOICE".equals(q.get("question_type"))?"radio":"checkbox"%>" name="option" value="<%=o.get("id")%>" <%="1".equals(o.get("selected").toString())?"checked":""%>>
        <span><%=escape(o.get("option_content"))%></span>
      </label>
    </div>
    <% } %>
    <div class="answer-foot">
      <button class="btn btn-sm">Lưu câu trả lời</button>
      <output aria-live="polite"><%=answered?"Đã trả lời":"Chưa trả lời"%></output>
    </div>
  </fieldset>
</form>
<% } %>

<form id="timeout" method="post" action="attempts" style="display:none">
  <input type="hidden" name="csrf" value="${sessionScope.csrf}">
  <input type="hidden" name="id" value="<%=p.id()%>">
  <input type="hidden" name="action" value="timeout">
  <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
</form>

<script src="../assets/js/attempt-warnings.js?v=confirm" defer></script>
<script src="../assets/js/attempt.js" defer></script>
<script src="../assets/js/attempt-contact.js" defer></script>
<script src="../assets/js/browser-proctoring.js" defer></script>

<% } else if("EXPIRED".equals(p.state())){ %>
<div class="card form-card" data-exam-ended>
  <h1><%=escape(p.title())%></h1>
  <p class="alert alert-danger">Đã hết giờ. Các câu trả lời đã lưu được dùng để chấm.</p>
  <form method="post" action="attempts" id="expired">
    <input type="hidden" name="csrf" value="${sessionScope.csrf}">
    <input type="hidden" name="id" value="<%=p.id()%>">
    <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
    <button class="btn-primary" name="action" value="timeout">Hoàn tất lượt hết giờ</button>
  </form>
  <script>document.querySelector('#expired button').click()</script>
</div>
<% } else { %>
<div class="card form-card" data-exam-ended>
  <h1><%=escape(p.title())%></h1>
  <p class="alert alert-info"><%="FORCED_SUBMITTED".equals(p.state())?"Lượt thi đã kết thúc theo ngưỡng cảnh báo. Hệ thống đã chấm các đáp án lưu thành công.":"Lượt thi đã kết thúc."%></p>
  <a class="btn btn-primary" href="attempts<%=focused?"?focus=1":""%>">Xem kết quả</a>
  <% if(focused){ %><a class="btn" data-return-main href="schedule" target="_top">Quay về cửa sổ chính</a><% } %>
</div>
<% } %>

<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
