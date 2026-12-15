<%@ page pageEncoding="UTF-8" %>
<% request.setAttribute("pageCrumb", "Kiểm tra quyền vào thi"); %>
<%@ include file="../exam/header.jspf" %>
<%@ page import="vn.edu.onlineexam.service.AttemptService.*" %>
<% var p=(Admission)request.getAttribute("admission");
   boolean focused=Boolean.TRUE.equals(request.getAttribute("focusedExam")); %>
<% if(!p.enforcement().isEmpty()){ %><p class="alert alert-info"><%=escape(p.enforcement())%></p><% } %>

<% if(!focused){ %><a class="back-link" href="schedule">← Quay lại lịch thi</a><% } %>

<div class="card form-card">
  <% if(focused){ %><div class="exam-prep-theme"><%@ include file="../layout/theme-picker.jspf" %></div><% } %>
  <div class="task-card-tags">
    <span class="badge badge-purple">Chuẩn bị làm bài</span>
    <% if(p.open()!=0){ %><span class="badge badge-pink">Đang có lượt mở</span><% } %>
  </div>
  <h1 style="margin-bottom:.75rem"><%=escape(p.title())%></h1>

  <% if(p.experience().sequential() && p.instructions()!=null){ %>
  <p class="alert alert-info"><%=escape(p.instructions())%></p>
  <% } %>
  <dl class="detail-grid" style="margin-bottom:1.15rem">
    <div class="detail-item"><dt>Lượt đã ghi nhận</dt><dd><%=p.used()%></dd></div>
    <% if(p.limit()!=null){ %>
      <div class="detail-item"><dt>Giới hạn lượt</dt><dd><%=p.limit()%></dd></div>
      <div class="detail-item"><dt>Còn có thể bắt đầu</dt><dd><%=Math.max(0,p.limit()-p.used())%></dd></div>
    <% } %>
  </dl>
  <p><strong>Bố cục trang làm bài</strong> · <%=escape(p.experience().layoutDescription())%></p>
  <p><strong>Chính sách phát Audio</strong> · <%=escape(p.experience().audioDescription())%></p>

  <% if(!p.message().isEmpty()){ %>
    <p class="alert alert-danger"><%=escape(p.message())%></p>
  <% } %>

  <% if(!focused && (p.open()!=0 || p.message().isEmpty())){ %>
    <a class="btn btn-primary" id="exam-launch" href="?action=workspace&amp;exam=${exam}" hidden>Mở cửa sổ thi</a>
    <p id="exam-window-status" role="status" hidden></p>
    <script src="<%=examAsset(application,"js/exam-window.js")%>" defer></script>
  <% } %>
  <div id="exam-preflight" data-fullscreen="<%=p.fullscreen()%>">
  <% if(focused && p.fullscreen() && (p.open()!=0 || p.message().isEmpty())){ %>
    <p>Thao tác bắt đầu hoặc tiếp tục sẽ yêu cầu trình duyệt mở toàn màn hình theo quy định của đề.</p>
  <% } %>
  <% if(!"OFF".equals(p.webcam()) && p.message().isEmpty() && p.open()==0){ %><%@ include file="webcam.jspf" %><% } %>
  <div class="form-actions">
    <% if(p.open()!=0){ %>
      <a class="btn btn-primary" data-exam-resume href="?action=take&amp;id=<%=p.open()%><%=focused?"&amp;focus=1":""%>">Tiếp tục lượt đang thi</a>
    <% } else if(p.message().isEmpty()){ %>
      <form method="post" action="attempts" style="margin:0">
        <input type="hidden" name="csrf" value="${sessionScope.csrf}">
        <input type="hidden" name="exam" value="${exam}">
        <input type="hidden" name="previous" value="<%=p.previous()%>">
        <% if(focused){ %><input type="hidden" name="focus" value="1"><% } %>
        <% if("REQUIRED".equals(p.webcam())){ %><input type="hidden" name="cameraReady"><% } %>
        <button <%="REQUIRED".equals(p.webcam())?"disabled":""%> class="btn-primary" name="action" value="start">Bắt đầu làm bài</button>
      </form>
      <p id="exam-start-status" role="status" hidden></p>
      <a id="exam-start-navigation" class="btn" hidden>Tiếp tục vào phòng thi</a>
    <% } %>
    <% if(!focused){ %><a class="btn" href="schedule">Lịch thi</a>
    <a class="btn" href="attempts">Lịch sử lượt thi</a><% } %>
  </div>
  </div>
</div>

<%@ include file="../layout/app-shell-end.jspf" %>
</body>
</html>
