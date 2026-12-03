<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8"
         import="java.util.Locale,vn.edu.onlineexam.model.AccountProfile,vn.edu.onlineexam.model.AccountProfile.EditableInput,vn.edu.onlineexam.model.AuthUser,vn.edu.onlineexam.service.AvatarStorage,vn.edu.onlineexam.util.AvatarUrls,vn.edu.onlineexam.util.Html,vn.edu.onlineexam.util.VietnamTime" %>
<%!
  String esc(Object v) { return v == null ? "" : Html.escape(v); }
  String roleLabelVi(String code) {
    if ("ADMIN".equals(code)) return "Quản trị viên";
    if ("TEACHER".equals(code)) return "Giảng viên";
    if ("STUDENT".equals(code)) return "Sinh viên";
    return esc(code);
  }
  String roleBadgeCls(String code) {
    if ("ADMIN".equals(code) || "TEACHER".equals(code)) return "badge badge-purple";
    if ("STUDENT".equals(code)) return "badge badge-pink";
    return "badge badge-neutral";
  }
  String enrollmentStatusVi(String st) {
    if ("ENROLLED".equals(st)) return "Đang học";
    if ("COMPLETED".equals(st)) return "Hoàn thành";
    return esc(st);
  }
  String offeringStatusVi(String st) {
    if ("ACTIVE".equals(st)) return "Đang mở";
    if ("CLOSED".equals(st)) return "Đã đóng";
    return esc(st);
  }
%>
<%
  request.setAttribute("pageCrumb", "Thông tin cá nhân");
  String currentRole = String.valueOf(request.getAttribute("roleLabel"));
  AccountProfile profile = (AccountProfile) request.getAttribute("accountProfile");
  EditableInput draft = (EditableInput) request.getAttribute("draftInput");
  String formName = draft != null ? draft.name() : profile.fullName();
  String formPhone = draft != null ? draft.phone() : profile.phone();
  String formAvatar = draft != null ? draft.avatarUrl() : AvatarUrls.externalUrl(profile.avatarUrl());
  AuthUser profileActor = (AuthUser) request.getAttribute("authenticatedUser");
  String profilePath = request.getContextPath() + "/" + currentRole.toLowerCase(Locale.ROOT) + "/profile";
  String profileAvatarSrc = AvatarUrls.imageSource(profile.avatarUrl(), profileActor.id(), profilePath);
  String formVersion = request.getAttribute("draftVersion") != null
      ? String.valueOf(request.getAttribute("draftVersion"))
      : profile.version().toString();
  String codeLabel = "STUDENT".equals(currentRole)
      ? "Mã sinh viên (MSSV)"
      : ("TEACHER".equals(currentRole) ? "Mã giảng viên" : "Mã người dùng");
  boolean hasStudentRole = profile.roles().contains("STUDENT");
  boolean hasTeacherRole = profile.roles().contains("TEACHER");
  boolean hasAdminRole = profile.roles().contains("ADMIN");
  boolean partial = "crud-form".equals(request.getHeader("X-Partial-Update"));
  if (!partial) {
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <meta name="referrer" content="no-referrer">
  <title>Thông tin cá nhân | DUT Online Exam</title>
  <link rel="icon" type="image/jpeg" href="${pageContext.request.contextPath}/assets/img/dut-logo.jpg">
  <link rel="stylesheet" href="<%=request.getContextPath()%>/assets/css/app.css">
</head>
<body>
<%@ include file="layout/app-shell-start.jspf" %>

<div class="page-header">
  <div class="page-header-info">
    <h1>Thông tin cá nhân &amp; Tài khoản</h1>
    <p class="page-subtitle">Quản lý hồ sơ cá nhân, ảnh đại diện và mật khẩu đăng nhập của bạn.</p>
  </div>
</div>

<% if (request.getAttribute("profileSavedMessage") != null) { %>
  <p class="exam-feedback is-success-banner" role="status"><%=esc(request.getAttribute("profileSavedMessage"))%></p>
<% } %>
<% if (request.getAttribute("profileError") != null) { %>
  <p class="exam-feedback" role="alert"><%=esc(request.getAttribute("profileError"))%></p>
<% } %>
<% } %>

