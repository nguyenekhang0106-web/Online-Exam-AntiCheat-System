<?php
declare(strict_types=1);

function handle_classes(string $rolePrefix, string $actionPath, string $method): void
{
    $user = require_auth();
    $role = $user['role'];
    if (strtolower($role) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/classes';

    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $status = strtoupper(trim((string)($_GET['status'] ?? '')));
        [$page, $size, $offset] = pagination_params(20);

        $where = ['1=1'];
        $params = [];
        if ($role === 'TEACHER') {
            $where[] = 'EXISTS (SELECT 1 FROM course_offerings co WHERE co.class_id = c.id AND co.teacher_id = ?)';
            $params[] = $user['id'];
        } elseif ($role === 'STUDENT') {
            $where[] = "EXISTS (SELECT 1 FROM class_students cs WHERE cs.class_id = c.id AND cs.student_id = ? AND cs.status = 'ACTIVE')";
            $params[] = $user['id'];
        }
        if ($q !== '') {
            $where[] = '(c.class_code LIKE ? OR c.class_name LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like);
        }
        if (in_array($status, ['ACTIVE', 'INACTIVE', 'ARCHIVED'], true)) {
            $where[] = 'c.status = ?';
            $params[] = $status;
        }
        $whereSql = implode(' AND ', $where);

        $cnt = $pdo->prepare("SELECT COUNT(*) FROM classes c WHERE {$whereSql}");
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT c.*, (SELECT COUNT(*) FROM class_students cs WHERE cs.class_id = c.id AND cs.status = 'ACTIVE') AS student_count
             FROM classes c WHERE {$whereSql} ORDER BY c.class_code ASC LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header('Lớp hành chính', $user, '/classes');
        ?>
        <div class="page-head">
          <div>
            <h1>Danh sách lớp hành chính</h1>
            <div class="page-head-sub">Tổng cộng <?= $total ?> lớp</div>
          </div>
          <?php if ($role === 'ADMIN'): ?>
            <a class="btn btn-primary" href="<?= e(base_url('admin/classes/new')) ?>">+ Thêm lớp</a>
          <?php endif; ?>
        </div>

        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group">
            <label>Tìm kiếm</label>
            <input type="text" name="q" value="<?= e($q) ?>" placeholder="Mã hoặc tên lớp...">
          </div>
          <div class="form-group">
            <label>Trạng thái</label>
            <select name="status">
              <option value="">Tất cả</option>
              <?php foreach (['ACTIVE', 'INACTIVE', 'ARCHIVED'] as $st): ?>
                <option value="<?= e($st) ?>" <?= $status === $st ? 'selected' : '' ?>><?= e($st) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>Mã lớp</th><th>Tên lớp</th><th>Niên khóa</th><th>Sĩ số</th><th>Trạng thái</th><th>Thao tác</th></tr>
            </thead>
            <tbody>
              <?php if (!$rows): ?>
                <tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Không có lớp hành chính nào.</td></tr>
              <?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td><strong><?= e($r['class_code']) ?></strong></td>
                  <td><?= e($r['class_name']) ?></td>
                  <td><?= e($r['academic_year'] ?: '—') ?></td>
                  <td><?= (int)$r['student_count'] ?></td>
                  <td><?= status_badge($r['status']) ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/detail?id=' . $r['id'])) ?>">Chi tiết</a>
                      <?php if ($role === 'ADMIN'): ?>
                        <a class="btn btn-outline btn-sm" href="<?= e(base_url('admin/classes/edit?id=' . $r['id'])) ?>">Sửa</a>
                        <?php if ($r['status'] !== 'ARCHIVED'): ?>
                          <form method="post" action="<?= e(base_url('admin/classes/archive')) ?>" class="inline-form">
                            <?= csrf_field() ?>
                            <input type="hidden" name="id" value="<?= (int)$r['id'] ?>">
                            <input type="hidden" name="version" value="<?= e($r['updated_at']) ?>">
                            <button type="submit" class="btn btn-danger btn-sm" data-confirm="Lưu trữ lớp <?= e($r['class_code']) ?>?">Lưu trữ</button>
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
        $stmt = $pdo->prepare('SELECT * FROM classes WHERE id = ?');
        $stmt->execute([$id]);
        $cls = $stmt->fetch();
        if (!$cls) {
            abort_http(404, 'Không tìm thấy lớp hành chính.');
        }

        $membersStmt = $pdo->prepare(
            "SELECT cs.*, u.user_code, u.full_name, u.email
             FROM class_students cs
             JOIN users u ON u.id = cs.student_id
             WHERE cs.class_id = ?
             ORDER BY cs.status ASC, u.full_name ASC"
        );
        $membersStmt->execute([$id]);
        $members = $membersStmt->fetchAll();

        render_header('Chi tiết lớp hành chính', $user, '/classes');
        ?>
        <div class="page-head">
          <h1><?= e($cls['class_code']) ?> — <?= e($cls['class_name']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>

        <div class="card">
          <table>
            <tbody>
              <tr><th style="width:180px">Mã lớp</th><td><?= e($cls['class_code']) ?></td></tr>
              <tr><th>Tên lớp</th><td><?= e($cls['class_name']) ?></td></tr>
              <tr><th>Niên khóa</th><td><?= e($cls['academic_year'] ?: '—') ?></td></tr>
              <tr><th>Trạng thái</th><td><?= status_badge($cls['status']) ?></td></tr>
            </tbody>
          </table>
        </div>

        <?php if ($role === 'ADMIN'): ?>
          <div class="card">
            <h2 class="card-title">Thêm sinh viên vào lớp</h2>
            <form method="post" action="<?= e(base_url('admin/classes/students')) ?>" class="actions-row">
              <?= csrf_field() ?>
              <input type="hidden" name="id" value="<?= $id ?>">
              <input type="hidden" name="version" value="<?= e($cls['updated_at']) ?>">
              <input type="hidden" name="action" value="join">
              <input type="text" name="studentCode" placeholder="Nhập mã sinh viên (user_code)..." required>
              <button type="submit" class="btn btn-primary">Thêm sinh viên</button>
            </form>
          </div>
        <?php endif; ?>

        <div class="card">
          <h2 class="card-title">Danh sách sinh viên trong lớp (<?= count($members) ?>)</h2>
          <div class="table-wrap">
            <table>
              <thead>
                <tr><th>Mã SV</th><th>Họ và tên</th><th>Email</th><th>Trạng thái</th><?php if ($role === 'ADMIN'): ?><th>Thao tác</th><?php endif; ?></tr>
              </thead>
              <tbody>
                <?php if (!$members): ?>
                  <tr><td colspan="<?= $role === 'ADMIN' ? 5 : 4 ?>" style="text-align:center;color:var(--gray-500)">Chưa có sinh viên nào.</td></tr>
                <?php endif; ?>
                <?php foreach ($members as $m): ?>
                  <tr>
                    <td><?= e($m['user_code'] ?: '—') ?></td>
                    <td><?= e($m['full_name']) ?></td>
                    <td><?= e($m['email']) ?></td>
                    <td><?= status_badge($m['status']) ?></td>
                    <?php if ($role === 'ADMIN'): ?>
                      <td>
                        <form method="post" action="<?= e(base_url('admin/classes/students')) ?>" class="inline-form">
                          <?= csrf_field() ?>
                          <input type="hidden" name="id" value="<?= $id ?>">
                          <input type="hidden" name="version" value="<?= e($cls['updated_at']) ?>">
                          <input type="hidden" name="student" value="<?= (int)$m['student_id'] ?>">
                          <?php if ($m['status'] === 'ACTIVE'): ?>
                            <input type="hidden" name="action" value="leave">
                            <button type="submit" class="btn btn-danger btn-sm" data-confirm="Cho sinh viên rời lớp?">Rời lớp</button>
                          <?php else: ?>
                            <input type="hidden" name="action" value="join">
                            <button type="submit" class="btn btn-primary btn-sm">Vào lại</button>
                          <?php endif; ?>
                        </form>
                      </td>
                    <?php endif; ?>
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

    if ($actionPath === '/new') {
        $error = null;
        $form = ['class_code' => '', 'class_name' => '', 'academic_year' => ''];
        if ($method === 'POST') {
            verify_csrf();
            $form['class_code'] = strtoupper(trim((string)($_POST['class_code'] ?? '')));
            $form['class_name'] = trim((string)($_POST['class_name'] ?? ''));
            $form['academic_year'] = trim((string)($_POST['academic_year'] ?? ''));
            if ($form['class_code'] === '' || $form['class_name'] === '') {
                $error = 'Mã lớp và tên lớp là bắt buộc.';
            } else {
                $pdo->beginTransaction();
                try {
                    $now = now_utc();
                    $pdo->prepare('INSERT INTO classes (class_code, class_name, academic_year, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)')
                        ->execute([$form['class_code'], $form['class_name'], $form['academic_year'] ?: null, 'ACTIVE', $now, $now]);
                    $newId = (int)$pdo->lastInsertId();
                    write_audit($user['id'], 'CLASS_CREATE', 'CLASS', $newId);
                    $pdo->commit();
                    flash_set('success', 'Đã tạo lớp hành chính.');
                    redirect('admin/classes');
                } catch (PDOException $ex) {
                    $pdo->rollBack();
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Mã lớp đã tồn tại.' : 'Không thể tạo lớp.';
                }
            }
        }
        render_header('Thêm lớp hành chính', $user, '/classes');
        ?>
        <div class="page-head">
          <h1>Thêm lớp hành chính</h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/classes')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:560px">
          <form method="post" action="<?= e(base_url('admin/classes/new')) ?>">
            <?= csrf_field() ?>
            <div class="form-group"><label>Mã lớp *</label><input type="text" name="class_code" value="<?= e($form['class_code']) ?>" maxlength="30" required></div>
            <div class="form-group"><label>Tên lớp *</label><input type="text" name="class_name" value="<?= e($form['class_name']) ?>" maxlength="150" required></div>
            <div class="form-group"><label>Niên khóa (VD: 2025-2026)</label><input type="text" name="academic_year" value="<?= e($form['academic_year']) ?>" maxlength="9"></div>
            <button type="submit" class="btn btn-primary">Lưu lớp</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/edit') {
        $id = (int)($_REQUEST['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT * FROM classes WHERE id = ?');
        $stmt->execute([$id]);
        $cls = $stmt->fetch();
        if (!$cls) abort_http(404, 'Không tìm thấy lớp.');
        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $code = strtoupper(trim((string)($_POST['class_code'] ?? '')));
            $name = trim((string)($_POST['class_name'] ?? ''));
            $year = trim((string)($_POST['academic_year'] ?? ''));
            $version = trim((string)($_POST['version'] ?? ''));
            if ($code === '' || $name === '') {
                $error = 'Mã lớp và tên lớp là bắt buộc.';
            } else {
                $pdo->beginTransaction();
                try {
                    $lk = $pdo->prepare('SELECT updated_at FROM classes WHERE id = ? FOR UPDATE');
                    $lk->execute([$id]);
                    if ($lk->fetchColumn() !== $version) {
                        $pdo->rollBack();
                        abort_http(409, 'Dữ liệu lớp đã thay đổi.');
                    }
                    $pdo->prepare('UPDATE classes SET class_code = ?, class_name = ?, academic_year = ?, updated_at = ? WHERE id = ?')
                        ->execute([$code, $name, $year ?: null, now_utc(), $id]);
                    write_audit($user['id'], 'CLASS_UPDATE', 'CLASS', $id);
                    $pdo->commit();
                    flash_set('success', 'Đã cập nhật lớp.');
                    redirect('admin/classes');
                } catch (PDOException $ex) {
                    if ($pdo->inTransaction()) $pdo->rollBack();
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Mã lớp bị trùng.' : 'Không thể cập nhật.';
                }
            }
        }
        render_header('Sửa lớp hành chính', $user, '/classes');
        ?>
        <div class="page-head">
          <h1>Sửa lớp: <?= e($cls['class_code']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/classes')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:560px">
          <form method="post" action="<?= e(base_url('admin/classes/edit?id=' . $id)) ?>">
            <?= csrf_field() ?>
            <input type="hidden" name="id" value="<?= $id ?>">
            <input type="hidden" name="version" value="<?= e($cls['updated_at']) ?>">
            <div class="form-group"><label>Mã lớp *</label><input type="text" name="class_code" value="<?= e($cls['class_code']) ?>" maxlength="30" required></div>
            <div class="form-group"><label>Tên lớp *</label><input type="text" name="class_name" value="<?= e($cls['class_name']) ?>" maxlength="150" required></div>
            <div class="form-group"><label>Niên khóa</label><input type="text" name="academic_year" value="<?= e((string)$cls['academic_year']) ?>" maxlength="9"></div>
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
        $pdo->beginTransaction();
        try {
            $co = $pdo->prepare('SELECT COUNT(*) FROM course_offerings WHERE class_id = ?');
            $co->execute([$id]);
            if ((int)$co->fetchColumn() > 0) {
                $pdo->rollBack();
                flash_set('error', 'Không thể lưu trữ lớp đang có lớp học phần tham chiếu.');
                redirect('admin/classes');
            }
            $pdo->prepare("UPDATE classes SET status = 'ARCHIVED', updated_at = ? WHERE id = ?")->execute([now_utc(), $id]);
            write_audit($user['id'], 'CLASS_ARCHIVE', 'CLASS', $id);
            $pdo->commit();
            flash_set('success', 'Đã lưu trữ lớp.');
        } catch (Throwable) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            flash_set('error', 'Không thể lưu trữ lớp.');
        }
        redirect('admin/classes');
    }

    if ($actionPath === '/students' && $method === 'POST') {
        verify_csrf();
        $classId = (int)($_POST['id'] ?? 0);
        $action = (string)($_POST['action'] ?? '');
        $studentCode = trim((string)($_POST['studentCode'] ?? ''));
        $studentId = (int)($_POST['student'] ?? 0);

        $pdo->beginTransaction();
        try {
            if ($action === 'join' && $studentCode !== '') {
                $st = $pdo->prepare(
                    "SELECT u.id FROM users u
                     JOIN user_roles ur ON ur.user_id = u.id
                     JOIN roles r ON r.id = ur.role_id
                     WHERE u.user_code = ? AND r.role_code = 'STUDENT' AND u.status = 'ACTIVE' LIMIT 1"
                );
                $st->execute([$studentCode]);
                $studentId = (int)$st->fetchColumn();
                if ($studentId <= 0) {
                    $pdo->rollBack();
                    flash_set('error', 'Không tìm thấy sinh viên hoạt động với mã này.');
                    redirect('admin/classes/detail?id=' . $classId);
                }
            }
            if ($action === 'join') {
                $now = now_utc();
                $pdo->prepare(
                    "INSERT INTO class_students (class_id, student_id, joined_at, status)
                     VALUES (?, ?, ?, 'ACTIVE')
                     ON DUPLICATE KEY UPDATE status = 'ACTIVE', left_at = NULL"
                )->execute([$classId, $studentId, $now]);
                write_audit($user['id'], 'CLASS_STUDENT_JOIN', 'CLASS', $classId, ['student_id' => $studentId]);
                flash_set('success', 'Đã thêm sinh viên vào lớp.');
            } elseif ($action === 'leave' && $studentId > 0) {
                $pdo->prepare("UPDATE class_students SET status = 'LEFT', left_at = ? WHERE class_id = ? AND student_id = ?")
                    ->execute([now_utc(), $classId, $studentId]);
                write_audit($user['id'], 'CLASS_STUDENT_LEAVE', 'CLASS', $classId, ['student_id' => $studentId]);
                flash_set('success', 'Đã cập nhật sinh viên rời lớp.');
            }
            $pdo->commit();
        } catch (Throwable) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            flash_set('error', 'Không thể cập nhật danh sách sinh viên.');
        }
        redirect('admin/classes/detail?id=' . $classId);
    }
}
