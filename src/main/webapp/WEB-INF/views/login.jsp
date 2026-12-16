<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Đăng nhập | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <%@ include file="layout/theme-head.jspf" %>
  <script defer src="assets/js/password-visibility.js"></script>
</head>
<body>
<div class="public-shell">
  <header class="public-nav">
    <a class="sidebar-brand public-brand" href="${pageContext.request.contextPath}/home">
      <img class="brand-mark brand-mark-dut" src="${pageContext.request.contextPath}/assets/img/dut-logo.jpg" alt="" width="44" height="44">
      <span class="brand-text">
        <span class="brand-name">DUT Online Exam</span>
        <span class="brand-sub">Cổng thi trực tuyến</span>
      </span>
    </a>
    <div class="public-nav-actions">
      <%@ include file="layout/theme-picker.jspf" %>
      <a class="btn btn-sm" href="${pageContext.request.contextPath}/home">Trang chủ</a>
    </div>
  </header>

  <main class="public-main auth-layout">
    <%@ include file="layout/auth-academic.jspf" %>
    <div class="auth-card">
      <div class="auth-header">
        <h1>Đăng nhập</h1>
        <p class="page-subtitle">Đăng nhập bằng email tài khoản DUT Online Exam của bạn.</p>
      </div>

      <% if ("1".equals(request.getParameter("expired")) && request.getAttribute("invalid")==null) { %>
      <p role="alert">Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục sử dụng hệ thống.</p>
      <% } %>
      <p role="alert">${invalid ? 'Không thể đăng nhập với thông tin đã cung cấp.' : ''}</p>
      <% if (Boolean.TRUE.equals(session.getAttribute("passwordRecovered"))) {
           session.removeAttribute("passwordRecovered"); %>
      <p class="exam-feedback is-success-banner" role="status">Đã đặt lại mật khẩu. Hãy đăng nhập bằng mật khẩu mới.</p>
      <% } %>

      <form class="auth-form" method="post" action="login">
        <input type="hidden" name="csrf" value="${sessionScope.csrf}">
        <label>Email
          <input type="email" name="email" required maxlength="254" autocomplete="username" placeholder="ten.nguoidung@truong.edu.vn">
        </label>
        <div>
          <label for="login-password">Mật khẩu</label>
          <div class="auth-password-field">
            <input id="login-password" type="password" name="password" required maxlength="1024" autocomplete="current-password" placeholder="Nhập mật khẩu">
            <button class="login-password-toggle" type="button" aria-controls="login-password" aria-label="Hiện mật khẩu" data-password-visibility hidden>
              <svg class="eye-open" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" aria-hidden="true"><path d="M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6-10-6-10-6Z"/><circle cx="12" cy="12" r="2.5"/></svg>
              <svg class="eye-closed" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" aria-hidden="true"><path d="M3 3l18 18M10 6.2c.6-.1 1.3-.2 2-.2 6.5 0 10 6 10 6a14 14 0 0 1-3 3.2M6.5 7.5A16 16 0 0 0 2 12s3.5 6 10 6c1.6 0 3-.4 4.3-.9"/></svg>
            </button>
          </div>
          <% if (Boolean.TRUE.equals(application.getAttribute("accountLifecycleEnabled"))) { %>
          <a class="login-recovery" href="${pageContext.request.contextPath}/forgot-password">Quên mật khẩu</a>
          <% } %>
        </div>
        <button class="btn-primary">Đăng nhập</button>
      </form>
      <% if (Boolean.TRUE.equals(application.getAttribute("accountLifecycleEnabled"))) { %>
      <div class="login-registration">
        <a href="${pageContext.request.contextPath}/register">Đăng ký tài khoản</a>
      </div>
      <% } %>
    </div>
  </main>
</div>
</body>
</html>
