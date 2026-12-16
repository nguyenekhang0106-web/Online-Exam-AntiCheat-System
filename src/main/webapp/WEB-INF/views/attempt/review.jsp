<%@ page pageEncoding="UTF-8" import="vn.edu.onlineexam.service.AttemptService.Review,vn.edu.onlineexam.util.ListeningAudioGroups,vn.edu.onlineexam.util.VietnamTime" %>
<% request.setAttribute("pageCrumb","Xem lại bài thi"); %>
<%@ include file="../exam/header.jspf" %>
<%
var review=(Review)request.getAttribute("review");
var summary=review.summary();
var groups=ListeningAudioGroups.forPaper(review.items());
boolean released=review.released(), scored=summary.get("score")!=null;
int total=review.items().size(), answered=0, correct=0;
long seconds=(Long)summary.get("seconds");
String status="AUTO_SUBMITTED".equals(summary.get("status"))?"Tự động nộp do hết giờ":
    "FORCED_SUBMITTED".equals(summary.get("status"))?"Buộc nộp do đạt ngưỡng cảnh báo":"Đã nộp bài";
var labels=Map.of("blank","Chưa trả lời","selected","Đã trả lời","right","Đúng","wrong","Sai");
var states=new ArrayList<String>();
var parts=new ArrayList<String>();
var stems=new ArrayList<String>();
var partPattern=java.util.regex.Pattern.compile("^Part [1-4] · ");
for(var item:review.items()){
    boolean chosen=item.options().stream().anyMatch(o->"1".equals(String.valueOf(o.get("selected"))));
    boolean right=released && chosen && "1".equals(String.valueOf(item.options().getFirst().get("graded")));
    if(chosen)answered++;
    if(right)correct++;
    states.add(!chosen?"blank":!released?"selected":right?"right":"wrong");
    var group=groups.get(states.size());
    String raw=item.question().get("content").toString();
    String text=group==null?raw:raw.substring(group.prefixLength());
    var part=partPattern.matcher(text);
    parts.add(part.find()?text.substring(0,6):"");
    stems.add(parts.get(parts.size()-1).isEmpty()?text:text.substring(part.end()));
}
String media="?action=review-media&amp;id="+summary.get("id")+"&amp;attachment=";
%>
<div class="review" data-exam-ended>
  <a class="rv-back" href="attempts">← Lịch sử lượt thi</a>
  <header class="rv-summary">
    <div>
      <div class="rv-line"><span class="badge <%="SUBMITTED".equals(summary.get("status"))?"badge-green":"badge-neutral"%>"><%=status%></span>
        <span>Lượt <%=summary.get("attempt_no")%><% if(summary.get("limit")!=null){ %> / <%=summary.get("limit")%><% } %></span>
        <span><%=total%> câu hỏi</span>
      </div>
      <h1><%=escape(summary.get("title"))%></h1>
      <div class="rv-line rv-times">
        <span>Bắt đầu <%=VietnamTime.display(summary.get("started_at"))%></span>
        <span>Nộp bài <%=VietnamTime.display(summary.get("submitted_at"))%></span>
      </div>
    </div>
    <div class="rv-score">Tổng điểm
      <% if(scored){ %><div><strong><%=summary.get("score")%></strong> / <%=summary.get("maximum")%></div>
      <% }else{ %><div>Chưa công bố</div><% } %>
    </div>
  </header>
  <dl class="rv-stats">
    <div><dt>Thời gian làm bài</dt><dd><%=seconds/60%> phút <%=seconds%60%> giây</dd></div>
    <div><dt>Đã trả lời</dt><dd><%=answered%> / <%=total%></dd></div>
    <div><dt>Bỏ trống</dt><dd><%=total-answered%></dd></div>
    <% if(released){ %>
    <div><dt>Đúng / Sai</dt><dd><span class="rv-good"><%=correct%></span> / <span class="rv-bad"><%=answered-correct%></span></dd></div>
    <div><dt>Độ chính xác khi trả lời</dt><dd><%=answered==0?"—":Math.round(100.0*correct/answered)+"%"%></dd></div>
    <% } %>
    <div><dt>Cảnh báo giám sát</dt><dd><%=summary.get("warnings")%></dd></div>
  </dl>
  <% if(!released){ %>
  <aside class="rv-note">
    <svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#shield"/></svg>
    <div><strong>Đáp án đang khóa</strong><p><%=escape(review.reason())%></p></div>
  </aside>
  <% } %>
  <div class="rv-layout">
    <details class="rv-index" open>
      <summary>Danh sách câu hỏi <span id="rv-count"><%=total%></span></summary>
      <nav aria-label="Chọn câu hỏi để xem lại">
        <% for(int i=0;i<total;i++){
            if(i==0 || !parts.get(i).equals(parts.get(i-1))){ %>
              <% if(i>0){ %></div><% } if(!parts.get(i).isEmpty()){ %><h3><%=parts.get(i)%></h3><% } %>
              <div class="rv-grid">
            <% } %>
            <button type="button" data-jump="<%=i%>" class="rv-<%=states.get(i)%>"
              aria-label="Câu <%=i+1%> · <%=labels.get(states.get(i))%>"><%=i+1%></button>
        <% } %>
        <% if(total>0){ %></div><% } %>
      </nav>
    </details>
    <div class="rv-content">
      <div class="rv-controls">
        <select id="review-filter" aria-label="Lọc câu hỏi">
          <option value="">Tất cả câu hỏi</option>
          <option value="answered">Đã trả lời</option>
          <option value="blank">Chưa trả lời</option>
          <% if(released){ %><option value="right">Câu đúng</option><option value="wrong">Câu sai</option><% } %>
        </select>
        <div class="rv-line">
          <button class="btn" type="button" id="rv-prev">← Câu trước</button>
          <button class="btn btn-primary" type="button" id="rv-next">Câu tiếp theo →</button>
        </div>
      </div>
      <div class="rv-paper">
        <p id="rv-empty" hidden>Không có câu hỏi phù hợp. Hãy chọn bộ lọc khác.</p>
        <div id="rv-player" hidden></div>
        <% for(int i=0;i<total;i++){
            var item=review.items().get(i);
            var q=item.question();
            var first=item.options().getFirst();
            var group=groups.get(i+1);
            Object audio=group==null?q.get("audio_id"):review.items().get(group.first()-1).question().get("audio_id");
            String state=states.get(i);
        %>
        <section data-response="<%=state%>" <%=i==0?"":"hidden"%>
          <% if(released && audio!=null){ %>data-audio-src="<%=media%><%=audio%>" data-clip="Đoạn nghe câu <%=group==null?String.valueOf(i+1):group.first()+"–"+group.last()%>"<% } %>>
          <div class="rv-line">
            <h2 tabindex="-1"><%=parts.get(i).isEmpty()?"":parts.get(i)+" · "%>Câu <%=i+1%></h2>
            <span class="rv-state rv-<%=state%>"><%=labels.get(state)%></span>
            <% if(released && scored){ %><span class="rv-points"><%=first.get("awarded_points")%> / <%=q.get("points_snapshot")%> điểm</span><% } %>
          </div>
          <p class="rv-stem"><%=escape(stems.get(i))%></p>
          <% if(q.get("image_id")!=null){ %><img alt="Hình minh họa câu <%=i+1%>" data-image-src="<%=media%><%=q.get("image_id")%>"><% } %>
          <ul class="rv-options">
            <% var keys=new StringJoiner(", ");
               int optionIndex=0;
               for(var opt:item.options()){
                  String letter=String.valueOf((char)('A'+optionIndex++));
                  String content=opt.get("option_content").toString();
                  boolean selected="1".equals(String.valueOf(opt.get("selected")));
                  boolean key=released && "1".equals(String.valueOf(opt.get("correct_key")));
                  if(key)keys.add(letter);
            %>
            <li class="<%=key?"rv-right":selected?(released?"rv-wrong":"rv-selected"):""%>">
              <b><%=letter%></b>
              <span><%=letter.equals(content.strip())?"":escape(content)%></span>
              <% if(key || selected){ %><strong><%=key?(selected?"✓ Bạn chọn · Đáp án đúng":"✓ Đáp án đúng"):released?"✕ Bạn chọn":"● Bạn chọn"%></strong><% } %>
            </li>
            <% } %>
          </ul>
          <% if(released){ %>
          <aside class="rv-explanation">
            <h3><svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#book"/></svg> Giải thích đáp án</h3>
            <strong>Đáp án đúng · <%=keys%></strong>
            <p><%=first.get("explanation")==null?"Chưa có lời giải được công bố cho câu này.":escape(first.get("explanation"))%></p>
          </aside>
          <% } %>
        </section>
        <% } %>
      </div>
    </div>
  </div>
</div>
<%@ include file="../layout/app-shell-end.jspf" %>
<script src="<%=examAsset(application,"js/question-media.js")%>" defer></script>
<script src="<%=examAsset(application,"js/attempt-review.js")%>" defer></script>
</body></html>
