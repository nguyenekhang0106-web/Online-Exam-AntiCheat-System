<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb", "Đề thi"); %>
<%@ include file="header.jspf" %>

<div class="page-header">
  <div class="page-header-info">
    <h1>Đề thi</h1>
    <p class="page-subtitle">Tìm kiếm, biên soạn, công bố và phân công lịch thi.</p>
  </div>
  <% if(request.getAttribute("subjects")!=null){ %>
  <div class="page-actions">
    <a class="btn btn-primary" href="#create-exam">+ Tạo đề nháp</a>
  </div>
  <% } %>
</div>

<div class="filter-card">
  <form class="filters">
    <label>Tìm theo tên
      <input list="exam-titles" maxlength="200" name="q" placeholder="Nhập tên đề thi…" value="<%=escape(Objects.toString(request.getParameter("q"),""))%>">
    </label>
    <datalist id="exam-titles">
      <% for(String suggestion:(List<String>)request.getAttribute("titleSuggestions")){ %>
        <option value="<%=escape(suggestion)%>"></option>
      <% } %>
    </datalist>
    <label>Trạng thái
      <select name="status">
        <% for(String state:List.of("","DRAFT","PUBLISHED","CLOSED","ARCHIVED")){ %><option value="<%=state%>" <%=state.equals(request.getParameter("status"))?"selected":""%>><%=state.isEmpty()?"Tất cả":state%></option><% } %>
      </select>
    </label>
    <label>Sắp xếp
      <select name="sort">
        <option value="latest">Mới nhất</option>
        <option value="oldest" <%="oldest".equals(request.getParameter("sort"))?"selected":""%>>Cũ nhất</option>
        <option value="title" <%="title".equals(request.getParameter("sort"))?"selected":""%>>Tên đề</option>
      </select>
    </label>
    <% int pg=(int)request.getAttribute("pageNumber"); var rows=(List<Map<String,Object>>)request.getAttribute("rows"); %>
    <button class="btn-primary" name="page" value="1">Tìm</button>
    <% if(pg>1){ %><button class="btn" name="page" value="<%=pg-1%>">← Trang trước</button><% } %>
    <% if(rows.size()>20){ %><button class="btn" name="page" value="<%=pg+1%>">Trang sau →</button><% } %>
  </form>
</div>

<% if(rows.isEmpty()){ %>
  <div class="empty-state">Không tìm thấy đề thi.</div>
<% } else { %>
<div class="schedule-list">
  <% for(var row:rows.stream().limit(20).toList()){ %>
  <article>
    <div class="task-card-tags">
      <span class="<%=uiBadge(row.get("status"))%>"><%=escape(row.get("status"))%></span>
      <span class="badge badge-purple"><%=escape(row.get("subject_name"))%></span>
    </div>
    <h3 style="margin-bottom:.45rem"><a href="?id=<%=row.get("id")%>"><%=escape(row.get("title"))%></a></h3>
    <div class="task-card-foot">
      <span>Tối đa <%=row.get("max_attempts")%> lượt</span>
      <a class="btn btn-sm btn-soft" href="?id=<%=row.get("id")%>">Mở chi tiết →</a>
    </div>
  </article>
  <% } %>
</div>
<% } %>

<% if(request.getAttribute("subjects")!=null){
   var submittedErrors=(Map<String,String>)request.getAttribute("createErrors");
   Map<String,Object> e=new HashMap<>();
   if(submittedErrors!=null){
     e.put("sequential_mode","SEQUENTIAL".equals(request.getParameter("navigation"))?1:0);
     e.put("review_enabled","on".equals(request.getParameter("review"))?1:0);
     e.put("explanations_enabled","on".equals(request.getParameter("explanations"))?1:0);
     var formKeys=Map.ofEntries(Map.entry("title","title"),Map.entry("policy","policy_id"),Map.entry("mode","selection_mode"),
        Map.entry("count","question_count"),Map.entry("duration","duration_minutes"),Map.entry("attempts","max_attempts"),
        Map.entry("pass","pass_percentage"),Map.entry("instructions","instructions"),Map.entry("scorePolicy","attempt_score_policy"),
        Map.entry("resultRelease","result_release_mode"),Map.entry("answerRelease","answer_release_mode"));
     formKeys.forEach((input,column)->{String value=request.getParameter(input);if(value!=null)e.put(column,value);});
     if("".equals(e.get("policy_id")))e.remove("policy_id");
     e.put("shuffle_questions","on".equals(request.getParameter("shuffleQuestions")));
     e.put("shuffle_options","on".equals(request.getParameter("shuffleOptions")));
   } %>
<div class="card" id="create-exam">
  <div class="card-header">
    <h2 class="card-title">Tạo đề nháp</h2>
    <span class="badge badge-pink">DRAFT</span>
  </div>
  <form data-exam-write data-exam-create method="post" action="<%=request.getContextPath()%>/teacher/exams#create-exam" class="stack-form" style="max-width:100%">
    <input type="hidden" name="csrf" value="${sessionScope.csrf}">
    <label>Môn học *
      <select name="subject" required<%=submittedErrors==null?"":examFieldAttributes(submittedErrors,"subject")%>>
        <option value="">Chọn môn học</option>
        <% for(var subject:(List<Map<String,Object>>)request.getAttribute("subjects")){ %><option value="<%=subject.get("id")%>" <%=String.valueOf(subject.get("id")).equals(request.getParameter("subject"))?"selected":""%>><%=escape(subject.get("label"))%></option><% } %>
      </select>
      <%=submittedErrors==null?"":examFieldError(submittedErrors,"subject")%>
    </label>
    <%@ include file="config.jspf" %>
    <div class="form-actions">
      <button class="btn-primary" name="action" value="create">Tạo đề</button>
    </div>
  </form>
</div>
<% } %>

<script src="<%=examAsset(application,"js/async-form.js")%>"></script>
<script src="<%=examAsset(application,"js/exam-experience.js")%>" defer></script>
<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
