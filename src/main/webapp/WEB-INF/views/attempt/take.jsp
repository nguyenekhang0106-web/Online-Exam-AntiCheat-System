<%@ page pageEncoding="UTF-8" %>
<%@ page import="vn.edu.onlineexam.model.WarningRule" %>
<%@ page import="vn.edu.onlineexam.util.ListeningAudioGroups" %>
<% request.setAttribute("pageCrumb", "Làm bài thi"); %>
<%@ include file="../exam/header.jspf" %>
<%@ page import="vn.edu.onlineexam.service.AttemptService.*" %>
<% var p=(Paper)request.getAttribute("paper");
   boolean focused=Boolean.TRUE.equals(request.getAttribute("focusedExam"));
   String focusQuery=focused?"&amp;focus=1":""; %>

<% if("IN_PROGRESS".equals(p.state()) && p.guarded() && !Boolean.TRUE.equals(request.getAttribute("leaseDocument"))){ %>
<section class="card form-card" id="exam-client-gate" data-attempt="<%=p.id()%>" data-csrf="${sessionScope.csrf}">
  <h1><%=escape(p.title())%></h1>
  <p role="status" id="exam-client-status">Đang kiểm tra cửa sổ làm bài…</p>
  <button type="button" class="btn-primary" id="exam-client-retry" hidden>Thử mở lại lượt thi</button>
  <a class="btn" href="attempts">Xem lịch sử lượt thi</a>
  <noscript><p>Hãy bật JavaScript để xác nhận cửa sổ làm bài.</p></noscript>
</section>
<script src="<%=examAsset(application,"js/attempt-client.js")%>" defer></script>
<% } else if("IN_PROGRESS".equals(p.state())){ %>
<div id="exam-client-content" style="display:contents">
<% long savedCount=p.items().stream().filter(item->item.options().stream().anyMatch(o->"1".equals(o.get("selected").toString()))).count();
   int initialPct=p.items().isEmpty()?0:Math.round(savedCount*100.0f/p.items().size()); %>
<header class="exam-bar" data-exam-header>
  <div class="exam-bar-inner">
    <div class="exam-title">
      <h1><%=escape(p.title())%></h1>
      <span class="exam-progress" aria-live="polite">Đã trả lời <%=savedCount%>/<%=p.items().size()%> · <%=savedCount%> đã lưu</span>
    </div>
    <div class="exam-status-group">
      <div class="exam-indicators">
        <span role="status" id="contact-status">Đang kết nối…</span>
        <span id="warning-count" aria-live="polite">Cảnh báo: —</span>
        <% if(p.fullscreen()){ %><span id="fullscreen-state"></span><button class="btn btn-sm exam-fs-btn" type="button" id="enter-fullscreen">Toàn màn hình</button><% } %>
        <button class="btn btn-sm" type="button" hidden id="retry-contact">Thử lại kết nối</button>
        <section id="monitor" class="exam-monitor" aria-label="Giám sát trình duyệt" data-focus="<%=p.focus()%>" data-fullscreen="<%=p.fullscreen()%>"
          data-blur="<%=p.watched(WarningRule.WINDOW_BLUR,p.focus())%>" data-blur-hidden="<%=p.warningModes().containsKey(WarningRule.WINDOW_BLUR)%>"
          data-copy="<%=p.watched(WarningRule.COPY_ATTEMPT,true)%>"
          data-cut="<%=p.watched(WarningRule.CUT_ATTEMPT,true)%>" data-paste="<%=p.watched(WarningRule.PASTE_ATTEMPT,p.paste())%>"
          data-keyboard="<%=p.watched(WarningRule.KEYBOARD_SHORTCUT,false)%>" data-reload="<%=p.watched(WarningRule.PAGE_RELOAD,false)%>"
          data-remind="<%=p.reminders()%>">
          <details class="exam-monitor-popover">
            <summary title="Thông tin giám sát lượt thi" aria-label="Thông tin giám sát">
              <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="M12 8h.01M12 11v5"/></svg>
              <span>Giám sát</span>
            </summary>
            <div class="exam-monitor-panel">
              <p>Thao tác clipboard trong phần câu hỏi được theo dõi theo quy định của đề. Hệ thống không thu thập nội dung clipboard.</p>
              <% if(!"OFF".equals(p.webcam())){ %>
              <p><%=p.live()?"Giảng viên phụ trách có thể yêu cầu xem video trực tiếp. Webcam hiển thị chỉ báo khi camera được chia sẻ. Không thu âm hay ghi hình.":"Hệ thống không ghi hình, thu âm hoặc gửi video."%></p>
              <% if(p.photo()){ %><p>Khi đủ ngưỡng không có mặt hoặc nhiều khuôn mặt, hệ thống có thể lưu một ảnh JPEG để giảng viên xem xét. Tối đa một ảnh mỗi phút, 30 ảnh mỗi lượt, lưu trong 7 ngày.</p><% } %>
              <% } %>
            </div>
          </details>
          <p role="status" id="monitor-status"></p>
        </section>
      </div>
      <div class="page-actions">
        <%@ include file="../layout/theme-picker.jspf" %>
        <div class="timer-pill">
          <svg class="timer-icon" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>
          <time id="remaining" data-seconds="<%=p.seconds()%>"><%=p.seconds()%> giây</time>
        </div>
        <a class="btn btn-primary exam-submit-btn" id="confirm" href="?action=confirm&amp;id=<%=p.id()%><%=focusQuery%>">Kiểm tra và nộp bài</a>
      </div>
    </div>
  </div>
</header>

<% if(!"OFF".equals(p.webcam())){ %><%@ include file="webcam.jspf" %>
<% } %>
<dialog id="attempt-warning" hidden data-attempt="<%=p.id()%>" aria-labelledby="warning-title">
  <div class="exam-warning-heading">
    <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 3 2 21h20L12 3Z"/><path d="M12 9v5m0 2v2"/></svg>
    <h2 id="warning-title">Cảnh báo trong lượt thi</h2>
  </div>
  <ul id="warning-messages"></ul>
  <p id="warning-policy" aria-live="polite"></p>
  <p id="fullscreen-notice" hidden></p>
  <div class="exam-warning-actions">
    <button type="button" id="restore-fullscreen" hidden>Thử lại toàn màn hình</button>
    <button type="button" id="dismiss-warning" class="btn-primary" autofocus>Tôi đã hiểu, tiếp tục làm bài</button>
  </div>
</dialog>
<% if(p.guarded()){ %>
<dialog id="exam-submit-confirm" aria-labelledby="exam-submit-title">
  <h2 id="exam-submit-title">Xác nhận nộp bài</h2>
  <p>Hệ thống sẽ chấm các lựa chọn đã lưu. Sau khi nộp, bạn không thể sửa bài.</p>
  <div class="form-actions">
    <form method="dialog"><button class="btn" autofocus>Tiếp tục làm bài</button></form>
    <form method="post" action="attempts">
      <input type="hidden" name="csrf" value="${sessionScope.csrf}">
      <input type="hidden" name="id" value="<%=p.id()%>">
      <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
      <button class="btn-primary" name="action" value="submit">Xác nhận nộp bài</button>
    </form>
  </div>
</dialog>
<% } %>
<% if(p.hasReminder() || (!"OFF".equals(p.webcam()) && (p.noFaceSeconds()>0 || p.manyFaceSeconds()>0))){ %>
<dialog id="attempt-ai-reminder" aria-labelledby="ai-reminder-title" data-none="<%=p.remindsAi(WarningRule.NO_FACE)%>" data-many="<%=p.remindsAi(WarningRule.MULTIPLE_FACES)%>">
  <div class="exam-warning-heading">
    <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 3 2 21h20L12 3Z"/><path d="M12 9v5m0 2v2"/></svg>
    <h2 id="ai-reminder-title">Nhắc nhở trong lượt thi</h2>
  </div>
  <p id="ai-reminder-message"></p>
  <p>Nhắc nhở này không tính vào số cảnh báo vi phạm và không ảnh hưởng đến điểm.</p>
  <div class="exam-warning-actions">
    <button type="button" id="dismiss-ai-reminder" class="btn-primary" autofocus>Tôi đã hiểu</button>
  </div>
</dialog>
<% } %>

<% var listeningGroups=ListeningAudioGroups.forPaper(p.items());
   boolean sequential=p.experience().sequential();
   if(sequential){
       var current=p.items().getFirst().question();
       if(current.get("audio_group") !=null)
           listeningGroups.put(Integer.parseInt(current.get("display_order").toString()),(ListeningAudioGroups.Group)current.get("audio_group"));
   } %>
<div class="exam-paper" data-sequential="<%=sequential%>" data-paper-id="<%=p.id()%>" data-page-size="<%=p.experience().pageSize()%>"
     data-keep-audio-groups="<%=p.experience().keepAudioGroups()%>">
<% if(!sequential){ %><details class="exam-navigator" open>
  <summary>
    <span class="exam-nav-heading">Danh sách câu hỏi</span>
    <span class="exam-nav-summary-chip" data-nav-percent><%=initialPct%>%</span>
  </summary>
  <div class="exam-nav-body">
    <div class="exam-nav-progress">
      <div class="exam-nav-progress-head">
        <span>Tiến độ làm bài</span>
        <strong data-nav-pct-text><%=initialPct%>%</strong>
      </div>
      <div class="exam-nav-track" role="progressbar" aria-label="Tiến độ lưu bài" aria-valuemin="0" aria-valuemax="100" aria-valuenow="<%=initialPct%>">
        <span class="exam-nav-fill" data-nav-fill style="width:<%=initialPct%>%"></span>
      </div>
    </div>
    <nav class="q-nav" aria-label="Danh sách câu hỏi">
    <% for(var item:p.items()){
       boolean navAnswered=item.options().stream().anyMatch(o->"1".equals(o.get("selected").toString())); %>
      <a class="q-pill" data-save-state="<%=navAnswered?"saved":"empty"%>" href="#q<%=item.question().get("id")%>"><%=item.question().get("display_order")%></a>
    <% } %>
    </nav>
    <p class="exam-nav-key"><span data-save-state="saved">Đã lưu</span><span data-save-state="empty">Chưa trả lời</span><span data-save-state="pending">Chưa đồng bộ</span><span data-save-state="failed">Lưu lỗi</span></p>
    <div class="exam-nav-foot" data-nav-saved-summary><%=savedCount%>/<%=p.items().size()%> câu đã lưu</div>
  </div>
</details><% } %>
<div class="exam-questions">
<% if(!sequential && p.experience().pageSize()>0){ %>
<nav class="exam-page-nav" aria-label="Phân trang câu hỏi" data-exam-page-nav hidden>
  <button type="button" class="btn" data-prev-page>Trang trước</button>
  <p data-exam-page-status aria-live="polite"></p>
  <button type="button" class="btn" data-next-page>Trang tiếp</button>
</nav>
<section class="exam-audio-shelf" aria-label="Audio của trang hiện tại">
  <% for(var item:p.items()){
      var audioQuestion=item.question();
      if(audioQuestion.get("audio_id")==null)continue;
      var audioGroup=listeningGroups.get(Integer.parseInt(String.valueOf(audioQuestion.get("display_order"))));
      if(!ListeningAudioGroups.crossesPages(audioGroup,p.experience().pageSize(),p.experience().keepAudioGroups()))continue; %>
      <%@ include file="audio-player.jspf" %>
  <% } %>
</section>
<% } %>

<% for(var item:p.items()){
   var q=item.question();
   var listening=listeningGroups.get(Integer.parseInt(String.valueOf(q.get("display_order"))));
   boolean sharedAcrossPages=!sequential && ListeningAudioGroups.crossesPages(listening,p.experience().pageSize(),p.experience().keepAudioGroups());
   String stem=String.valueOf(q.get("content"));
   if(listening!=null) stem=stem.substring(listening.prefixLength());
   String part=stem.matches("(?s)^Part [1-4] · .+")?stem.substring(0,6):"";
   if(!part.isEmpty())stem=stem.substring(9);
   boolean answered=item.options().stream().anyMatch(o->"1".equals(o.get("selected").toString())); %>
<form class="answer" id="q<%=q.get("id")%>" method="post" action="attempts" tabindex="-1"
      data-total="<%=q.get("total")%>" data-question-order="<%=q.get("display_order")%>" <%=listening==null?"":"data-group-end='"+listening.last()+"'"%>>
  <input type="hidden" name="action" value="save">
  <input type="hidden" name="csrf" value="${sessionScope.csrf}">
  <input type="hidden" name="id" value="<%=p.id()%>">
  <input type="hidden" name="question" value="<%=q.get("id")%>">
  <input type="hidden" name="revision" value="<%=q.get("revision")%>">
  <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
  <fieldset>
    <legend><span class="question-badge">Câu <%=q.get("display_order")%></span>
      <span class="question-points"><%=q.get("points_snapshot")%> điểm</span>
      <% if(!part.isEmpty()){ %><span class="question-part">· <%=escape(part)%></span><% } %>
      <% if(sequential){ %><progress class="question-position" aria-label="Vị trí câu hỏi" value="<%=q.get("display_order")%>" max="<%=q.get("total")%>"></progress><% } %>
    </legend>
    <div class="question-prompt">
    <% if(listening!=null && !sharedAcrossPages && q.get("audio_id")==null){ %>
    <p class="small exam-listening-note">
      <a href="#q<%=escape(listening.firstQuestionId())%>" data-listening-audio-link>Về đoạn nghe câu <%=listening.first()%>–<%=listening.last()%></a>
    </p>
    <% } %>
    <p class="question-stem"><%=escape(stem)%></p>
    <% if(q.get("image_id")!=null){ %>
    <div class="question-media-box"><img data-question-media referrerpolicy="no-referrer" alt="Ảnh minh họa câu hỏi" <%=p.guarded()?"data-src":"src"%>="?action=media&amp;id=<%=p.id()%>&amp;attachment=<%=q.get("image_id")%>"></div>
    <% } %>
    </div>
    <% if(q.get("audio_id")!=null && !sharedAcrossPages){
      var audioQuestion=q;
      var audioGroup=listening; %>
    <%@ include file="audio-player.jspf" %>
    <% } %>
    <% boolean lettersOnly=!part.isEmpty() && item.options().stream().allMatch(o->String.valueOf(o.get("option_content")).matches("[A-D]")); %>
    <div class="option-list<%=lettersOnly?" option-letters":""%>">
    <% for(var o:item.options()){ %>
      <div class="option-item">
        <label class="option-card">
          <input type="<%="SINGLE_CHOICE".equals(q.get("question_type"))?"radio":"checkbox"%>" name="option" value="<%=o.get("id")%>" <%="1".equals(o.get("selected").toString())?"checked":""%>>
          <span><%=escape(o.get("option_content"))%></span>
        </label>
      </div>
    <% } %>
    </div>
    <div class="answer-foot" data-foot-state="<%=answered?"saved":"empty"%>">
      <% if(sequential){ %>
      <button class="btn btn-primary" type="button" data-advance><%=q.get("display_order").toString().equals(q.get("total").toString())?"Hoàn tất":"Câu tiếp theo →"%></button>
      <% } %>
      <output aria-live="polite"><%=answered?"Đã lưu":"Chưa trả lời"%></output>
      <button class="btn btn-sm answer-save-btn" type="submit">Lưu đáp án</button>
    </div>
  </fieldset>
</form>
<% } %>
</div>
</div>

<form id="timeout" method="post" action="attempts" style="display:none">
  <input type="hidden" name="csrf" value="${sessionScope.csrf}">
  <input type="hidden" name="id" value="<%=p.id()%>">
  <input type="hidden" name="action" value="timeout">
  <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
</form>

<script src="<%=examAsset(application,"js/attempt-warnings.js")%>" defer></script>
<script src="<%=examAsset(application,"js/attempt.js")%>" defer></script>
<% if(!sequential){ %><script src="<%=examAsset(application,"js/attempt-navigator.js")%>" defer></script><% } %>
<script src="<%=examAsset(application,"js/question-media.js")%>" defer></script>
<% if(p.experience().managedAudio()){ %>
<script src="<%=examAsset(application,"js/attempt-audio.js")%>" defer></script>
<% } %>
<script src="<%=examAsset(application,"js/attempt-contact.js")%>" defer></script>
<script src="<%=examAsset(application,"js/browser-proctoring.js")%>" defer></script>
</div>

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
