<?php
declare(strict_types=1);

function handle_subjects(string $rolePrefix, string $actionPath, string $method): void
{
    $user = require_auth();
    $role = $user['role'];
    if (strtolower($role) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/subjects';

    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $status = strtoupper(trim((string)($_GET['status'] ?? '')));
        $sort = (string)($_GET['sort'] ?? 'code');
        $dir = strtoupper((string)($_GET['dir'] ?? 'ASC')) === 'DESC' ? 'DESC' : 'ASC';
        [$page, $size, $offset] = pagination_params(20);

        $sortMap = ['code' => 's.subject_code', 'name' => 's.subject_name', 'updated' => 's.updated_at'];
        $orderCol = $sortMap[$sort] ?? 's.subject_code';

        $where = ['1=1'];
        $params = [];
        if ($role === 'TEACHER') {
            $where[] = 'EXISTS (SELECT 1 FROM course_offerings co WHERE co.subject_id = s.id AND co.teacher_id = ?)';
            $params[] = $user['id'];
        } elseif ($role === 'STUDENT') {
            $where[] = "EXISTS (SELECT 1 FROM course_offerings co JOIN course_enrollments ce ON ce.offering_id = co.id WHERE co.subject_id = s.id AND ce.student_id = ? AND ce.status IN ('ENROLLED','COMPLETED'))";
            $params[] = $user['id'];
        }
        if ($q !== '') {
            $where[] = '(s.subject_code LIKE ? OR s.subject_name LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like);
        }
        if (in_array($status, ['ACTIVE', 'INACTIVE', 'ARCHIVED'], true)) {
            $where[] = 's.status = ?';
            $params[] = $status;
        }

        $whereSql = implode(' AND ', $where);
        $cnt = $pdo->prepare("SELECT COUNT(*) FROM subjects s WHERE {$whereSql}");
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare("SELECT s.* FROM subjects s WHERE {$whereSql} ORDER BY {$orderCol} {$dir}, s.id DESC LIMIT {$size} OFFSET {$offset}");
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header('Môn học', $user, '/subjects');
        ?>
        <div class="page-head">
          <div>
            <h1>Danh sách môn học</h1>
            <div class="page-head-sub">Tổng cộng <?= $total ?> môn học</div>
          </div>
          <?php if ($role === 'ADMIN'): ?>
            <a class="btn btn-primary" href="<?= e(base_url('admin/subjects/new')) ?>">+ Thêm môn học</a>
          <?php endif; ?>
        </div>

        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group">
            <label>Tìm kiếm</label>
            <input type="text" name="q" value="<?= e($q) ?>" placeholder="Mã hoặc tên môn...">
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
          <div class="form-group">
            <label>Sắp xếp</label>
            <select name="sort">
              <option value="code" <?= $sort === 'code' ? 'selected' : '' ?>>Mã môn</option>
              <option value="name" <?= $sort === 'name' ? 'selected' : '' ?>>Tên môn</option>
              <option value="updated" <?= $sort === 'updated' ? 'selected' : '' ?>>Cập nhật</option>
            </select>
          </div>
          <div class="form-group">
            <label>Thứ tự</label>
            <select name="dir">
              <option value="ASC" <?= $dir === 'ASC' ? 'selected' : '' ?>>Tăng dần</option>
              <option value="DESC" <?= $dir === 'DESC' ? 'selected' : '' ?>>Giảm dần</option>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>Mã môn</th><th>Tên môn học</th><th>Trạng thái</th><th>Cập nhật</th><th>Thao tác</th></tr>
            </thead>
            <tbody>
              <?php if (!$rows): ?>
                <tr><td colspan="5" style="text-align:center;color:var(--gray-500)">Không có môn học nào.</td></tr>
              <?php endif; ?>
              <?php foreach ($rows as $row): ?>
                <tr>
                  <td><strong><?= e($row['subject_code']) ?></strong></td>
                  <td><?= e($row['subject_name']) ?></td>
                  <td><?= status_badge($row['status']) ?></td>
                  <td><?= fmt_dt($row['updated_at']) ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/detail?id=' . $row['id'])) ?>">Chi tiết</a>
                      <?php if ($role === 'ADMIN'): ?>
                        <a class="btn btn-outline btn-sm" href="<?= e(base_url('admin/subjects/edit?id=' . $row['id'])) ?>">Sửa</a>
                        <?php if ($row['status'] !== 'ARCHIVED'): ?>
                          <form method="post" action="<?= e(base_url('admin/subjects/archive')) ?>" class="inline-form">
                            <?= csrf_field() ?>
                            <input type="hidden" name="id" value="<?= (int)$row['id'] ?>">
                            <input type="hidden" name="version" value="<?= e($row['updated_at']) ?>">
                            <button type="submit" class="btn btn-danger btn-sm" data-confirm="Lưu trữ môn <?= e($row['subject_code']) ?>?">Lưu trữ</button>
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
        <?php render_pagination($page, $size, $total, $base, ['q' => $q, 'status' => $status, 'sort' => $sort, 'dir' => $dir]); ?>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/detail' && $method === 'GET') {
        $id = (int)($_GET['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT * FROM subjects WHERE id = ?');
        $stmt->execute([$id]);
        $subject = $stmt->fetch();
        if (!$subject) {
            abort_http(404, 'Không tìm thấy môn học.');
        }
        render_header('Chi tiết môn học', $user, '/subjects');
        ?>
        <div class="page-head">
          <h1><?= e($subject['subject_code']) ?> — <?= e($subject['subject_name']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <div class="card">
          <table>
            <tbody>
              <tr><th style="width:180px">Mã môn</th><td><?= e($subject['subject_code']) ?></td></tr>
              <tr><th>Tên môn học</th><td><?= e($subject['subject_name']) ?></td></tr>
              <tr><th>Mô tả</th><td><?= e($subject['description'] ?: '—') ?></td></tr>
              <tr><th>Trạng thái</th><td><?= status_badge($subject['status']) ?></td></tr>
              <tr><th>Ngày tạo</th><td><?= fmt_dt($subject['created_at']) ?></td></tr>
              <tr><th>Cập nhật</th><td><?= fmt_dt($subject['updated_at']) ?></td></tr>
            </tbody>
          </table>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($role !== 'ADMIN') {
        abort_http(403, 'Chỉ ADMIN được phép thực hiện thao tác này.');
    }

    if ($actionPath === '/new') {
        $error = null;
        $form = ['subject_code' => '', 'subject_name' => '', 'description' => ''];
        if ($method === 'POST') {
            verify_csrf();
            $form['subject_code'] = strtoupper(trim((string)($_POST['subject_code'] ?? '')));
            $form['subject_name'] = trim((string)($_POST['subject_name'] ?? ''));
            $form['description'] = trim((string)($_POST['description'] ?? ''));

            if ($form['subject_code'] === '' || strlen($form['subject_code']) > 30 || $form['subject_name'] === '') {
                $error = 'Mã môn (tối đa 30 ký tự) và tên môn là bắt buộc.';
            } else {
                $pdo->beginTransaction();
                try {
                    $now = now_utc();
                    $pdo->prepare('INSERT INTO subjects (subject_code, subject_name, description, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)')
                        ->execute([$form['subject_code'], $form['subject_name'], $form['description'] ?: null, 'ACTIVE', $now, $now]);
                    $newId = (int)$pdo->lastInsertId();
                    write_audit($user['id'], 'SUBJECT_CREATE', 'SUBJECT', $newId);
                    $pdo->commit();
                    flash_set('success', 'Đã tạo môn học mới.');
                    redirect('admin/subjects');
                } catch (PDOException $ex) {
                    $pdo->rollBack();
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Mã môn học đã tồn tại.' : 'Không thể tạo môn học.';
                }
            }
        }
        render_header('Thêm môn học', $user, '/subjects');
        ?>
        <div class="page-head">
          <h1>Thêm môn học mới</h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/subjects')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url('admin/subjects/new')) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Mã môn *</label>
              <input type="text" name="subject_code" value="<?= e($form['subject_code']) ?>" maxlength="30" required>
            </div>
            <div class="form-group">
              <label>Tên môn học *</label>
              <input type="text" name="subject_name" value="<?= e($form['subject_name']) ?>" maxlength="200" required>
            </div>
            <div class="form-group">
              <label>Mô tả</label>
              <textarea name="description" rows="3"><?= e($form['description']) ?></textarea>
            </div>
            <button type="submit" class="btn btn-primary">Lưu môn học</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/edit') {
        $id = (int)($_REQUEST['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT * FROM subjects WHERE id = ?');
        $stmt->execute([$id]);
        $subject = $stmt->fetch();
        if (!$subject) {
            abort_http(404, 'Không tìm thấy môn học.');
        }
        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $code = strtoupper(trim((string)($_POST['subject_code'] ?? '')));
            $name = trim((string)($_POST['subject_name'] ?? ''));
            $desc = trim((string)($_POST['description'] ?? ''));
            $version = trim((string)($_POST['version'] ?? ''));
            if ($code === '' || strlen($code) > 30 || $name === '') {
                $error = 'Mã môn và tên môn là bắt buộc.';
            } else {
                $pdo->beginTransaction();
                try {
                    $lk = $pdo->prepare('SELECT updated_at FROM subjects WHERE id = ? FOR UPDATE');
                    $lk->execute([$id]);
                    if ($lk->fetchColumn() !== $version) {
                        $pdo->rollBack();
                        abort_http(409, 'Môn học đã bị sửa bởi phiên khác.');
                    }
                    $pdo->prepare('UPDATE subjects SET subject_code = ?, subject_name = ?, description = ?, updated_at = ? WHERE id = ?')
                        ->execute([$code, $name, $desc ?: null, now_utc(), $id]);
                    write_audit($user['id'], 'SUBJECT_UPDATE', 'SUBJECT', $id);
                    $pdo->commit();
                    flash_set('success', 'Đã cập nhật môn học.');
                    redirect('admin/subjects');
                } catch (PDOException $ex) {
                    if ($pdo->inTransaction()) $pdo->rollBack();
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Mã môn học đã tồn tại.' : 'Không thể cập nhật.';
                }
            }
        }
        render_header('Sửa môn học', $user, '/subjects');
        ?>
        <div class="page-head">
          <h1>Sửa môn học: <?= e($subject['subject_code']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/subjects')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url('admin/subjects/edit?id=' . $id)) ?>">
            <?= csrf_field() ?>
            <input type="hidden" name="id" value="<?= $id ?>">
            <input type="hidden" name="version" value="<?= e($subject['updated_at']) ?>">
            <div class="form-group">
              <label>Mã môn *</label>
              <input type="text" name="subject_code" value="<?= e($subject['subject_code']) ?>" maxlength="30" required>
            </div>
            <div class="form-group">
              <label>Tên môn học *</label>
              <input type="text" name="subject_name" value="<?= e($subject['subject_name']) ?>" maxlength="200" required>
            </div>
            <div class="form-group">
              <label>Mô tả</label>
              <textarea name="description" rows="3"><?= e((string)$subject['description']) ?></textarea>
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
        $version = trim((string)($_POST['version'] ?? ''));

        $pdo->beginTransaction();
        try {
            $lk = $pdo->prepare('SELECT updated_at FROM subjects WHERE id = ? FOR UPDATE');
            $lk->execute([$id]);
            $cur = $lk->fetchColumn();
            if (!$cur) {
                $pdo->rollBack();
                abort_http(404, 'Không tìm thấy môn học.');
            }
            if ($cur !== $version) {
                $pdo->rollBack();
                abort_http(409, 'Dữ liệu đã thay đổi.');
            }
            $refs = 0;
            foreach (['course_offerings', 'topics', 'question_banks', 'exams'] as $tbl) {
                $st = $pdo->prepare("SELECT COUNT(*) FROM {$tbl} WHERE subject_id = ?");
                $st->execute([$id]);
                $refs += (int)$st->fetchColumn();
            }
            if ($refs > 0) {
                $pdo->rollBack();
                flash_set('error', 'Không thể lưu trữ môn học đang được sử dụng trong học phần, chủ đề, ngân hàng hoặc đề thi.');
                redirect('admin/subjects');
            }
            $pdo->prepare("UPDATE subjects SET status = 'ARCHIVED', updated_at = ? WHERE id = ?")->execute([now_utc(), $id]);
            write_audit($user['id'], 'SUBJECT_ARCHIVE', 'SUBJECT', $id);
            $pdo->commit();
            flash_set('success', 'Đã lưu trữ môn học.');
        } catch (Throwable) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            flash_set('error', 'Không thể lưu trữ môn học.');
        }
        redirect('admin/subjects');
    }
}
