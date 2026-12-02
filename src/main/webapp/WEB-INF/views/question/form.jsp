<%@ page contentType="text/html; charset=UTF-8" %><%@ include file="common.jspf" %>
<%@ page import="vn.edu.onlineexam.service.QuestionMedia" %>
<%
  var detail=(Detail)request.getAttribute("detail");
  boolean create=detail==null;
  var source=create?(Detail)request.getAttribute("copySource"):detail;
  Map<String,Object> row=source==null?Map.of():source.row();
  var choices=(List<Map<String,Object>>)request.getAttribute("choices");
  String relation=questions?"bank":"subject";
  String heading=(create?"Tạo":"Sửa")+" "+title.toLowerCase(java.util.Locale.ROOT);
  request.setAttribute("pageCrumb", heading);
%>
<% boolean partial=Boolean.TRUE.equals(request.getAttribute("crudPartial")); if(!partial){ %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=heading%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=root%>/assets/css/app.css">
  <link rel="stylesheet" href="<%=root%>/assets/css/subjects.css">
</head>
<body>
<%@ include file="../layout/app-shell-start.jspf" %>

<a class="back-link" href="<%=base%>">← Danh sách <%=title.toLowerCase(java.util.Locale.ROOT)%></a>
<div class="page-header">
  <div class="page-header-info"><h1><%=heading%></h1></div>
</div>

<% } %>
<div data-crud-region="catalog">
<div class="card form-card">
  <form data-crud-write class="subject-form" method="post" <%=questions?"enctype=\"multipart/form-data\"":""%> action="<%=base%>/<%=create?"new":"edit"%>">
    <input type="hidden" name="csrf" value="<%=h(session.getAttribute("csrf"))%>">
    <% if(questions){ %>
      <input type="hidden" name="saveKey" value="<%=h(request.getAttribute("questionSaveKey"))%>" data-save-result="<%=base%>/save-result">
    <% } %>
    <% if(!create){ %>
      <input type="hidden" name="id" value="<%=h(row.get("id"))%>">
      <input type="hidden" name="stamp" value="<%=h(row.get("stamp"))%>">
      <input type="hidden" name="<%=relation%>" value="<%=h(row.get(relation+"_id"))%>">
      <p class="alert alert-info"><%=questions?"Ngân hàng":"Môn học"%>: <strong><%=h(row.get(questions?"bank_name":"subject_code"))%></strong></p>
    <% } else { %>
      <label><%=questions?"Ngân hàng":"Môn học"%> *
        <select required name="<%=relation%>">
          <option value="">Chọn</option>
          <% for(var o:choices){ %><option value="<%=h(o.get("id"))%>" <%=Objects.equals(o.get("id"),row.get(relation+"_id"))?"selected":""%>><%=h(o.get("label"))%></option><% } %>
        </select>
      </label>
    <% } %>

    <% if(!questions){ %>
      <label>Tên <%=title.toLowerCase(java.util.Locale.ROOT)%> *
        <input required maxlength="<%=topics?150:200%>" name="name" value="<%=h(row.get("label"))%>">
      </label>
    <% } %>

    <% if(topics){ %>
      <div class="form-grid-2">
        <label>Mã chủ đề *<input required maxlength="30" name="code" value="<%=h(row.get("topic_code"))%>"></label>
        <label>Mã chủ đề cha (tùy chọn)
          <select name="parent" data-topic-parent>
            <option value="">Không có chủ đề cha</option>
            <% for(var parent:(List<Map<String,Object>>)request.getAttribute("parentChoices")){
                 if(!create && (!Objects.equals(parent.get("subject_id"),row.get("subject_id")) || Objects.equals(parent.get("id"),row.get("id"))))continue; %>
              <option value="<%=h(parent.get("id"))%>" data-subject="<%=h(parent.get("subject_id"))%>" <%=Objects.equals(parent.get("id"),row.get("parent_topic_id"))?"selected":""%>><%=h(parent.get("topic_code"))%> · <%=h(parent.get("topic_name"))%></option>
            <% } %>
          </select>
        </label>
      </div>
      <label>Thứ tự *<input required type="number" min="0" name="order" value="<%=create?"0":h(row.get("display_order"))%>"></label>
    <% } %>

    <% if(banks){ %>
      <label>Mô tả<textarea name="description"><%=h(row.get("description"))%></textarea></label>
      <label>Hiển thị
        <select name="visibility">
          <option>PRIVATE</option>
          <option <%="SHARED".equals(row.get("visibility"))?"selected":""%>>SHARED</option>
        </select>
      </label>
    <% } %>

    <% if(questions){ %>
      <div class="form-grid-2">
        <label>Mã chủ đề (tùy chọn)
          <input name="topicCode" maxlength="30" list="question-topic-options" autocomplete="off" value="<%=h(row.get("topic_code"))%>">
        </label>
        <datalist id="question-topic-options"></datalist>
        <template id="question-topic-source">
          <% for(var topic:(List<Map<String,Object>>)request.getAttribute("topicChoices")){ %>
            <option data-bank="<%=h(topic.get("bank_id"))%>" value="<%=h(topic.get("topic_code"))%>" label="<%=h(topic.get("topic_name"))%>"></option>
          <% } %>
        </template>
        <label>Điểm mặc định *<input required type="number" min="0" max="99999.99" step="0.01" name="points" value="<%=source==null?"1":h(row.get("default_points"))%>"></label>
      </div>
      <div class="form-grid-2">
        <label>Loại câu
          <select name="type">
            <option value="SINGLE_CHOICE">Một đáp án đúng</option>
            <option value="MULTIPLE_CHOICE" <%="MULTIPLE_CHOICE".equals(row.get("question_type"))?"selected":""%>>Nhiều đáp án đúng</option>
          </select>
        </label>
        <label>Độ khó
          <select name="difficulty">
            <% for(String d:List.of("EASY","MEDIUM","HARD")){ %><option <%=d.equals(row.get("difficulty"))?"selected":""%>><%=d%></option><% } %>
          </select>
        </label>
      </div>
      <label>Nội dung *<textarea required name="content" rows="5"><%=h(row.get("label"))%></textarea></label>
      <div class="form-grid-2">
        <label>Ảnh câu hỏi <small>PNG hoặc JPEG, tối đa <%=QuestionMedia.MAX_IMAGE_MB%> MB.</small>
          <input type="file" name="questionImage" accept="image/png,image/jpeg" data-max-bytes="<%=QuestionMedia.MAX_IMAGE_BYTES%>" data-size-error="Ảnh câu hỏi tối đa <%=QuestionMedia.MAX_IMAGE_MB%> MB.">
        </label>
        <label>Âm thanh câu hỏi <small>MP3 hoặc WAV, tối đa <%=QuestionMedia.MAX_AUDIO_MB%> MB.</small>
          <input type="file" name="questionAudio" accept="audio/mpeg,audio/wav,.mp3,.wav" data-max-bytes="<%=QuestionMedia.MAX_AUDIO_BYTES%>" data-size-error="Âm thanh câu hỏi tối đa <%=QuestionMedia.MAX_AUDIO_MB%> MB.">
        </label>
      </div>
      <small>Tổng dung lượng yêu cầu lưu tối đa <%=QuestionMedia.MAX_REQUEST_BYTES/(1024*1024)%> MB, gồm nội dung và tệp đính kèm.</small>
      <label>Giải thích<textarea name="explanation" rows="3"><%=h(row.get("explanation"))%></textarea></label>

      <div id="answers">
      <% var answers=new ArrayList<Answer>(); if(source!=null) answers.addAll(source.options());
         while(answers.size()<2) answers.add(new Answer("",false));
         for(int i=0;i<answers.size();i++){ var a=answers.get(i); %>
        <fieldset>
          <legend>Phương án</legend>
          <label>Nội dung<textarea required name="option"><%=h(a.text())%></textarea></label>
          <div class="answer-editor-row">
            <label class="check-label"><input type="checkbox" name="correct" value="<%=i%>" <%=a.correct()?"checked":""%>> <span>Đáp án đúng</span></label>
            <button type="button" class="btn btn-sm btn-danger remove">Bỏ phương án</button>
          </div>
        </fieldset>
      <% } %>
      </div>
      <div>
        <button type="button" class="btn btn-soft" id="add">+ Thêm phương án</button>
      </div>

    <% } %>

    <div class="form-actions">
      <button class="btn-primary">Lưu</button>
      <a class="btn" href="<%=base%>">Hủy</a>
    </div>
  </form>
</div>

</div>
<% if(!partial){ %>
<%@ include file="../layout/app-shell-end.jspf" %>
<script src="<%=root%>/assets/js/question-editor.js"></script>
<script src="<%=root%>/assets/js/async-form.js"></script>
</body>
</html>
<% } %>
