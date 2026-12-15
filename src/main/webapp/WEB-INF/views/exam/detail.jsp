<%@ page pageEncoding="UTF-8" %>
<%@ page import="vn.edu.onlineexam.model.WarningRule" %>
<% request.setAttribute("pageCrumb", "Chi tiết đề thi"); %>
<% String part=(String)request.getAttribute("part"); if(part==null){ %>
<%@ include file="header.jspf" %>
<% } %>
<%
  var detail=(ExamService.Detail)request.getAttribute("detail");
  var e=detail.exam();
  boolean teacher="TEACHER".equals(request.getAttribute("roleLabel"));
  boolean draft=teacher && "DRAFT".equals(e.get("status")) && detail.blockReason()==null;
  Map<String,Object> rules=e;
  if("DRAFT".equals(e.get("status"))){
    var templates=(List<Map<String,Object>>)request.getAttribute("policies");
    rules=templates==null?Map.of():templates.stream().filter(t->Objects.equals(t.get("id"),e.get("policy_id"))).findFirst().orElse(Map.of());
  }
  boolean focus=Set.of("true","1").contains(String.valueOf(rules.get("warn_on_focus_loss")));
  boolean fullscreen=Set.of("true","1").contains(String.valueOf(rules.get("require_fullscreen")));
  boolean paste=Set.of("true","1").contains(String.valueOf(rules.get("detect_paste")));
  boolean published=teacher && "PUBLISHED".equals(e.get("status"));
  var modeLabels=Map.of(WarningRule.Mode.OFF,"Tắt",WarningRule.Mode.REMIND,"Chỉ nhắc nhở",WarningRule.Mode.OFFICIAL,"Tính cảnh báo chính thức");
