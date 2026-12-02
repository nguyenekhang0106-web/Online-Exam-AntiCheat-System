<%@ page pageEncoding="UTF-8" contentType="text/html; charset=UTF-8" %>
<%@ page import="static vn.edu.onlineexam.util.ExamAssets.examAsset" %>
<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Cửa sổ thi | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=examAsset(application,"css/app.css")%>">
  <link rel="stylesheet" href="<%=examAsset(application,"css/attempt-focus.css")%>">
  <script src="<%=examAsset(application,"js/exam-window.js")%>" defer></script>
</head>
<body class="exam-workspace">
  <section id="exam-frame-recovery" hidden>
    <p role="status">Chưa mở được trang thi. Kiểm tra kết nối hoặc đăng nhập lại rồi thử mở lượt đang có.</p>
    <button type="button" class="btn" id="exam-frame-retry">Tải lại trang chuẩn bị</button>
  </section>
  <iframe id="exam-frame" title="Cửa sổ làm bài thi" allow="fullscreen; camera"
      src="attempts?action=start&amp;exam=${exam}&amp;focus=1"></iframe>
</body>
</html>
