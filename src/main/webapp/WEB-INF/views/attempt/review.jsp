<%@ page pageEncoding="UTF-8" import="vn.edu.onlineexam.service.AttemptService.Review,vn.edu.onlineexam.util.ListeningAudioGroups" %>
<% request.setAttribute("pageCrumb","Xem lại bài thi"); %>
<%@ include file="../exam/header.jspf" %>
<%
var review=(Review)request.getAttribute("review");
var summary=review.summary();
var groups=ListeningAudioGroups.forPaper(review.items());
boolean released=review.released();
%>
<div class="card">
  <a href="attempts">← Lịch sử lượt thi</a>
  <h1><%=escape(summary.get("title"))%></h1>
  <p>Lượt <%=summary.get("attempt_no")%> · <%=escape(summary.get("status"))%> · <%=review.items().size()%> câu
  <% if(summary.get("score")!=null){ %> · Điểm <strong><%=summary.get("score")%> / <%=summary.get("maximum")%></strong><% } %></p>
  <% if(!released){ %><p class="alert alert-info"><%=escape(review.reason())%></p><% } %>
  <label>Lọc câu hỏi
    <select id="review-filter">
      <option value="">Tất cả</option>
      <% if(released){ %><option value="right">Đúng</option><option value="wrong">Sai</option><% } %>
      <option value="blank">Chưa trả lời</option>
    </select>
  </label>
</div>
<% for(var item:review.items()){
    var q=item.question();
    var first=item.options().getFirst();
    boolean blank=item.options().stream().noneMatch(o->"1".equals(String.valueOf(o.get("selected"))));
    boolean right=released && "1".equals(String.valueOf(first.get("graded")));
    String state=blank?"blank":!released?"selected":right?"right":"wrong";
    int order=Integer.parseInt(q.get("display_order").toString());
    var group=groups.get(order);
    String text=q.get("content").toString();
    String media="?action=review-media&amp;id="+summary.get("id")+"&amp;attachment=";
%>
<section class="card" data-response="<%=state%>">
  <h2>Câu <%=order%> <span class="badge <%=blank||!released?"badge-neutral":right?"badge-green":"badge-red"%>"><%=blank?"○ Chưa trả lời":!released?"● Đã trả lời":right?"✓ Đúng":"✕ Sai"%></span></h2>
  <% if(released){ %><p><%=first.get("awarded_points")%> / <%=q.get("points_snapshot")%> điểm</p><% } %>
  <p><%=escape(group==null?text:text.substring(group.prefixLength()))%></p>
  <% if(q.get("image_id")!=null){ %><div class="question-media-box"><img data-question-media alt="Ảnh câu hỏi" src="<%=media%><%=q.get("image_id")%>"></div><% } %>
  <% if(released && q.get("audio_id")!=null){ %><div class="question-media-box"><audio controls preload="none" data-question-media src="<%=media%><%=q.get("audio_id")%>"></audio></div><% } %>
  <ol type="A">
    <% for(var opt:item.options()){ %>
    <li><%=escape(opt.get("option_content"))%>
      <% if("1".equals(String.valueOf(opt.get("selected")))){ %><strong> · Bạn chọn</strong><% } %>
      <% if(released && "1".equals(String.valueOf(opt.get("correct_key")))){ %><span class="badge badge-green">✓ Đáp án đúng</span><% } %>
    </li>
    <% } %>
  </ol>
  <% if(released && first.get("explanation")!=null){ %><p class="alert alert-info"><strong>Lời giải</strong> · <%=escape(first.get("explanation"))%></p><% } %>
</section>
<% } %>
<%@ include file="../layout/app-shell-end.jspf" %>
<script src="<%=examAsset(application,"js/question-media.js")%>" defer></script>
<script>
window.addEventListener("pageshow",event=>{if(event.persisted)location.reload();});
document.querySelector("#review-filter").addEventListener("change",event=>{
    for(const section of document.querySelectorAll("[data-response]")){
        section.hidden=!!event.target.value && event.target.value!==section.dataset.response;
        if(section.hidden)section.querySelector("audio")?.pause();
    }
});
</script>
</body></html>