%>
<% if(part==null || Set.of("edit").contains(part)){ %>
<div data-exam-region="header" style="display:contents">
<a class="back-link" href="exams">← Danh sách đề</a>
<div class="page-header exam-detail-heading" id="exam-information">
  <div class="page-header-info">
    <h1><%=escape(e.get("title"))%></h1>
    <div class="inline-meta">
      <span class="badge badge-purple"><%=escape(e.get("subject_name"))%></span>
      <span class="<%=uiBadge(e.get("status"))%>"><%=Map.of("DRAFT","Bản nháp","PUBLISHED","Đã công bố","CLOSED","Đã đóng","ARCHIVED","Đã lưu trữ").getOrDefault(String.valueOf(e.get("status")),"—")%></span>
      <span class="badge badge-neutral"><%=e.get("duration_minutes")%> phút</span>
      <span class="badge badge-neutral"><%=e.get("max_attempts")%> lượt</span>
      <span class="badge badge-green">Điểm đạt <%=e.get("pass_percentage")%>%</span>
    </div>
  </div>
  <% if(teacher){ %><a class="btn" href="<%=request.getContextPath()%>/teacher/proctoring/dashboard?examId=<%=e.get("id")%>">Giám sát cuộc thi</a><% } %>
  <% if(teacher && !"ARCHIVED".equals(e.get("status")) && (draft || !"DRAFT".equals(e.get("status")))){ %>
  <% if(!draft && "MANUAL".equals(e.get("answer_release_mode")) && "1".equals(String.valueOf(e.get("review_enabled")))){ %>
  <% if(e.get("released_at")!=null){ %><p>Đã công bố đáp án · <%=vn.edu.onlineexam.util.VietnamTime.display(e.get("released_at"))%></p><% }else{ %>
  <form method="post" class="card">
    <%@ include file="keys.jspf" %>
    <p class="alert alert-warning">Sau khi xem, sinh viên có thể nhớ đáp án khi được cấp thêm lượt. Hệ thống hoãn công bố với sinh viên còn quyền thi đề khác dùng chung câu hỏi.</p>
    <label><input required type="checkbox" name="confirmRelease" value="yes"> Tôi xác nhận công bố đáp án</label>
    <button class="btn btn-primary" name="action" value="publishAnswers">Công bố đáp án</button>
  </form>
  <% }} %>
  <div class="page-actions">
    <form data-exam-write method="post" style="margin:0">
      <%@ include file="keys.jspf" %>
      <button <%=detail.blockReason()!=null?"disabled aria-describedby='transition-note'":""%> class="<%=draft?"btn-success":published?"btn-danger":"btn"%>" name="action" value="<%=draft?"PUBLISHED":published?"CLOSED":"ARCHIVED"%>"><%=draft?"Công bố đề":published?"Đóng đề":"Lưu trữ đề"%></button>
      <% if(published && detail.blockReason()==null){ %><p class="cell-sub">Đóng đề sẽ ngừng nhận lượt thi mới, kể cả khi lịch thi vẫn mở.</p><% } %>
    </form>
  </div>
  <% } %>
</div>

<% if(detail.blockReason()!=null || request.getAttribute("transitionConflict")!=null){ %>
  <p id="transition-note" class="alert" role="status">
    <%=detail.blockReason()!=null?escape(detail.blockReason()):"Thao tác chưa được thực hiện. Hãy kiểm tra trạng thái mới nhất của đề bên trên."%>
    <a href="exams?id=<%=e.get("id")%>">Kiểm tra lại</a>
  </p>
<% } %>
<% if(request.getAttribute("policyError")!=null){ %>
  <p class="alert" role="alert"><%=escape(request.getAttribute("policyError"))%></p>
<% } %>
</div>
<% } %>
<% if(part==null && teacher){ %>
<nav class="exam-section-nav" aria-label="Các mục quản lý đề">
  <a href="#<%=draft?"exam-configuration":"exam-information"%>">Thông tin đề</a>
  <a href="#anti-cheat">Giám sát</a>
  <a href="#exam-questions">Câu hỏi</a>
  <a href="#exam-assignments">Phân công</a>
</nav>
<% } %>
<% if(part==null || Set.of("edit","customizePolicy").contains(part)){ %>
<div data-exam-region="config" style="display:contents">
<% if(draft){ %>
<div class="card" id="exam-configuration">
  <form data-exam-write method="post">
    <fieldset style="margin:0;border:none;padding:0;background:transparent">
      <legend style="padding:0;margin-bottom:1rem;font-size:1.05rem">Sửa cấu hình</legend>
      <%@ include file="keys.jspf" %>
      <%@ include file="config.jspf" %>
      <div class="form-actions" style="margin-top:1rem">
        <button class="btn-primary" name="action" value="edit">Lưu cấu hình</button>
      </div>
    </fieldset>
  </form>
</div>
<% } %>
<% if(!draft && part==null){ var rulesExperience=vn.edu.onlineexam.model.ExamExperience.from(e); %>
<section class="card">
  <h2>Bố cục trang làm bài và chính sách phát Audio</h2>
  <p><%=escape(rulesExperience.layoutDescription())%> <%=escape(rulesExperience.audioDescription())%></p>
</section>
<% } %>
</div>
<% } %>
<% if(part==null || Set.of("edit","customizePolicy","enforcement","webcam").contains(part)){ %>
<div data-exam-region="policy" style="display:contents">
<section class="card" id="anti-cheat">
  <h2>Cấu hình chống gian lận</h2>
  <p>Mẫu quy định thi: <strong><%=escape(vn.edu.onlineexam.util.PolicyLabels.display(rules.get("policy_name")))%></strong></p>
  <ul>
    <li>Chuyển tab và rời cửa sổ: <%=focus?"đang theo dõi":"tắt"%>. <% if(focus){ %>Cho phép chuyển tab <%=escape(rules.get("max_tab_switches"))%> lần. Rời cửa sổ chỉ ghi nhận sự kiện.<% } %></li>
    <li>Thoát toàn màn hình: <%=fullscreen?"đang theo dõi, giới hạn "+escape(rules.get("max_fullscreen_exits"))+" lần":"tắt"%>.</li>
    <% for(var rule:WarningRule.values()){var mode=rule.mode(e); %>
    <li><%=escape(rule.label)%> · <%=mode==null?"Theo quy định cũ":modeLabels.get(mode)%><% if(rule==WarningRule.PAGE_RELOAD && mode==WarningRule.Mode.OFFICIAL){ %>, từ lần thứ <%=escape(e.get("reload_warning_at"))%><% } %></li>
    <% } %>
    <li>Webcam: <%="REQUIRED".equals(e.get("webcam_mode"))?"bắt buộc trước khi bắt đầu":"OPTIONAL".equals(e.get("webcam_mode"))?"sinh viên có thể bật":"tắt"%>.</li>
    <% if("1".equals(String.valueOf(e.get("live")))){ %><li>Giảng viên có thể xem camera trực tiếp theo yêu cầu.</li><% } %>
    <% if("1".equals(String.valueOf(e.get("photo")))){ %><li>Lưu ảnh bằng chứng khi phát hiện bất thường · giữ 7 ngày.</li><% } %>
    <% if(!"OFF".equals(e.get("webcam_mode"))){ %>
    <li>Ngưỡng AI liên tục · không thấy mặt <%=escape(e.get("no_seconds"))%> giây · nhiều khuôn mặt <%=escape(e.get("many_seconds"))%> giây.</li><% } %>
    <li>Heartbeat mỗi 30 giây. Hệ thống ghi nhận mất liên lạc sau 90 giây, kết nối lại và các phiên đăng nhập đồng thời.</li>
  </ul>
  <p>Tự động kết thúc: <%="1".equals(e.get("enforced"))?"sau "+escape(e.get("warn_limit"))+" cảnh báo, trừ "+escape(e.get("penalty"))+" điểm":"tắt"%>.</p>
</section>
</div>
<% } %>
<% if(part==null || Set.of("edit","customizePolicy","enforcement").contains(part)){ %>
<% } %>
<% if(part==null || "webcam".equals(part)){ %>
<div data-exam-region="webcam" style="display:contents">
<% if(draft){ %>
<form data-exam-write method="post" class="card stack-form">
  <%@ include file="keys.jspf" %>
  <label>Webcam cho đề này<select name="cameraMode">
    <option value="OFF">Tắt</option>
    <option value="OPTIONAL" <%="OPTIONAL".equals(e.get("webcam_mode"))?"selected":""%>>Sinh viên có thể bật</option>
    <option value="REQUIRED" <%="REQUIRED".equals(e.get("webcam_mode"))?"selected":""%>>Bắt buộc kiểm tra trước khi bắt đầu</option>
  </select></label>
  <label><input type="checkbox" name="noFace" <%="1".equals(e.get("no_face"))?"checked":""%>> Phát hiện không có khuôn mặt</label>
  <label>Thời gian liên tục (giây)<input type="number" name="noFaceSeconds" min="1" max="120" required value="<%=escape(Objects.requireNonNullElse(e.get("no_seconds"),5))%>"></label>
  <label><input type="checkbox" name="manyFaces" <%="1".equals(e.get("many_faces"))?"checked":""%>> Phát hiện nhiều khuôn mặt</label>
  <label>Thời gian liên tục (giây)<input type="number" name="manyFaceSeconds" min="1" max="120" required value="<%=escape(Objects.requireNonNullElse(e.get("many_seconds"),3))%>"></label>
  <label><input type="checkbox" name="live" <%="1".equals(String.valueOf(e.get("live")))?"checked":""%>> Cho phép giảng viên xem camera theo yêu cầu</label>
  <label><input type="checkbox" name="photo" <%="1".equals(String.valueOf(e.get("photo")))?"checked":""%>> Lưu ảnh khi có tín hiệu AI (7 ngày)</label>
  <button name="action" value="webcam">Lưu cấu hình webcam</button>
</form><% } %></div><% } %>
<% if(part==null || Set.of("edit","customizePolicy","enforcement").contains(part)){ %>
<div data-exam-region="enforcement" style="display:contents">
<% if(draft){ %>
<form data-exam-write method="post" class="card stack-form">
  <%@ include file="keys.jspf" %>
  <h2>Kết thúc lượt theo cảnh báo</h2>
  <% var ruleHelp=Map.of(
       WarningRule.KEYBOARD_SHORTCUT,"Giới hạn lệnh in, lưu, xem mã nguồn hoặc mở cửa sổ nếu trình duyệt chuyển sự kiện cho trang. Clipboard theo quy tắc riêng.",
       WarningRule.PAGE_RELOAD,"Chỉ ghi khi tài liệu làm bài thực sự được tải lại. Ở chế độ chính thức, bắt đầu cộng từ lần được đặt bên dưới.",
       WarningRule.CONCURRENT_TAB_DETECTED,"Ghi nhận cửa sổ phụ dùng chung phiên. Khi bật, chỉ một cửa sổ được dùng để làm bài.",
       WarningRule.CONCURRENT_SESSION_DETECTED,"Ghi nhận đăng nhập khác cố mở cùng lượt. Khi bật, chỉ một cửa sổ được dùng để làm bài.");
     for(var rule:WarningRule.values()){
     var configured=rule.mode(e);
     boolean defaultOn=rule==WarningRule.WINDOW_BLUR?focus:rule==WarningRule.PASTE_ATTEMPT?paste:
       rule==WarningRule.NO_FACE?"1".equals(e.get("no_face")):rule==WarningRule.MULTIPLE_FACES?"1".equals(e.get("many_faces")):true;
     var selected=configured!=null?configured:rule.extended()?
         (rule==WarningRule.PAGE_RELOAD?WarningRule.Mode.REMIND:WarningRule.Mode.OFF):
         defaultOn?WarningRule.Mode.REMIND:WarningRule.Mode.OFF;
  %>
  <label<%=rule.extended()?" title=\""+escape(ruleHelp.get(rule))+"\"":""%>><%=escape(rule.label)%>
    <select name="mode_<%=rule.name()%>">
      <% for(var mode:WarningRule.Mode.values()){ %><option value="<%=mode.name()%>" <%=selected==mode?"selected":""%>><%=modeLabels.get(mode)%></option><% } %>
    </select>
    <% if(rule.extended()){ %><small><%=escape(ruleHelp.get(rule))%></small><% } %>
  </label>
  <% } %>
  <label>Bắt đầu tính cảnh báo tải lại từ lần
    <input type="number" min="1" max="100" name="reloadWarningAt" required value="<%=escape(e.get("reload_warning_at"))%>">
  </label>
  <p>Khi bật một trong hai quy tắc nhiều cửa sổ hoặc phiên, hệ thống chỉ cho một cửa sổ làm bài. Cấu hình từng quy tắc quyết định nhóm nào được ghi nhận và xử lý cảnh báo.</p>
  <p>Hai quy tắc khuôn mặt chỉ hoạt động khi webcam được bật. Chế độ được lưu ở đây ưu tiên hơn cờ theo dõi cũ.</p>
  <label><input type="checkbox" name="enforced" <%="1".equals(e.get("enforced"))?"checked":""%>> Tự động kết thúc lượt thi</label>
  <label>Tổng cảnh báo để kết thúc<input type="number" name="limit" min="1" value="<%=e.get("warn_limit")==null?"":escape(e.get("warn_limit"))%>"></label>
  <label>Điểm trừ<input type="number" name="penalty" min="0" step="0.01" value="<%=e.get("penalty")==null?"0":escape(e.get("penalty"))%>"></label>
  <p>Mỗi lần vượt giới hạn của một quy tắc tạo thêm một cảnh báo. Khi đạt tổng đã chọn, hệ thống chấm đáp án đã lưu và trừ điểm, thấp nhất là 0.</p>
  <button name="action" value="enforcement">Lưu quy định</button>
</form>
<% } %>
</div>
<% } %>
<% if(part==null || Set.of("edit","customizePolicy").contains(part)){ %>
<div data-exam-region="template" style="display:contents">
<% if(draft){ %>
<section class="card"><h2>Tạo hoặc tùy chỉnh mẫu giám sát</h2><form data-exam-write method="post" class="stack-form">
    <%@ include file="keys.jspf" %>
    <p>Lưu thành mẫu mới cho đề nháp này để có thể chọn lại khi tạo đề khác.</p>
    <label>Tên mẫu mới<input name="policyName" maxlength="150" required></label>
    <label><input type="checkbox" name="focus" <%=Set.of("1","true").contains(String.valueOf(rules.get("warn_on_focus_loss")))?"checked":""%>> Theo dõi ẩn trang và mất tiêu điểm</label>
    <label>Số lần ẩn trang tối đa mỗi lượt<input type="number" name="tabs" min="0" max="2147483647" required value="<%=rules.getOrDefault("max_tab_switches",0)%>"></label>
    <label><input type="checkbox" name="fullscreen" <%=Set.of("1","true").contains(String.valueOf(rules.get("require_fullscreen")))?"checked":""%>> Theo dõi thoát toàn màn hình</label>
    <label>Số lần thoát toàn màn hình tối đa mỗi lượt<input type="number" name="exits" min="0" max="2147483647" required value="<%=rules.getOrDefault("max_fullscreen_exits",0)%>"></label>
    <label><input type="checkbox" name="paste" <%=Set.of("1","true").contains(String.valueOf(rules.get("detect_paste")))?"checked":""%>> Ghi nhận thao tác dán</label>
    <button name="action" value="customizePolicy">Lưu và áp dụng mẫu mới</button>
  </form>
</section>
<% } %>
</div>
<% } %>
<% if(teacher){ BigDecimal total=detail.items().stream().map(i -> (BigDecimal)i.get("points")).reduce(BigDecimal.ZERO,BigDecimal::add); if(part==null){ %>
<div class="card" id="exam-questions">
<% } %>
<% if(part==null || Set.of("add","remove","revise").contains(part)){ %>
<div data-exam-region="questions" style="display:contents">
  <div class="card-header">
    <h2 class="card-title">Nội dung đề</h2>
    <span class="badge badge-purple"><%=detail.items().size()%> câu nguồn</span>
  </div>

  <div class="item-list">
  <% for(var item:detail.items()){  %>
    <article>
      <div class="inline-meta" style="margin-top:0">
        <strong>Câu ở vị trí <%=item.get("fixed_order")%></strong>
        <span class="badge badge-neutral">phiên bản <%=item.get("version_no")%></span>
        <span class="badge badge-green"><%=item.get("points")%> điểm</span>
      </div>
      <p class="description" style="margin-bottom:0"><%=escape(item.get("content"))%></p>
      <% if(draft){ %>
      <% if("1".equals(String.valueOf(e.get("explanations_enabled")))){ %>
      <details>
        <summary>Lời giải riêng của đề</summary>
        <form method="post">
          <%@ include file="keys.jspf" %>
          <input type="hidden" name="version" value="<%=item.get("question_version_id")%>">
          <label>Ưu tiên lời giải này khi công bố đáp án
            <textarea required name="explanation" maxlength="8000"><%=escape(Objects.toString(item.get("supplement"),""))%></textarea>
          </label>
          <button class="btn btn-sm" name="action" value="explain">Lưu lời giải</button>
        </form>
      </details>
      <% } %>
      <form data-exam-write class="exam-item-form" method="post">
        <%@ include file="keys.jspf" %>
        <input type="hidden" name="version" value="<%=item.get("question_version_id")%>">
        <label>Thứ tự <input type="number" name="position" min="0" required value="<%=item.get("fixed_order")%>"></label>
        <label>Điểm <input type="number" step=".01" min="0" max="99999.99" required name="points" value="<%=item.get("points")%>"></label>
        <button class="btn btn-sm btn-primary" name="action" value="revise">Lưu câu</button>
        <button class="btn btn-sm btn-danger" name="action" value="remove" formnovalidate>Loại khỏi đề</button>
      </form>
      <% } %>
    </article>
  <% } %>
  </div>

</div>
<% } if(part==null || Set.of("edit","add","remove","revise").contains(part)){ %>
  <p data-exam-region="question-summary" data-source-count="<%=detail.items().size()%>" class="alert alert-info" style="margin-bottom:0">
    Tập nguồn: <strong><%=detail.items().size()%></strong> câu · Tổng điểm nguồn: <strong><%=total%></strong>.
    Số câu mỗi lượt: <strong><%="RANDOM_PER_ATTEMPT".equals(e.get("selection_mode"))?e.get("question_count"):detail.items().size()%></strong>.
  </p>

  <% } if(draft){ if(part==null){ %>
  <div id="chon-cau-hoi" style="margin-top:1.25rem;padding-top:1.15rem;border-top:1px solid var(--border-subtle)">
    <h3 style="margin-bottom:.75rem">Chọn câu đã công bố</h3>
    <form data-exam-question-filter action="exams#chon-cau-hoi" class="filters" style="margin-bottom:1rem">
      <input type="hidden" name="id" value="<%=e.get("id")%>">
       <label>Ngân hàng <input name="bank" list="exam-bank-suggestions" autocomplete="off" value="<%=escape(Objects.toString(request.getParameter("bank"),""))%>"></label>
       <label>Chủ đề <input name="topic" list="exam-topic-suggestions" autocomplete="off" value="<%=escape(Objects.toString(request.getParameter("topic"),""))%>"></label>
       <% var bankSuggestions=new TreeSet<String>();
          var topicSuggestions=new TreeSet<String>();
          for(var hint:detail.filterSuggestions()){
              bankSuggestions.add((String)hint.get("bank_name"));
              if(hint.get("topic_name")!=null)topicSuggestions.add((String)hint.get("topic_name"));
          } %>
       <datalist id="exam-bank-suggestions"><% for(String hint:bankSuggestions){ %><option value="<%=escape(hint)%>"></option><% } %></datalist>
       <datalist id="exam-topic-suggestions"><% for(String hint:topicSuggestions){ %><option value="<%=escape(hint)%>"></option><% } %></datalist>
      <label>Độ khó
        <select name="difficulty">
          <option value="">Tất cả</option>
          <option <%="EASY".equals(request.getParameter("difficulty"))?"selected":""%>>EASY</option>
          <option <%="MEDIUM".equals(request.getParameter("difficulty"))?"selected":""%>>MEDIUM</option>
          <option <%="HARD".equals(request.getParameter("difficulty"))?"selected":""%>>HARD</option>
        </select>
      </label>
      <button class="btn">Lọc</button>
    </form>

<% } if(part==null || Set.of("add","remove","filterQuestions").contains(part)){ %>
<div data-exam-region="picker">
    <form data-exam-write class="filters" method="post">
      <%@ include file="keys.jspf" %>
      <label style="flex:2 1 260px">Câu hỏi
        <select required name="version">
          <% Set<Object> includedVersions=new HashSet<>();
             for(var item:detail.items()) includedVersions.add(item.get("question_version_id"));
             for(var v:detail.choices()){ if(includedVersions.contains(v.get("id"))) continue; %><option value="<%=v.get("id")%>"><%=escape(v.get("bank_name"))%> · <%=escape(v.get("content"))%></option><% } %>
        </select>
      </label>
      <label style="flex:0 1 120px">Thứ tự <input type="number" min="0" max="2147483647" name="position" placeholder="Cuối danh sách"></label>
      <label style="flex:0 1 120px">Điểm <input type="number" min="0" max="99999.99" step=".01" name="points" placeholder="Theo câu hỏi"></label>
      <button class="btn-primary" name="action" value="add">+ Thêm vào đề</button>
    </form>

</div>
<% } if(part==null || Set.of("add","remove","revise").contains(part)){ %>
<div data-exam-region="question-validation">
    <% if(total.signum()==0){ %>
      <p class="alert alert-danger" style="margin-top:.85rem;margin-bottom:0">Để công bố, đề cần có câu hỏi hợp lệ và tổng điểm lớn hơn 0.</p>
    <% } %>
  </div>
<% } if(part==null){ %></div><% } } if(part==null){ %></div><% } } %>
<% if(part==null){ %><div class="card exam-assignment" id="exam-assignments">
  <div class="card-header">
    <h2 class="card-title">Phân công thi</h2>
  </div>
<% } %>
<% if(part==null || Set.of("assign","reschedule","cancel","edit").contains(part)){ %>
<div data-exam-region="calendar" style="display:contents">
  <%@ include file="calendar.jspf" %>
</div>
<% } %>
<% if(part==null){ %>
  <% if(published){ %>
  <div class="assignment-editor">
    <h3>Thiết lập lịch theo đối tượng</h3>
    <p class="assignment-note">Nếu một sinh viên có nhiều lịch cùng hiệu lực cho đề này, hệ thống sẽ chặn bắt đầu lượt thi mới.</p>
    <% for(var scope:List.of("COURSE","STUDENT","CLASS","PUBLIC")){ var targets=Map.of("COURSE",detail.courses(),"CLASS",detail.classes(),"STUDENT",detail.students()).get(scope); %>
    <details class="assignment-panel" name="assignment-audience" <%=scope.equals("COURSE")?"open":""%>>
      <summary><%=Map.of("COURSE","Lớp học phần","STUDENT","Cá nhân","CLASS","Lớp hành chính","PUBLIC","Thi công khai").get(scope)%></summary>
      <form data-exam-write method="post">
        <%@ include file="keys.jspf" %>
        <input type="hidden" name="scope" value="<%=scope%>">
        <div class="assignment-fields">
          <% if(scope.equals("PUBLIC")){ %><p class="assignment-target">Mọi sinh viên có tài khoản đang hoạt động đều có thể tham gia.</p>
          <input type="hidden" name="target" value="<%=e.get("id")%>">
          <% } else { %><label class="assignment-target">Đối tượng
            <select name="target" required>
              <% for(var target:targets){ %><option value="<%=target.get("id")%>"><%=escape(target.get("label"))%> (#<%=target.get("id")%>)</option><% } %>
            </select>
          </label>
          <% } %>
          <input type="hidden" name="timeZone" value="VN">
          <label>Mở (UTC+7) <input name="opens" type="datetime-local" required></label>
          <label>Đóng (UTC+7) <input name="closes" type="datetime-local" required></label>
          <label>Số lượt tối đa <input type="number" min="1" max="32767" name="limit" placeholder="Bỏ trống nếu theo đề"></label>
          <div class="form-actions">
            <button class="btn-primary btn-sm" name="action" value="assign">Tạo lịch</button>
            <button class="btn btn-sm" name="action" value="reschedule">Cập nhật lịch</button>
          </div>
        </div>
      </form>
    </details>
    <% } %>
  </div>

<% } } %>
<% if(part==null || Set.of("assign","reschedule","cancel").contains(part)){ %>
<div data-exam-region="revoke" style="display:contents">
<% if(published){ %>
  <% if(!detail.schedule().isEmpty()){ %>
  <div class="form-actions" style="margin-top:.75rem;padding-top:.75rem;border-top:1px solid var(--border-subtle)">
    <% for(var slot:detail.schedule()){ %>
    <form data-exam-write method="post" style="margin:0">
      <%@ include file="keys.jspf" %>
      <input type="hidden" name="scope" value="<%=slot.get("scope")%>">
      <input type="hidden" name="target" value="<%=slot.get("target")%>">
      <button class="btn btn-sm btn-danger" name="action" value="cancel">Thu hồi lịch <%=slot.get("scope")%> #<%=slot.get("target")%></button>
    </form>
    <% } %>
  </div>
  <% } %>
  <% } %>
</div>
<% } %>
<% if(part==null){ %>
</div>

<script src="<%=examAsset(application,"js/async-form.js")%>"></script>
<script src="<%=examAsset(application,"js/exam-experience.js")%>" defer></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
<% } %>
