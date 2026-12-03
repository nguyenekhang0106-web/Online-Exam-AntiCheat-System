<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" import="vn.edu.onlineexam.util.Html" %>
<%
  boolean isRegistration = Boolean.TRUE.equals(request.getAttribute("isRegistration"));
  String stage = (String) request.getAttribute("stage");
  String ctx = request.getContextPath();
  String route = ctx + (isRegistration ? "/register" : "/forgot-password");
  String registrationStatus = (String) request.getAttribute("registrationStatus");
  String title = isRegistration ? "Đăng ký tài khoản" : "Quên mật khẩu";
  if ("otp".equals(stage)) title = "Xác thực email";
  else if ("pending".equals(stage)) {
    if ("PENDING_APPROVAL".equals(registrationStatus)) title = "Đang chờ phê duyệt";
    else if ("APPROVED".equals(registrationStatus)) title = "Hồ sơ đã được duyệt";
    else if ("REJECTED".equals(registrationStatus)) title = "Hồ sơ đã bị từ chối";
    else title = "Trạng thái hồ sơ";
  }
  else if ("reset".equals(stage)) title = "Đặt lại mật khẩu";
  String token = Html.escape(session.getAttribute("csrf"));
  Object emailError = request.getAttribute("emailError");
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title><%=title%> | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <%@ include file="layout/theme-head.jspf" %>
  <script defer src="<%=ctx%>/assets/js/password-visibility.js"></script>
  <script defer src="<%=ctx%>/assets/js/account-lifecycle.js?v=otp-diagnostics-1"></script>
</head>
<body>
<div class="public-shell">
  <header class="public-nav">
    <a class="sidebar-brand public-brand" href="<%=ctx%>/home">
      <img class="brand-mark brand-mark-dut" src="<%=ctx%>/assets/img/dut-logo.jpg" alt="" width="44" height="44">
      <span class="brand-name">DUT Online Exam</span>
    </a>
    <div class="public-nav-actions">
      <%@ include file="layout/theme-picker.jspf" %>
      <a class="btn btn-sm" href="<%=ctx%>/login">Đăng nhập</a>
    </div>
  </header>
  <main class="public-main auth-layout">
    <%@ include file="layout/auth-academic.jspf" %>
    <div class="auth-card">
      <header class="auth-header"><h1><%=title%></h1></header>
      <% if (request.getAttribute("formError") != null) { %>
      <p class="exam-feedback" role="alert"><%=Html.escape(request.getAttribute("formError"))%></p>
      <% } %>
      <% if ("pending".equals(stage)) { %>
      <% if ("PENDING_APPROVAL".equals(registrationStatus)) { %>
      <p class="exam-feedback is-success-banner" role="status">Đã xác thực email. Hồ sơ đang chờ nhà trường phê duyệt và liên kết lớp trước khi bạn có thể đăng nhập.</p>
      <p class="small muted">Nếu cần kiểm tra tiến độ, hãy liên hệ quản trị viên của trường.</p>
      <% } else if ("APPROVED".equals(registrationStatus)) { %>
      <p class="exam-feedback is-success-banner" role="status">Bạn có thể đăng nhập bằng email đã xác thực.</p>
      <% } else { %>
      <p class="small muted">Liên hệ quản trị viên của trường để được hướng dẫn.</p>
      <% } %>
      <a class="btn btn-primary" href="<%=ctx%>/login">Về trang đăng nhập</a>
      <% } else if ("otp".equals(stage)) { %>
      <p class="page-subtitle" role="status"><%=Html.escape(request.getAttribute("genericNotice"))%></p>
      <p class="small muted">Kiểm tra Hộp thư đến và Thư rác. Nếu chưa có mã sau khi hết thời gian chờ, hãy thử gửi lại.</p>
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
      <% if (request.getAttribute("otpReference") != null) { %>
      <p class="small muted">Mã tra cứu khi cần hỗ trợ<br><%=Html.escape(request.getAttribute("otpReference"))%></p>
      <% } %>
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
        <div>
          <label for="account-email">Email</label>
          <input id="account-email" type="email" name="email" required maxlength="254" autocomplete="email"
                 aria-describedby="account-email-error" <% if (emailError != null) { %>aria-invalid="true"<% } %>
                 value="<%=Html.escape(request.getParameter("email") == null ? "" : request.getParameter("email"))%>">
          <p id="account-email-error" class="exam-field-error" role="alert"<%=emailError == null ? " hidden" : ""%>><% if (emailError != null) { %><span aria-hidden="true">⚠</span> <%=Html.escape(emailError)%><% } %></p>
        </div>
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
      <% if (isRegistration && ("otp".equals(stage) || "start".equals(stage))) { %>
      <p class="small muted">Nếu đã có tài khoản, hãy <a href="<%=ctx%>/login">đăng nhập</a> hoặc <a href="<%=ctx%>/forgot-password">khôi phục mật khẩu</a>. Nếu đã xác thực email và đang chờ duyệt, hãy liên hệ quản trị viên của trường để kiểm tra hồ sơ.</p>
      <% } %>
    </div>
  </main>
</div>
</body>
</html>
