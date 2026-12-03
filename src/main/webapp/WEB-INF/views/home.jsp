<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>DUT Online Exam | Cổng thi và đánh giá trực tuyến</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <%@ include file="layout/theme-head.jspf" %>
</head>
<body>
<div class="public-shell">
  <header class="public-nav">
    <div class="sidebar-brand public-brand">
      <img class="brand-mark brand-mark-dut" src="${pageContext.request.contextPath}/assets/img/dut-logo.jpg" alt="" width="44" height="44">
      <span class="brand-text">
        <span class="brand-name">DUT Online Exam</span>
        <span class="brand-sub">Cổng thi trực tuyến</span>
      </span>
    </div>
    <%@ include file="layout/theme-picker.jspf" %>
  </header>

  <main class="public-main public-landing">
    <section class="hero-card" aria-labelledby="landing-title">
      <div class="landing-hero academic-hero">
        <div>
          <p class="hero-kicker">TRƯỜNG ĐẠI HỌC BÁCH KHOA</p>
          <h1 class="hero-title" id="landing-title">DUT Online Exam</h1>
          <p class="hero-lead">Cổng thi và đánh giá trực tuyến</p>
          <a class="btn hero-action" href="${pageContext.request.contextPath}/login">Đăng nhập
            <svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#arrow"/></svg>
          </a>
        </div>
        <img src="<%=vn.edu.onlineexam.util.ExamAssets.examAsset(application,"img/academic-art.svg")%>" alt="" width="460" height="282">
      </div>

      <div class="hero-features">
        <div class="hero-feature">
          <span class="icon-tile tone-blue"><svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#graduate"/></svg></span>
          <h2>Quản trị và học vụ</h2>
          <p>Quản lý tài khoản, môn học, lớp và ghi danh sinh viên.</p>
        </div>
        <div class="hero-feature">
          <span class="icon-tile tone-indigo"><svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#layers"/></svg></span>
          <h2>Ngân hàng câu hỏi và đề thi</h2>
          <p>Biên soạn câu hỏi, cấu hình đề và phân công lịch thi.</p>
        </div>
        <div class="hero-feature">
          <span class="icon-tile tone-teal"><svg class="ui-icon" aria-hidden="true"><use href="${pageContext.request.contextPath}/assets/img/ui-icons.svg#check"/></svg></span>
          <h2>Làm bài và xem kết quả</h2>
          <p>Vào thi, theo dõi thời gian, lưu đáp án và xem điểm khi được công bố.</p>
        </div>
      </div>

      <div class="hero-footer">
        <span>© 2026 DUT Online Exam</span>
      </div>
    </section>
  </main>
</div>
</body>
</html>