<div data-crud-region="my-profile">
  <section class="card profile-hero"
           data-profile-sync
           data-sync-name="<%=esc(profile.fullName())%>"
           data-sync-initials="<%=esc(profile.initials())%>"
           data-sync-avatar="<%=esc(profileAvatarSrc)%>">
    <div class="profile-hero-main">
      <span class="profile-avatar avatar-box" data-avatar-box>
        <span class="avatar-initials" data-avatar-initials><%=esc(profile.initials())%></span>
        <% if (profileAvatarSrc != null) { %>
          <img class="avatar-img" data-avatar-img src="<%=esc(profileAvatarSrc)%>" alt="" referrerpolicy="no-referrer" decoding="async">
        <% } %>
      </span>
      <div class="profile-hero-text">
        <div class="profile-hero-title-row">
          <h2 class="profile-display-name"><%=esc(profile.fullName())%></h2>
          <span class="badge badge-green">Đang hoạt động</span>
        </div>
        <p class="profile-hero-sub">
          <span><%=esc(codeLabel)%>: <strong><%=profile.userCode() != null ? esc(profile.userCode()) : "Chưa cấp"%></strong></span>
          <span class="profile-dot">·</span>
          <span>Tên đăng nhập: <strong><%=esc(profile.loginIdentifier())%></strong></span>
        </p>
        <div class="profile-role-badges" aria-label="Vai trò được cấp">
          <% for (String rCode : profile.roles()) { %>
            <span class="<%=roleBadgeCls(rCode)%>"><%=roleLabelVi(rCode)%></span>
          <% } %>
        </div>
      </div>
    </div>
  </section>

  <div class="profile-layout-grid">
    <div class="profile-col-forms">
      <% if (AvatarStorage.enabled()) { %>
        <section class="card form-card">
          <h2>Ảnh đại diện</h2>
          <form class="stack-form" data-crud-write data-form-key="avatar-upload" data-avatar-upload
                method="post" action="profile/avatar" enctype="multipart/form-data">
            <input type="hidden" name="csrf" value="<%=esc(session.getAttribute("csrf"))%>">
            <input type="hidden" name="version" value="<%=esc(profile.version())%>">
            <div class="avatar-upload-picker">
              <div>
                <label for="profile-avatar-file">Chọn ảnh từ thiết bị</label>
                <input id="profile-avatar-file" type="file" name="avatar" accept=".jpg,.jpeg,.png,image/jpeg,image/png"
                       data-max-bytes="<%=AvatarStorage.MAX_INPUT_BYTES%>" data-size-error="Ảnh đại diện vượt quá 5 MB."
                       aria-describedby="avatar-file-hint" required>
                <small id="avatar-file-hint">JPG hoặc PNG, tối đa 5 MB.</small>
              </div>
              <canvas width="96" height="96" data-avatar-file-preview aria-label="Xem trước ảnh đã chọn" role="img" hidden></canvas>
            </div>
            <p class="avatar-preview-status" data-avatar-file-status aria-live="polite" hidden></p>
            <div class="form-actions">
              <button type="submit" class="btn btn-primary">Tải ảnh lên</button>
            </div>
          </form>
        </section>
      <% } %>
      <section class="card form-card">
        <div class="profile-section-head">
          <h2>Cập nhật thông tin cá nhân</h2>
          <span class="badge badge-purple">Có thể chỉnh sửa</span>
        </div>
        <form class="stack-form" data-crud-write data-form-key="personal-info" method="post" action="profile">
          <input type="hidden" name="csrf" value="<%=esc(session.getAttribute("csrf"))%>">
          <input type="hidden" name="version" value="<%=esc(formVersion)%>">

          <div class="form-grid-2">
            <label>Họ và tên *
              <input id="profile-full-name" name="name" required maxlength="150"
                     value="<%=esc(formName)%>" placeholder="Nhập họ và tên đầy đủ"
                     data-role-fallback="<%=esc(currentRole)%>">
            </label>
            <label>Số điện thoại
              <input id="profile-phone" name="phone" maxlength="20" pattern="[+0-9() .-]+"
                     value="<%=esc(formPhone)%>" placeholder="Ví dụ: 0901234567">
            </label>
          </div>

          <label>Hoặc dùng URL ảnh đại diện
            <input id="profile-avatar-url" name="avatarUrl" type="url" aria-describedby="avatar-url-hint"
                   value="<%=esc(formAvatar)%>"
                   placeholder="https://example.edu.vn/images/avatar.jpg">
          </label>
          <small id="avatar-url-hint">Dùng liên kết HTTPS trực tiếp, tối đa 500 ký tự. Liên kết tạm thời có thể hết hạn.</small>

          <div class="avatar-preview-panel">
            <span class="profile-preview-avatar avatar-box" data-avatar-box data-avatar-preview-box>
              <span class="avatar-initials" data-avatar-initials><%=esc(profile.initials())%></span>
              <% if (profileAvatarSrc != null) { %>
                <img class="avatar-img" data-avatar-img src="<%=esc(profileAvatarSrc)%>" alt="" referrerpolicy="no-referrer" decoding="async">
              <% } %>
            </span>
            <div class="avatar-preview-copy">
              <strong>Xem trước ảnh đại diện</strong>
              <p class="avatar-preview-status" data-avatar-preview-status aria-live="polite">
                <%=profileAvatarSrc != null
                    ? "Đang tải ảnh đại diện đã lưu…"
                    : "Chưa đặt ảnh đại diện — đang hiển thị chữ viết tắt họ tên."%>
              </p>
            </div>
            <div class="avatar-preview-actions">
              <button type="button" class="btn btn-sm" data-avatar-preview-btn>Xem trước</button>
              <button type="button" class="btn btn-sm" data-avatar-clear-input>Xóa ô nhập</button>
              <% if (profile.avatarUrl() != null) { %>
                <button type="submit" name="action" value="clearAvatar" class="btn btn-sm profile-btn-danger">Gỡ ảnh đã lưu</button>
              <% } %>
            </div>
          </div>

          <div class="form-actions">
            <button type="submit" name="action" value="profile" class="btn btn-primary">Lưu thông tin cá nhân</button>
          </div>
        </form>
      </section>

      <section class="card form-card">
        <div class="profile-section-head">
          <h2>Đổi mật khẩu đăng nhập</h2>
          <span class="badge badge-pink">Bảo mật</span>
        </div>
        <p class="profile-card-hint">Mật khẩu mới cần từ 12 đến 1024 ký tự. Khi đổi mật khẩu thành công, các phiên đăng nhập khác của tài khoản sẽ được thu hồi tự động.</p>
        <form class="stack-form" data-crud-write data-form-key="password-change" method="post" action="profile">
          <input type="hidden" name="csrf" value="<%=esc(session.getAttribute("csrf"))%>">

          <label>Mật khẩu hiện tại *
            <input type="password" name="currentPassword" required maxlength="1024"
                   autocomplete="current-password" placeholder="Nhập mật khẩu đang sử dụng">
          </label>

          <div class="form-grid-2">
            <label>Mật khẩu mới * (tối thiểu 12 ký tự)
              <input type="password" id="profile-new-password" name="newPassword"
                     required minlength="12" maxlength="1024"
                     autocomplete="new-password" placeholder="Nhập mật khẩu mới">
            </label>
            <label>Xác nhận mật khẩu mới *
              <input type="password" id="profile-confirm-password" name="confirmPassword"
                     required minlength="12" maxlength="1024"
                     autocomplete="new-password" placeholder="Nhập lại mật khẩu mới">
            </label>
          </div>

          <div class="form-actions">
            <button type="submit" name="action" value="password" class="btn btn-primary">Đổi mật khẩu</button>
          </div>
        </form>
      </section>
    </div>

    <div class="profile-col-info">
      <section class="card">
        <div class="profile-section-head">
          <h2>Thông tin định danh</h2>
          <span class="badge badge-neutral">Chỉ đọc</span>
        </div>
        <dl class="profile-readonly-list">
          <div class="profile-readonly-row">
            <dt>Tên đăng nhập</dt>
            <dd><%=esc(profile.loginIdentifier())%></dd>
          </div>
          <div class="profile-readonly-row">
            <dt>Email tài khoản</dt>
            <dd>
              <span><%=esc(profile.email())%></span>
              <% if (profile.emailVerified()) { %>
                <span class="badge badge-green">Đã xác minh</span>
              <% } %>
            </dd>
          </div>
          <div class="profile-readonly-row">
            <dt><%=esc(codeLabel)%></dt>
            <dd><%=profile.userCode() != null ? esc(profile.userCode()) : "Chưa cấp"%></dd>
          </div>
          <div class="profile-readonly-row">
            <dt>Vai trò hệ thống</dt>
            <dd class="profile-inline-badges">
              <% for (String rCode : profile.roles()) { %>
                <span class="<%=roleBadgeCls(rCode)%>"><%=roleLabelVi(rCode)%></span>
              <% } %>
            </dd>
          </div>
          <div class="profile-readonly-row">
            <dt>Đăng nhập gần nhất</dt>
            <dd><%=esc(VietnamTime.display(profile.lastLoginAt(), "Chưa ghi nhận"))%></dd>
          </div>
          <div class="profile-readonly-row">
            <dt>Ngày tạo tài khoản</dt>
            <dd><%=esc(VietnamTime.display(profile.createdAt()))%></dd>
          </div>
        </dl>
      </section>

      <section class="card">
        <div class="profile-section-head">
          <h2><%=hasStudentRole ? "Thông tin học vụ" : (hasTeacherRole ? "Thông tin giảng dạy" : "Phạm vi công tác")%></h2>
          <span class="badge badge-neutral">Chỉ đọc</span>
        </div>

        <% if (hasStudentRole) { %>
          <div class="profile-academic-block">
            <h3>Lớp hành chính</h3>
            <% if (profile.studentClasses().isEmpty()) { %>
              <p class="profile-empty-note">Chưa được xếp vào lớp hành chính đang hoạt động.</p>
            <% } else { %>
              <ul class="profile-academic-list">
                <% for (var cl : profile.studentClasses()) { %>
                  <li>
                    <strong><%=esc(cl.classCode())%></strong> — <%=esc(cl.className())%>
                    <% if (cl.academicYear() != null && !cl.academicYear().isBlank()) { %>
                      <span class="badge badge-neutral"><%=esc(cl.academicYear())%></span>
                    <% } %>
                  </li>
                <% } %>
              </ul>
            <% } %>
          </div>

          <div class="profile-academic-block">
            <h3>Học phần đã ghi danh (<%=profile.studentEnrollments().size()%>)</h3>
            <% if (profile.studentEnrollments().isEmpty()) { %>
              <p class="profile-empty-note">Chưa có học phần đang theo học hoặc đã hoàn thành.</p>
            <% } else { %>
              <ul class="profile-academic-list">
                <% for (var en : profile.studentEnrollments()) { %>
                  <li>
                    <div>
                      <strong><%=esc(en.subjectCode())%></strong> — <%=esc(en.subjectName())%>
                      <small class="profile-item-sub">Lớp <%=esc(en.classCode())%> · HK <%=esc(en.semester())%> (<%=esc(en.academicYear())%>)</small>
                    </div>
                    <span class="<%="COMPLETED".equals(en.status()) ? "badge badge-purple" : "badge badge-green"%>"><%=enrollmentStatusVi(en.status())%></span>
                  </li>
                <% } %>
              </ul>
            <% } %>
          </div>
        <% } %>

        <% if (hasTeacherRole) { %>
          <div class="profile-academic-block">
            <h3>Lớp học phần phụ trách (<%=profile.teachingOfferings().size()%>)</h3>
            <% if (profile.teachingOfferings().isEmpty()) { %>
              <p class="profile-empty-note">Chưa có lớp học phần được phân công giảng dạy.</p>
            <% } else { %>
              <ul class="profile-academic-list">
                <% for (var off : profile.teachingOfferings()) { %>
                  <li>
                    <div>
                      <strong><%=esc(off.subjectCode())%></strong> — <%=esc(off.subjectName())%>
                      <small class="profile-item-sub">Lớp <%=esc(off.classCode())%> · HK <%=esc(off.semester())%> (<%=esc(off.academicYear())%>)</small>
                    </div>
                    <span class="<%="ACTIVE".equals(off.status()) ? "badge badge-green" : "badge badge-neutral"%>"><%=offeringStatusVi(off.status())%></span>
                  </li>
                <% } %>
              </ul>
            <% } %>
          </div>
        <% } %>

        <% if (hasAdminRole) { %>
          <div class="profile-academic-block">
            <h3>Quản trị hệ thống</h3>
            <p class="profile-empty-note">Tài khoản có quyền quản lý danh mục đào tạo, hồ sơ người dùng và phân quyền vai trò toàn hệ thống.</p>
            <% if ("ADMIN".equals(currentRole)) { %>
              <a class="btn btn-sm" href="users">Mở quản lý người dùng →</a>
            <% } %>
          </div>
        <% } %>
      </section>
    </div>
  </div>
</div>

<% if (!partial) { %>
<script defer src="<%=vn.edu.onlineexam.util.ExamAssets.examAsset(application,"js/async-form.js")%>"></script>
<%@ include file="layout/app-shell-end.jspf" %>
</body>
</html>
<% } %>
