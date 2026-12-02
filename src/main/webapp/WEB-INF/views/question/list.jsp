<%@ page contentType="text/html; charset=UTF-8" %><%@ include file="common.jspf" %>
<%
  var result=(Page)request.getAttribute("result");
  var f=result.filter();
  request.setAttribute("pageCrumb", title);
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=title%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=root%>/assets/css/app.css">
  <link rel="stylesheet" href="<%=root%>/assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<div class="page-header">
  <div class="page-header-info">
    <h1><%=title%></h1>
    <p class="page-subtitle">Quản lý và tra cứu <%=title.toLowerCase(java.util.Locale.ROOT)%> theo môn học.</p>
  </div>
  <% if(manage){ %>
  <div class="page-actions">
    <a class="btn btn-primary" href="<%=base%>/new">+ Tạo mới</a>
  </div>
  <% } %>
</div>

<div class="filter-card">
  <form class="filters" id="filters" method="get">
    <label>Tìm kiếm
      <input <%=banks?"list=\"bank-names\"":questions?"list=\"question-names\"":"list=\"topic-names\""%> maxlength="254" name="q" value="<%=h(f.term())%>">
    </label>
    <% if(topics || banks){
       var choices=(List<Map<String,Object>>)request.getAttribute("filterChoices");
       var subjects=new LinkedHashMap<Long,String>();
       for(var opt:choices)subjects.put(((Number)opt.get("subject_id")).longValue(),(String)opt.get("subject_code")); %>
    <label>Mã môn
      <select name="subject"><option value="">Tất cả</option>
        <% for(var opt:subjects.entrySet()){ %><option value="<%=opt.getKey()%>" <%=opt.getKey()==f.subject()?"selected":""%>><%=h(opt.getValue())%></option><% } %>
      </select>
    </label>
    <% if(banks){
       Set<String> names=new LinkedHashSet<>();
       for(var opt:choices){
         if((f.subject()==0 || f.subject()==((Number)opt.get("subject_id")).longValue())
             && (f.state().isEmpty() || f.state().equals(opt.get("visibility"))))names.add((String)opt.get("bank_name"));
       } %>
      <datalist id="bank-names">
        <% for(String name:names){ %><option value="<%=h(name)%>"></option><% } %>
      </datalist>
    <% } else { %>
    <datalist id="topic-names">
      <% for(var opt:choices){
           if(f.subject()!=0 && f.subject()!=((Number)opt.get("subject_id")).longValue())continue;
           if(f.topic()!=0 && f.topic()!=((Number)opt.get("id")).longValue())continue; %>
        <option value="<%=h(opt.get("topic_code"))%>" label="<%=h(opt.get("topic_name"))%>"></option>
        <option value="<%=h(opt.get("topic_name"))%>" label="<%=h(opt.get("topic_code"))%>"></option>
      <% } %>
    </datalist>
    <label>Mã chủ đề
      <select name="topic"><option value="">Tất cả</option>
        <% for(var opt:choices){long topicId=((Number)opt.get("id")).longValue(); %>
          <option value="<%=topicId%>" <%=topicId==f.topic()?"selected":""%>><%=h(opt.get("topic_code"))%> · <%=h(opt.get("subject_code"))%></option>
        <% } %>
      </select>
    </label>
    <% } } else { %>
    <%
      var choices=(List<Map<String,Object>>)request.getAttribute("questionChoices");
      Set<String> subjectCodes=new TreeSet<>(),topicCodes=new TreeSet<>(),suggestions=new LinkedHashSet<>();
      for(var opt:choices){
        subjectCodes.add((String)opt.get("subject_code"));
        if(!f.subjectCode().isEmpty() && !f.subjectCode().equalsIgnoreCase((String)opt.get("subject_code")))continue;
        if(opt.get("topic_code")!=null)topicCodes.add((String)opt.get("topic_code"));
        if(!f.topicCode().isEmpty() && !f.topicCode().equalsIgnoreCase((String)opt.get("topic_code")))continue;
        suggestions.add((String)opt.get("bank_name"));
        if(opt.get("suggestion")!=null)suggestions.add((String)opt.get("suggestion"));
      } %>
    <datalist id="question-names"><% for(String v:suggestions){ %><option value="<%=h(v)%>"></option><% } %></datalist>
    <label>Mã môn<input name="subjectCode" list="question-subjects" placeholder="Tất cả" value="<%=h(f.subjectCode())%>"></label>
    <datalist id="question-subjects"><% for(String v:subjectCodes){ %><option value="<%=h(v)%>"></option><% } %></datalist>
    <label>ID ngân hàng<input min="1" type="number" name="bank" value="<%=f.bank()>0?f.bank():""%>"></label>
    <label>Mã chủ đề<input name="topicCode" list="question-topics" placeholder="Tất cả" value="<%=h(f.topicCode())%>"></label>
    <datalist id="question-topics"><% for(String v:topicCodes){ %><option value="<%=h(v)%>"></option><% } %></datalist>
    <% } %>    <% for(String key:questions?List.of("state","type","difficulty"):banks?List.of("state"):List.<String>of()){
       String[] vals=key.equals("type")?new String[]{"SINGLE_CHOICE","MULTIPLE_CHOICE"}:key.equals("difficulty")?new String[]{"EASY","MEDIUM","HARD"}:banks?new String[]{"PRIVATE","SHARED"}:new String[]{"DRAFT","PUBLISHED","ARCHIVED"};
       String current=key.equals("type")?f.type():key.equals("difficulty")?f.difficulty():f.state(); %>
      <label><%=key.equals("type")?"Loại câu":key.equals("difficulty")?"Độ khó":banks?"Hiển thị":"Trạng thái"%>
        <select name="<%=key%>">
          <option value="">Tất cả</option>
          <% for(String val:vals){ %><option <%=val.equals(current)?"selected":""%>><%=val%></option><% } %>
        </select>
      </label>
    <% } %>
    <label>Sắp theo
      <select name="sort">
        <option value="id">ID</option>
        <option value="name" <%=f.sort().equals("name")?"selected":""%>><%=questions?"Tên ngân hàng":"Tên"%></option>
      </select>
    </label>
    <label>Thứ tự
      <select name="direction">
        <option value="ASC">Tăng</option>
        <option value="DESC" <%=f.descending()?"selected":""%>>Giảm</option>
      </select>
    </label>
    <label>Số dòng
      <input name="size" type="number" min="1" max="100" value="<%=f.size()%>">
    </label>
    <button class="btn-primary">Tìm</button>
  </form>
