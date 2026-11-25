<?php
declare(strict_types=1);

function handle_offerings(string $rolePrefix, string $actionPath, string $method): void
{
    $user = require_auth();
    $role = $user['role'];
    if (strtolower($role) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/offerings';

    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $status = strtoupper(trim((string)($_GET['status'] ?? '')));
        [$page, $size, $offset] = pagination_params(20);

        $where = ['1=1'];
        $params = [];
        if ($role === 'TEACHER') {
            $where[] = 'co.teacher_id = ?';
            $params[] = $user['id'];
        } elseif ($role === 'STUDENT') {
            $where[] = "EXISTS (SELECT 1 FROM course_enrollments ce WHERE ce.offering_id = co.id AND ce.student_id = ? AND ce.status IN ('ENROLLED','COMPLETED'))";
            $params[] = $user['id'];
        }
        if ($q !== '') {
            $where[] = '(s.subject_code LIKE ? OR s.subject_name LIKE ? OR c.class_code LIKE ? OR u.full_name LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like, $like, $like);
        }
        if (in_array($status, ['ACTIVE', 'CLOSED', 'ARCHIVED'], true)) {
            $where[] = 'co.status = ?';
            $params[] = $status;
        }
        $whereSql = implode(' AND ', $where);

        $cnt = $pdo->prepare(
            "SELECT COUNT(*) FROM course_offerings co
             JOIN subjects s ON s.id = co.subject_id
             JOIN classes c ON c.id = co.class_id
             JOIN users u ON u.id = co.teacher_id
             WHERE {$whereSql}"
        );
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT co.*, s.subject_code, s.subject_name, c.class_code, c.class_name, u.full_name AS teacher_name,
                    (SELECT COUNT(*) FROM course_enrollments ce WHERE ce.offering_id = co.id AND ce.status = 'ENROLLED') AS enrolled_count
             FROM course_offerings co
             JOIN subjects s ON s.id = co.subject_id
             JOIN classes c ON c.id = co.class_id
             JOIN users u ON u.id = co.teacher_id
             WHERE {$whereSql}
             ORDER BY co.id DESC LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header('Lớp học phần', $user, '/offerings');
        ?>
        <div class="page-head">
          <div>
            <h1>Danh sách lớp học phần</h1>
            <div class="page-head-sub">Tổng cộng <?= $total ?> lớp học phần</div>
          </div>
          <?php if ($role === 'ADMIN'): ?>
            <a class="btn btn-primary" href="<?= e(base_url('admin/offerings/new')) ?>">+ Thêm lớp học phần</a>
          <?php endif; ?>
        </div>

        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group"><label>Tìm kiếm</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Môn, lớp, giảng viên..."></div>
          <div class="form-group">
            <label>Trạng thái</label>
            <select name="status">
              <option value="">Tất cả</option>
              <?php foreach (['ACTIVE', 'CLOSED', 'ARCHIVED'] as $st): ?>
                <option value="<?= e($st) ?>" <?= $status === $st ? 'selected' : '' ?>><?= e($st) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>ID</th><th>Môn học</th><th>Lớp</th><th>Giảng viên</th><th>Năm học / Kỳ</th><th>Ghi danh</th><th>Trạng thái</th><th>Thao tác</th></tr>
            </thead>
            <tbody>
              <?php if (!$rows): ?>
                <tr><td colspan="8" style="text-align:center;color:var(--gray-500)">Không có lớp học phần nào.</td></tr>
              <?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td>#<?= (int)$r['id'] ?></td>
                  <td><strong><?= e($r['subject_code']) ?></strong> — <?= e($r['subject_name']) ?></td>
                  <td><?= e($r['class_code']) ?></td>
                  <td><?= e($r['teacher_name']) ?></td>
                  <td><?= e($r['academic_year']) ?> · <?= e($r['semester']) ?></td>
                  <td><?= (int)$r['enrolled_count'] ?></td>
                  <td><?= status_badge($r['status']) ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/detail?id=' . $r['id'])) ?>">Chi tiết</a>
                      <?php if ($role === 'ADMIN'): ?>
                        <a class="btn btn-outline btn-sm" href="<?= e(base_url('admin/offerings/edit?id=' . $r['id'])) ?>">Sửa</a>
                        <?php if ($r['status'] !== 'ARCHIVED'): ?>
                          <form method="post" action="<?= e(base_url('admin/offerings/archive')) ?>" class="inline-form">
                            <?= csrf_field() ?>
                            <input type="hidden" name="id" value="<?= (int)$r['id'] ?>">
                            <button type="submit" class="btn btn-danger btn-sm" data-confirm="Lưu trữ lớp học phần #<?= (int)$r['id'] ?>?">Lưu trữ</button>
                          </form>
                        <?php endif; ?>
                      <?php endif; ?>
                    </div>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php render_pagination($page, $size, $total, $base, ['q' => $q, 'status' => $status]); ?>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/detail' && $method === 'GET') {
        $id = (int)($_GET['id'] ?? 0);
        $stmt = $pdo->prepare(
            "SELECT co.*, s.subject_code, s.subject_name, c.class_code, c.class_name, u.full_name AS teacher_name, u.email AS teacher_email
             FROM course_offerings co
             JOIN subjects s ON s.id = co.subject_id
             JOIN classes c ON c.id = co.class_id
             JOIN users u ON u.id = co.teacher_id
             WHERE co.id = ?"
        );
        $stmt->execute([$id]);
        $off = $stmt->fetch();
        if (!$off) abort_http(404, 'Không tìm thấy lớp học phần.');

        $rosterStmt = $pdo->prepare(
            "SELECT ce.*, u.user_code, u.full_name, u.email
             FROM course_enrollments ce JOIN users u ON u.id = ce.student_id
             WHERE ce.offering_id = ? ORDER BY u.full_name ASC"
        );
        $rosterStmt->execute([$id]);
        $roster = $rosterStmt->fetchAll();

        render_header('Chi tiết lớp học phần', $user, '/offerings');
        ?>
        <div class="page-head">
          <h1>Lớp học phần #<?= (int)$off['id'] ?>: <?= e($off['subject_code']) ?> (<?= e($off['class_code']) ?>)</h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <div class="card">
          <table>
            <tbody>
              <tr><th style="width:180px">Môn học</th><td><?= e($off['subject_code']) ?> — <?= e($off['subject_name']) ?></td></tr>
              <tr><th>Lớp hành chính</th><td><?= e($off['class_code']) ?> — <?= e($off['class_name']) ?></td></tr>
              <tr><th>Giảng viên</th><td><?= e($off['teacher_name']) ?> (<?= e($off['teacher_email']) ?>)</td></tr>
              <tr><th>Năm học / Học kỳ</th><td><?= e($off['academic_year']) ?> · <?= e($off['semester']) ?></td></tr>
              <tr><th>Trạng thái</th><td><?= status_badge($off['status']) ?></td></tr>
            </tbody>
          </table>
        </div>

        <div class="card">
          <h2 class="card-title">Danh sách sinh viên ghi danh (<?= count($roster) ?>)</h2>
          <div class="table-wrap">
            <table>
              <thead><tr><th>Mã SV</th><th>Họ và tên</th><th>Email</th><th>Trạng thái</th><th>Ngày ghi danh</th></tr></thead>
              <tbody>
                <?php if (!$roster): ?>
                  <tr><td colspan="5" style="text-align:center;color:var(--gray-500)">Chưa có sinh viên ghi danh.</td></tr>
                <?php endif; ?>
                <?php foreach ($roster as $st): ?>
                  <tr>
                    <td><?= e($st['user_code'] ?: '—') ?></td>
                    <td><?= e($st['full_name']) ?></td>
                    <td><?= e($st['email']) ?></td>
                    <td><?= status_badge($st['status']) ?></td>
                    <td><?= fmt_dt($st['enrolled_at']) ?></td>
                  </tr>
                <?php endforeach; ?>
              </tbody>
            </table>
          </div>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($role !== 'ADMIN') {
        abort_http(403, 'Chỉ ADMIN được phép thao tác.');
    }

    $subjects = $pdo->query("SELECT id, subject_code, subject_name FROM subjects WHERE status = 'ACTIVE' ORDER BY subject_code")->fetchAll();
    $classes = $pdo->query("SELECT id, class_code, class_name FROM classes WHERE status = 'ACTIVE' ORDER BY class_code")->fetchAll();
    $teachers = $pdo->query(
        "SELECT u.id, u.user_code, u.full_name FROM users u
         JOIN user_roles ur ON ur.user_id = u.id JOIN roles r ON r.id = ur.role_id
         WHERE r.role_code = 'TEACHER' AND u.status = 'ACTIVE' ORDER BY u.full_name"
    )->fetchAll();

    if ($actionPath === '/new') {
        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $subjectId = (int)($_POST['subject_id'] ?? 0);
            $classId = (int)($_POST['class_id'] ?? 0);
            $teacherId = (int)($_POST['teacher_id'] ?? 0);
            $year = trim((string)($_POST['academic_year'] ?? ''));
            $semester = trim((string)($_POST['semester'] ?? ''));

            if ($subjectId <= 0 || $classId <= 0 || $teacherId <= 0 || $year === '' || $semester === '') {
                $error = 'Vui lòng nhập đầy đủ thông tin.';
            } else {
                $pdo->beginTransaction();
                try {
                    $pdo->prepare('INSERT INTO course_offerings (subject_id, class_id, teacher_id, academic_year, semester, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
                        ->execute([$subjectId, $classId, $teacherId, $year, $semester, 'ACTIVE', now_utc()]);
                    $newId = (int)$pdo->lastInsertId();
                    write_audit($user['id'], 'OFFERING_CREATE', 'COURSE_OFFERING', $newId);
                    $pdo->commit();
                    flash_set('success', 'Đã tạo lớp học phần.');
                    redirect('admin/offerings');
                } catch (Throwable) {
                    $pdo->rollBack();
                    $error = 'Không thể tạo lớp học phần.';
                }
            }
        }
        render_header('Thêm lớp học phần', $user, '/offerings');
        ?>
        <div class="page-head">
          <h1>Thêm lớp học phần</h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/offerings')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url('admin/offerings/new')) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Môn học *</label>
              <select name="subject_id" required>
                <option value="">-- Chọn môn --</option>
                <?php foreach ($subjects as $s): ?>
                  <option value="<?= (int)$s['id'] ?>"><?= e($s['subject_code']) ?> — <?= e($s['subject_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="form-group">
              <label>Lớp hành chính *</label>
              <select name="class_id" required>
                <option value="">-- Chọn lớp --</option>
                <?php foreach ($classes as $c): ?>
                  <option value="<?= (int)$c['id'] ?>"><?= e($c['class_code']) ?> — <?= e($c['class_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="form-group">
              <label>Giảng viên *</label>
              <select name="teacher_id" required>
                <option value="">-- Chọn giảng viên --</option>
                <?php foreach ($teachers as $t): ?>
                  <option value="<?= (int)$t['id'] ?>"><?= e($t['full_name']) ?> (<?= e($t['user_code'] ?: (string)$t['id']) ?>)</option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="grid-2">
              <div class="form-group"><label>Năm học *</label><input type="text" name="academic_year" placeholder="2025-2026" maxlength="9" required></div>
              <div class="form-group"><label>Học kỳ *</label><input type="text" name="semester" placeholder="HK1" maxlength="20" required></div>
            </div>
            <button type="submit" class="btn btn-primary">Lưu lớp học phần</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/edit') {
        $id = (int)($_REQUEST['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT * FROM course_offerings WHERE id = ?');
        $stmt->execute([$id]);
        $off = $stmt->fetch();
        if (!$off) abort_http(404, 'Không tìm thấy lớp học phần.');

        if ($method === 'POST') {
            verify_csrf();
            $teacherId = (int)($_POST['teacher_id'] ?? 0);
            $year = trim((string)($_POST['academic_year'] ?? ''));
            $semester = trim((string)($_POST['semester'] ?? ''));
            $status = strtoupper(trim((string)($_POST['status'] ?? 'ACTIVE')));
            if ($teacherId > 0 && $year !== '' && $semester !== '' && in_array($status, ['ACTIVE', 'CLOSED', 'ARCHIVED'], true)) {
                $pdo->prepare('UPDATE course_offerings SET teacher_id = ?, academic_year = ?, semester = ?, status = ? WHERE id = ?')
                    ->execute([$teacherId, $year, $semester, $status, $id]);
                write_audit($user['id'], 'OFFERING_UPDATE', 'COURSE_OFFERING', $id);
                flash_set('success', 'Đã cập nhật lớp học phần.');
                redirect('admin/offerings');
            }
        }
        render_header('Sửa lớp học phần', $user, '/offerings');
        ?>
        <div class="page-head">
          <h1>Sửa lớp học phần #<?= $id ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/offerings')) ?>">Quay lại danh sách</a>
        </div>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url('admin/offerings/edit?id=' . $id)) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Giảng viên *</label>
              <select name="teacher_id" required>
                <?php foreach ($teachers as $t): ?>
                  <option value="<?= (int)$t['id'] ?>" <?= (int)$t['id'] === (int)$off['teacher_id'] ? 'selected' : '' ?>><?= e($t['full_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="grid-2">
              <div class="form-group"><label>Năm học *</label><input type="text" name="academic_year" value="<?= e($off['academic_year']) ?>" required></div>
              <div class="form-group"><label>Học kỳ *</label><input type="text" name="semester" value="<?= e($off['semester']) ?>" required></div>
            </div>
            <div class="form-group">
              <label>Trạng thái</label>
              <select name="status">
                <?php foreach (['ACTIVE', 'CLOSED', 'ARCHIVED'] as $st): ?>
                  <option value="<?= e($st) ?>" <?= $off['status'] === $st ? 'selected' : '' ?>><?= e($st) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <button type="submit" class="btn btn-primary">Lưu thay đổi</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/archive' && $method === 'POST') {
        verify_csrf();
        $id = (int)($_POST['id'] ?? 0);
        $pdo->prepare("UPDATE course_offerings SET status = 'ARCHIVED' WHERE id = ?")->execute([$id]);
        write_audit($user['id'], 'OFFERING_ARCHIVE', 'COURSE_OFFERING', $id);
        flash_set('success', 'Đã lưu trữ lớp học phần.');
        redirect('admin/offerings');
    }
}
