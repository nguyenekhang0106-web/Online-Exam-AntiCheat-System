<?php
declare(strict_types=1);

function handle_home(): void
{
    $user = current_user();
    if ($user) {
        redirect(strtolower($user['role']) . '/account');
    }
    redirect('login');
}

function handle_login(string $method): void
{
    $user = current_user();
    if ($user) {
        redirect(strtolower($user['role']) . '/account');
    }

    $error = null;
    $email = '';
    if ($method === 'POST') {
        verify_csrf();
        $email = trim((string)($_POST['email'] ?? ''));
        $password = (string)($_POST['password'] ?? '');
        if ($email === '' || $password === '') {
            $error = 'Vui lòng nhập đầy đủ email và mật khẩu.';
        } else {
            $res = login_user($email, $password);
            if ($res['ok']) {
                redirect(strtolower($res['role']) . '/account');
            }
            $error = $res['error'];
        }
    }

    ?>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Đăng nhập · Online Exam</title>
  <link rel="stylesheet" href="<?= e(base_url('assets/css/app.css')) ?>">
</head>
<body class="auth-body">
  <div class="auth-card">
    <div class="auth-brand">
      <div class="brand-icon auth-brand-icon">OE</div>
      <h1>Online Exam</h1>
      <p>Hệ thống thi trắc nghiệm &amp; giám sát trực tuyến</p>
    </div>

    <?php if ($error): ?>
      <div class="alert alert-error"><?= e($error) ?></div>
    <?php endif; ?>

    <form method="post" action="<?= e(base_url('login')) ?>" class="auth-form">
      <?= csrf_field() ?>
      <div class="form-group">
        <label for="email">Email đăng nhập</label>
        <input type="email" id="email" name="email" value="<?= e($email) ?>" required autofocus placeholder="user@example.com">
      </div>
      <div class="form-group">
        <label for="password">Mật khẩu</label>
        <input type="password" id="password" name="password" required placeholder="Nhập mật khẩu">
      </div>
      <button type="submit" class="btn btn-primary btn-block auth-submit">Đăng nhập</button>
    </form>
  </div>
</body>
</html>
    <?php
}

function handle_logout(string $method): void
{
    if ($method !== 'POST') {
        abort_http(405, 'Phương thức không hợp lệ.');
    }
    verify_csrf();
    logout_current_user();
    redirect('login');
}

function handle_switch_role(string $method): void
{
    if ($method !== 'POST') {
        abort_http(405, 'Phương thức không hợp lệ.');
    }
    $user = require_auth();
    verify_csrf();
    $newRole = strtoupper(trim((string)($_POST['role'] ?? '')));
    if (!in_array($newRole, $user['roles'], true)) {
        abort_http(403, 'Bạn không có vai trò này.');
    }
    $_SESSION['role_code'] = $newRole;
    redirect(strtolower($newRole) . '/account');
}

function handle_account(string $role): void
{
    $user = require_auth([strtoupper($role)]);
    $pdo = get_db();

    $stats = [];
    if ($user['role'] === 'ADMIN') {
        $stats = [
            'Người dùng' => (int)$pdo->query('SELECT COUNT(*) FROM users')->fetchColumn(),
            'Môn học' => (int)$pdo->query("SELECT COUNT(*) FROM subjects WHERE status <> 'ARCHIVED'")->fetchColumn(),
            'Lớp học phần' => (int)$pdo->query("SELECT COUNT(*) FROM course_offerings WHERE status = 'ACTIVE'")->fetchColumn(),
            'Đề thi' => (int)$pdo->query("SELECT COUNT(*) FROM exams WHERE status <> 'ARCHIVED'")->fetchColumn(),
        ];
    } elseif ($user['role'] === 'TEACHER') {
        $stmt = $pdo->prepare("SELECT COUNT(*) FROM course_offerings WHERE teacher_id = ? AND status = 'ACTIVE'");
        $stmt->execute([$user['id']]);
        $offeringsCount = (int)$stmt->fetchColumn();

        $stmt = $pdo->prepare("SELECT COUNT(*) FROM exams WHERE created_by = ? AND status <> 'ARCHIVED'");
        $stmt->execute([$user['id']]);
        $examsCount = (int)$stmt->fetchColumn();

        $stmt = $pdo->prepare("SELECT COUNT(*) FROM questions WHERE author_id = ? AND status <> 'ARCHIVED'");
        $stmt->execute([$user['id']]);
        $qCount = (int)$stmt->fetchColumn();

        $stats = [
            'Lớp học phần phụ trách' => $offeringsCount,
            'Đề thi đã tạo' => $examsCount,
            'Câu hỏi đã tạo' => $qCount,
        ];
    } else {
        $stmt = $pdo->prepare("SELECT COUNT(*) FROM course_enrollments WHERE student_id = ? AND status = 'ENROLLED'");
        $stmt->execute([$user['id']]);
        $enrollCount = (int)$stmt->fetchColumn();

        $stmt = $pdo->prepare('SELECT COUNT(*) FROM exam_attempts WHERE student_id = ?');
        $stmt->execute([$user['id']]);
        $attemptCount = (int)$stmt->fetchColumn();

        $stats = [
            'Học phần đang học' => $enrollCount,
            'Tổng lượt thi' => $attemptCount,
        ];
    }

    render_header('Bảng điều khiển', $user, '/' . strtolower($user['role']) . '/account');
    ?>
    <div class="page-head">
      <div>
        <h1>Xin chào, <?= e($user['full_name']) ?></h1>
        <div class="page-head-sub">Vai trò hiện tại: <?= e(role_label_vi($user['role'])) ?></div>
      </div>
    </div>

    <div class="grid-<?= min(4, max(2, count($stats))) ?>" style="margin-bottom:18px">
      <?php foreach ($stats as $label => $val): ?>
        <div class="stat-card">
          <div class="stat-label"><?= e($label) ?></div>
          <div class="stat-value"><?= e((string)$val) ?></div>
        </div>
      <?php endforeach; ?>
    </div>

    <div class="card">
      <h2 class="card-title">Thông tin tài khoản</h2>
      <table>
        <tbody>
          <tr><th style="width:180px">Mã người dùng</th><td><?= e($user['user_code'] ?: '—') ?></td></tr>
          <tr><th>Họ và tên</th><td><?= e($user['full_name']) ?></td></tr>
          <tr><th>Email</th><td><?= e($user['email']) ?></td></tr>
          <tr><th>Số điện thoại</th><td><?= e($user['phone'] ?: '—') ?></td></tr>
          <tr><th>Trạng thái</th><td><?= status_badge($user['status']) ?></td></tr>
          <tr><th>Vai trò được cấp</th><td>
            <?php foreach ($user['roles'] as $r): ?>
              <?= status_badge($r) ?>
            <?php endforeach; ?>
          </td></tr>
        </tbody>
      </table>
    </div>
    <?php
    render_footer();
}