</div>

<% if(result.rows().isEmpty()){ %>
  <div class="empty-state">Không tìm thấy dữ liệu.</div>
<% } else { %>
<div class="results">
  <table>
    <thead>
      <tr>
        <th>ID</th>
        <th><%=title%></th>
        <th>Môn</th><% if(questions){ %><th>Tác giả</th><% } %>
        <th><%=topics?"Mã chủ đề":banks?"Số câu":"Trạng thái"%></th><% if(questions){ %><th>Chi tiết</th><% } %>
      </tr>
    </thead>
    <tbody>
    <% for(var row:result.rows()){ %>
      <tr>
        <td>#<%=h(row.get("id"))%></td>
        <td class="cell-main"><a href="<%=base%>/detail?id=<%=h(row.get("id"))%>"><%=h(row.get("label"))%></a></td>
        <td><span class="badge badge-purple"><%=h(row.get("subject_code"))%></span> <%=(topics || questions)?h(row.get("subject_name")):""%></td>
        <% if(questions){ %><td><%=h(row.get("author_name"))%></td><% } %>
        <td>
          <% Object colVal = row.get(topics?"topic_code":banks?"question_count":"status"); %>
          <% if(questions){ %><span class="<%=uiBadge(colVal)%>"><%=h(colVal)%></span>
          <% } else if(banks){ %><span class="badge badge-neutral"><%=h(colVal)%> câu</span>
          <% } else { %><strong><%=h(colVal)%></strong><% } %>
        </td>
        <% if(questions){ %><td><a class="btn btn-sm" href="<%=base%>/detail?id=<%=h(row.get("id"))%>">Xem chi tiết</a></td><% } %>
      </tr>
    <% } %>
    </tbody>
  </table>
</div>
<% } %>

<nav class="pagination" aria-label="Phân trang">
  <p>Trang <%=f.page()%></p>
  <div class="pagination-btns">
    <% if(f.page()>1){ %><button class="btn btn-sm" form="filters" name="page" value="<%=f.page()-1%>">← Trang trước</button><% } %>
    <% if(result.more()){ %><button class="btn btn-sm" form="filters" name="page" value="<%=f.page()+1%>">Trang sau →</button><% } %>
  </div>
</nav>

<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
