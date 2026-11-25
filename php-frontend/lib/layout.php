<?php
declare(strict_types=1);

function render_header(string $title, array $user, string $activePath = ''): void
{
    $role = $user['role'];
    $base = strtolower($role);
    $isAdmin = $role === 'ADMIN';
    $isTeacher = $role === 'TEACHER';
    $isStudent = $role === 'STUDENT';
    $flash = flash_get();

    $navGroups = [
        [
            'label' => 'Tổng quan',
            'items' => array_values(array_filter([
                ['href' => "{$base}/account", 'label' => 'Bảng điều khiển', 'match' => '/account'],
                $isStudent ? ['href' => 'student/schedule', 'label' => 'Lịch thi của tôi', 'match' => '/schedule'] : null,
                ['href' => "{$base}/attempts", 'label' => 'Lượt thi & Kết quả', 'match' => '/attempts'],
            ])),
        ],
    ];

    if ($isAdmin || $isTeacher) {
        $navGroups[] = [
            'label' => 'Đề & Ngân hàng câu hỏi',
            'items' => [
                ['href' => "{$base}/exams", 'label' => 'Đề & Phân công thi', 'match' => '/exams'],
                ['href' => "{$base}/topics", 'label' => 'Chủ đề', 'match' => '/topics'],
                ['href' => "{$base}/banks", 'label' => 'Ngân hàng câu hỏi', 'match' => '/banks'],
                ['href' => "{$base}/questions", 'label' => 'Câu hỏi', 'match' => '/questions'],
            ],
        ];
        $navGroups[] = [
            'label' => 'Giám sát thi',
            'items' => [
                ['href' => "{$base}/proctoring/events", 'label' => 'Lịch sử giám sát', 'match' => '/proctoring/events'],
                ['href' => "{$base}/proctoring/reviews", 'label' => 'Duyệt vi phạm', 'match' => '/proctoring/reviews'],
            ],
        ];
    }

    $navGroups[] = [
        'label' => 'Đào tạo & Học vụ',
        'items' => [
            ['href' => "{$base}/subjects", 'label' => 'Môn học', 'match' => '/subjects'],
            ['href' => "{$base}/classes", 'label' => 'Lớp hành chính', 'match' => '/classes'],
            ['href' => "{$base}/offerings", 'label' => 'Lớp học phần', 'match' => '/offerings'],
            ['href' => "{$base}/enrollments", 'label' => $isStudent ? 'Ghi danh của tôi' : 'Ghi danh sinh viên', 'match' => '/enrollments'],
        ],
    ];

    if ($isAdmin) {
        $navGroups[] = [
            'label' => 'Quản trị',
            'items' => [
                ['href' => 'admin/users', 'label' => 'Quản lý người dùng', 'match' => '/users'],
            ],
        ];
    }

    ?>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta name="csrf-token" content="<?= e(csrf_token()) ?>">
  <title><?= e($title) ?> · Online Exam</title>
  <link rel="stylesheet" href="<?= e(base_url('assets/css/app.css')) ?>">
</head>
<body>
<div class="app-shell">
  <aside class="sidebar" id="sidebar">
    <div class="sidebar-brand">
      <div class="brand-icon">OE</div>
      <div>
        <div class="brand-name">Online Exam</div>
        <div class="brand-sub">Hệ thống thi trắc nghiệm</div>
      </div>
    </div>

    <nav class="sidebar-nav" aria-label="Điều hướng chính">
      <?php foreach ($navGroups as $group): ?>
        <div class="nav-group">
          <div class="nav-group-label"><?= e($group['label']) ?></div>
          <?php foreach ($group['items'] as $item):
              $isActive = $activePath !== '' && str_contains($activePath, $item['match']);
          ?>
            <a class="nav-link <?= $isActive ? 'is-active' : '' ?>" href="<?= e(base_url($item['href'])) ?>">
              <span><?= e($item['label']) ?></span>
            </a>
          <?php endforeach; ?>
        </div>
      <?php endforeach; ?>
    </nav>

    <div class="sidebar-footer">
      <div class="user-card">
        <div class="user-avatar"><?= e(strtoupper(substr($role, 0, 2))) ?></div>
        <div class="user-info">
          <div class="user-name"><?= e($user['full_name']) ?></div>
          <div class="user-role"><?= e(role_label_vi($role)) ?></div>
        </div>
      </div>
      <form method="post" action="<?= e(base_url('logout')) ?>" style="margin-top:10px">
        <?= csrf_field() ?>
        <button type="submit" class="btn btn-outline-dark btn-sm btn-block">Đăng xuất</button>
      </form>
    </div>
  </aside>

  <div class="main-area">
    <header class="topbar">
      <button type="button" class="mobile-menu-btn" id="mobileMenuBtn" aria-label="Mở menu">☰</button>
      <div class="topbar-title"><?= e($title) ?></div>
      <div class="topbar-meta">
        <?php if (count($user['roles']) > 1): ?>
          <form method="post" action="<?= e(base_url('switch-role')) ?>" class="inline-form">
            <?= csrf_field() ?>
            <select name="role" onchange="this.form.submit()" class="select-compact" aria-label="Chuyển vai trò">
              <?php foreach ($user['roles'] as $r): ?>
                <option value="<?= e($r) ?>" <?= $r === $role ? 'selected' : '' ?>><?= e(role_label_vi($r)) ?></option>
              <?php endforeach; ?>
            </select>
          </form>
        <?php endif; ?>
        <span class="topbar-code"><?= e($user['user_code'] ?: $user['email']) ?></span>
      </div>
    </header>

    <main class="content">
      <?php if ($flash): ?>
        <div class="alert alert-<?= e($flash['type']) ?>" role="alert"><?= e($flash['message']) ?></div>
      <?php endif; ?>
    <?php
}

function render_footer(): void
{
    ?>
    </main>
  </div>
</div>
<script src="<?= e(base_url('assets/js/app.js')) ?>"></script>
</body>
</html>
    <?php
}
