<?php
declare(strict_types=1);

function handle_enrollments(string $rolePrefix, string $actionPath, string $method): void
{
    $user = require_auth();
    $role = $user['role'];
    if (strtolower($role) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/enrollments';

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
            $where[] = 'ce.student_id = ?';
            $params[] = $user['id'];
        }
        if ($q !== '') {
            $where[] = '(s.subject_code LIKE ? OR u.full_name LIKE ? OR u.user_code LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like, $like);
        }
        if (in_array($status, ['ENROLLED', 'WITHDRAWN', 'COMPLETED'], true)) {
            $where[] = 'ce.status = ?';
            $params[] = $status;
        }
        $whereSql = implode(' AND ', $where);

        $cnt = $pdo->prepare(
            "SELECT COUNT(*) FROM course_enrollments ce
             JOIN course_offerings co ON co.id = ce.offering_id
             JOIN subjects s ON s.id = co.subject_id
             JOIN users u ON u.id = ce.student_id
             WHERE {$whereSql}"
        );
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT ce.*, co.academic_year, co.semester, s.subject_code, s.subject_name,
                    c.class_code, u.user_code AS student_code, u.full_name AS student_name
             FROM course_enrollments ce
             JOIN course_offerings co ON co.id = ce.offering_id
             JOIN subjects s ON s.id = co.subject_id
             JOIN classes c ON c.id = co.class_id
             JOIN users u ON u.id = ce.student_id
             WHERE {$whereSql}
             ORDER BY ce.enrolled_at DESC LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header($role === 'STUDENT' ? 'Ghi danh của tôi' : 'Ghi danh sinh viên', $user, '/enrollments');
        ?>
        <div class="page-head">
          <div>
            <h1><?= $role === 'STUDENT' ? 'Ghi danh của tôi' : 'Quản lý ghi danh sinh viên' ?></h1>
            <div class="page-head-sub">Tổng cộng <?= $total ?> lượt ghi danh</div>
          </div>
          <?php if ($role === 'ADMIN'): ?>
            <a class="btn btn-primary" href="<?= e(base_url('admin/enrollments/new')) ?>">+ Ghi danh sinh viên</a>
          <?php endif; ?>
        </div>

        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group"><label>Tìm kiếm</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Mã SV, tên SV, môn..."></div>
          <div class="form-group">
            <label>Trạng thái</label>
            <select name="status">
              <option value="">Tất cả</option>
              <?php foreach (['ENROLLED', 'WITHDRAWN', 'COMPLETED'] as $st): ?>
                <option value="<?= e($st) ?>" <?= $status === $st ? 'selected' : '' ?>><?= e($st) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>Sinh viên</th><th>Môn học</th><th>Lớp</th><th>Kỳ học</th><th>Trạng thái</th><th>Ngày ghi danh</th><?php if ($role === 'ADMIN'): ?><th>Thao tác</th><?php endif; ?></tr>
            </thead>
            <tbody>
              <?php if (!$rows): ?>
                <tr><td colspan="<?= $role === 'ADMIN' ? 7 : 6 ?>" style="text-align:center;color:var(--gray-500)">Không có dữ liệu ghi danh.</td></tr>
              <?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td><strong><?= e($r['student_name']) ?></strong> (<?= e($r['student_code'] ?: '—') ?>)</td>
                  <td><?= e($r['subject_code']) ?> — <?= e($r['subject_name']) ?></td>
                  <td><?= e($r['class_code']) ?></td>
                  <td><?= e($r['academic_year']) ?> · <?= e($r['semester']) ?></td>
                  <td><?= status_badge($r['status']) ?></td>
                  <td><?= fmt_dt($r['enrolled_at']) ?></td>
                  <?php if ($role === 'ADMIN'): ?>
                    <td>
                      <div class="actions-row">
                        <?php if ($r['status'] === 'ENROLLED'): ?>
                          <form method="post" action="<?= e(base_url('admin/enrollments/complete')) ?>" class="inline-form">
                            <?= csrf_field() ?>
                            <input type="hidden" name="offering_id" value="<?= (int)$r['offering_id'] ?>">
                            <input type="hidden" name="student_id" value="<?= (int)$r['student_id'] ?>">
                            <button type="submit" class="btn btn-primary btn-sm">Hoàn thành</button>
                          </form>
                          <form method="post" action="<?= e(base_url('admin/enrollments/withdraw')) ?>" class="inline-form">
                            <?= csrf_field() ?>
                            <input type="hidden" name="offering_id" value="<?= (int)$r['offering_id'] ?>">
                            <input type="hidden" name="student_id" value="<?= (int)$r['student_id'] ?>">
                            <button type="submit" class="btn btn-danger btn-sm" data-confirm="Rút ghi danh sinh viên này?">Rút</button>
                          </form>
                        <?php endif; ?>
                      </div>
                    </td>
                  <?php endif; ?>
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

    if ($role !== 'ADMIN') {
        abort_http(403, 'Chỉ ADMIN được phép thao tác.');
    }

    if ($actionPath === '/new') {
        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $offeringId = (int)($_POST['offering_id'] ?? 0);
            $studentCode = trim((string)($_POST['student_code'] ?? ''));
            if ($offeringId <= 0 || $studentCode === '') {
                $error = 'Vui lòng chọn lớp học phần và nhập mã sinh viên.';
            } else {
                $st = $pdo->prepare(
                    "SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id = u.id JOIN roles r ON r.id = ur.role_id
                     WHERE u.user_code = ? AND r.role_code = 'STUDENT' AND u.status = 'ACTIVE' LIMIT 1"
                );
                $st->execute([$studentCode]);
                $studentId = (int)$st->fetchColumn();
                if ($studentId <= 0) {
                    $error = 'Không tìm thấy sinh viên hoạt động với mã này.';
                } else {
                    $pdo->prepare(
                        "INSERT INTO course_enrollments (offering_id, student_id, enrolled_at, status)
                         VALUES (?, ?, ?, 'ENROLLED')
                         ON DUPLICATE KEY UPDATE status = 'ENROLLED', enrolled_at = VALUES(enrolled_at)"
                    )->execute([$offeringId, $studentId, now_utc()]);
                    write_audit($user['id'], 'ENROLLMENT_CREATE', 'COURSE_ENROLLMENT', $offeringId, ['student_id' => $studentId]);
                    flash_set('success', 'Đã ghi danh sinh viên vào học phần.');
                    redirect('admin/enrollments');
                }
            }
        }

        $offerings = $pdo->query(
            "SELECT co.id, s.subject_code, c.class_code, co.academic_year, co.semester
             FROM course_offerings co JOIN subjects s ON s.id = co.subject_id JOIN classes c ON c.id = co.class_id
             WHERE co.status = 'ACTIVE' ORDER BY co.id DESC"
        )->fetchAll();

        render_header('Ghi danh sinh viên', $user, '/enrollments');
        ?>
        <div class="page-head">
          <h1>Ghi danh sinh viên vào học phần</h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/enrollments')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:560px">
          <form method="post" action="<?= e(base_url('admin/enrollments/new')) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Lớp học phần *</label>
              <select name="offering_id" required>
                <option value="">-- Chọn lớp học phần --</option>
                <?php foreach ($offerings as $o): ?>
                  <option value="<?= (int)$o['id'] ?>">#<?= (int)$o['id'] ?> · <?= e($o['subject_code']) ?> (<?= e($o['class_code']) ?>) · <?= e($o['academic_year']) ?> <?= e($o['semester']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="form-group">
              <label>Mã sinh viên (user_code) *</label>
              <input type="text" name="student_code" required placeholder="VD: DEV_STUDENT">
            </div>
            <button type="submit" class="btn btn-primary">Ghi danh</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if (($actionPath === '/withdraw' || $actionPath === '/complete') && $method === 'POST') {
        verify_csrf();
        $offeringId = (int)($_POST['offering_id'] ?? 0);
        $studentId = (int)($_POST['student_id'] ?? 0);
        $newStatus = $actionPath === '/complete' ? 'COMPLETED' : 'WITHDRAWN';
        $pdo->prepare('UPDATE course_enrollments SET status = ? WHERE offering_id = ? AND student_id = ?')
            ->execute([$newStatus, $offeringId, $studentId]);
        write_audit($user['id'], 'ENROLLMENT_' . $newStatus, 'COURSE_ENROLLMENT', $offeringId, ['student_id' => $studentId]);
        flash_set('success', "Đã cập nhật trạng thái ghi danh thành {$newStatus}.");
        redirect('admin/enrollments');
    }
}
