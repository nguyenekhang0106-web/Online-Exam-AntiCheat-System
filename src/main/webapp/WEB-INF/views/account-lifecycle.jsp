<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" import="vn.edu.onlineexam.util.Html" %>
<%
  boolean isRegistration = Boolean.TRUE.equals(request.getAttribute("isRegistration"));
  String stage = (String) request.getAttribute("stage");
  String ctx = request.getContextPath();
  String route = ctx + (isRegistration ? "/register" : "/forgot-password");
  String title = isRegistration ? "Đăng ký tài khoản" : "Quên mật khẩu";
  if ("otp".equals(stage)) title = "Xác thực email";
  else if ("pending".equals(stage)) title = "Đang chờ phê duyệt";
  else if ("reset".equals(stage)) title = "Đặt lại mật khẩu";
  String token = Html.escape(session.getAttribute("csrf"));
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=title%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=ctx%>/assets/css/app.css">
  <script defer src="<%=ctx%>/assets/js/password-visibility.js"></script>
  <script defer src="<%=ctx%>/assets/js/account-lifecycle.js"></script>
</head>
<body>
<div class="public-shell">
  <header class="public-nav">
    <a class="btn btn-sm" href="<%=ctx%>/home">DUT Online Exam</a>
    <a class="btn btn-sm" href="<%=ctx%>/login">Đăng nhập</a>
  </header>
  <main class="public-main">
    <div class="auth-card">
      <header class="auth-header"><h1><%=title%></h1></header>
      <% if (request.getAttribute("formError") != null) { %>
      <p class="exam-feedback" role="alert"><%=Html.escape(request.getAttribute("formError"))%></p>
      <% } %>
      <% if ("pending".equals(stage)) { %>
      <p class="exam-feedback is-success-banner" role="status">Đã xác thực email. Nhà trường sẽ đối soát hồ sơ và liên kết lớp trước khi bạn có thể đăng nhập.</p>
      <a class="btn btn-primary" href="<%=ctx%>/login">Về trang đăng nhập</a>
      <% } else if ("otp".equals(stage)) { %>
      <p class="page-subtitle" role="status"><%=Html.escape(request.getAttribute("genericNotice"))%></p>
      <form class="auth-form" method="post" action="<%=route%>" data-account-form>
        <input type="hidden" name="csrf" value="<%=token%>">
        <input type="hidden" name="action" value="verify">
        <label>Mã xác thực (6 chữ số)
          <input class="account-otp-input" name="otp" required inputmode="numeric" autocomplete="one-time-code"
                 minlength="6" maxlength="6" pattern="[0-9]{6}" data-account-otp>
        </label>
        <button class="btn-primary">Xác thực mã</button>
      </form>
      <form class="account-secondary-form" method="post" action="<%=route%>" data-account-form>
        <input type="hidden" name="csrf" value="<%=token%>">
        <input type="hidden" name="action" value="resend">
        <button class="btn" data-resend-seconds="<%=request.getAttribute("resendSeconds")%>">Gửi lại mã</button>
        <a href="<%=route%>">Nhập lại email</a>
      </form>
      <% } else { boolean resetting = "reset".equals(stage); %>
      <% if (!resetting) { %>
      <p class="page-subtitle"><%=isRegistration ? "Xác thực email để gửi yêu cầu cấp tài khoản sinh viên." : "Nhập email đã dùng để đăng nhập. Nếu đủ điều kiện, bạn sẽ nhận được mã xác thực."%></p>
      <% } %>
      <form class="auth-form" method="post" action="<%=route%>" data-account-form>
        <input type="hidden" name="csrf" value="<%=token%>">
        <input type="hidden" name="action" value="<%=resetting ? "reset" : "start"%>">
        <% if (!resetting) { %>
        <% if (isRegistration) { %>
        <label>Họ và tên<input name="name" required maxlength="150" autocomplete="name" value="<%=Html.escape(request.getParameter("name") == null ? "" : request.getParameter("name"))%>"></label>
        <% } %>
        <label>Email<input type="email" name="email" required maxlength="254" autocomplete="email" value="<%=Html.escape(request.getParameter("email") == null ? "" : request.getParameter("email"))%>"></label>
        <% if (isRegistration) { %>
        <label>Số điện thoại<input type="tel" name="phone" maxlength="20" autocomplete="tel" value="<%=Html.escape(request.getParameter("phone") == null ? "" : request.getParameter("phone"))%>"></label>
        <% } } %>
        <% if (isRegistration || resetting) { %>
        <div>
          <label for="account-new-password"><%=resetting ? "Mật khẩu mới" : "Mật khẩu"%></label>
          <div class="auth-password-field">
            <input id="account-new-password" type="password" name="password" minlength="12" maxlength="1024" required autocomplete="new-password">
            <button class="btn btn-sm" type="button" aria-controls="account-new-password" data-password-visibility hidden>Hiện mật khẩu</button>
          </div>
        </div>
        <label>Xác nhận mật khẩu
          <input type="password" name="confirmation" minlength="12" maxlength="1024" required autocomplete="new-password">
        </label>
        <p class="small muted">Dùng ít nhất 12 ký tự.</p>
        <% } %>
        <button class="btn-primary"><%=resetting ? "Lưu mật khẩu mới" : "Gửi mã xác thực"%></button>
      </form>
      <% } %>
    </div>
  </main>
</div>
</body>
</html>
