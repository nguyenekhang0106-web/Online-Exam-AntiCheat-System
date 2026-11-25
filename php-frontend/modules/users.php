<?php
declare(strict_types=1);

function handle_users(string $subPath, string $method): void
{
    $actor = require_auth(['ADMIN']);
    $pdo = get_db();

    if ($subPath === '/admin/users' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $roleFilter = strtoupper(trim((string)($_GET['role'] ?? '')));
        $statusFilter = strtoupper(trim((string)($_GET['status'] ?? '')));
        $sort = (string)($_GET['sort'] ?? 'created_at');
        $dir = strtoupper((string)($_GET['dir'] ?? 'DESC')) === 'ASC' ? 'ASC' : 'DESC';
        [$page, $size, $offset] = pagination_params(20);

        $sortMap = [
            'created_at' => 'u.created_at',
            'full_name' => 'u.full_name',
            'email' => 'u.email',
            'user_code' => 'u.user_code',
        ];
        $orderCol = $sortMap[$sort] ?? 'u.created_at';

        $where = ['1=1'];
        $params = [];
        if ($q !== '') {
            $where[] = '(u.full_name LIKE ? OR u.email LIKE ? OR u.user_code LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like, $like);
        }
        if (in_array($statusFilter, ['ACTIVE', 'INACTIVE', 'LOCKED'], true)) {
            $where[] = 'u.status = ?';
            $params[] = $statusFilter;
        }
        if (in_array($roleFilter, ['ADMIN', 'TEACHER', 'STUDENT'], true)) {
            $where[] = 'EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = u.id AND r.role_code = ?)';
            $params[] = $roleFilter;
        }

        $whereSql = implode(' AND ', $where);
        $cntStmt = $pdo->prepare("SELECT COUNT(*) FROM users u WHERE {$whereSql}");
        $cntStmt->execute($params);
        $total = (int)$cntStmt->fetchColumn();

        $sql = "SELECT u.id, u.user_code, u.full_name, u.email, u.phone, u.status, u.updated_at, u.created_at,
                       (SELECT GROUP_CONCAT(r.role_code ORDER BY FIELD(r.role_code,'ADMIN','TEACHER','STUDENT'))
                        FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = u.id) AS roles_csv
                FROM users u
                WHERE {$whereSql}
                ORDER BY {$orderCol} {$dir}, u.id DESC
                LIMIT {$size} OFFSET {$offset}";
        $stmt = $pdo->prepare($sql);
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header('Quản lý người dùng', $actor, '/admin/users');
        ?>
        <div class="page-head">
          <div>
            <h1>Danh sách người dùng</h1>
            <div class="page-head-sub">Tổng cộng <?= $total ?> tài khoản</div>
          </div>
          <a class="btn btn-primary" href="<?= e(base_url('admin/users/new')) ?>">+ Thêm tài khoản</a>
        </div>

        <form method="get" action="<?= e(base_url('admin/users')) ?>" class="filter-bar">
          <div class="form-group">
            <label>Tìm kiếm</label>
            <input type="text" name="q" value="<?= e($q) ?>" placeholder="Tên, mã, email...">
          </div>
          <div class="form-group">
            <label>Vai trò</label>
            <select name="role">
              <option value="">Tất cả</option>
              <?php foreach (['ADMIN', 'TEACHER', 'STUDENT'] as $r): ?>
                <option value="<?= e($r) ?>" <?= $roleFilter === $r ? 'selected' : '' ?>><?= e($r) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <div class="form-group">
            <label>Trạng thái</label>
            <select name="status">
              <option value="">Tất cả</option>
              <?php foreach (['ACTIVE', 'INACTIVE', 'LOCKED'] as $s): ?>
                <option value="<?= e($s) ?>" <?= $statusFilter === $s ? 'selected' : '' ?>><?= e($s) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <div class="form-group">
            <label>Sắp xếp</label>
            <select name="sort">
              <option value="created_at" <?= $sort === 'created_at' ? 'selected' : '' ?>>Ngày tạo</option>
              <option value="full_name" <?= $sort === 'full_name' ? 'selected' : '' ?>>Họ tên</option>
              <option value="email" <?= $sort === 'email' ? 'selected' : '' ?>>Email</option>
              <option value="user_code" <?= $sort === 'user_code' ? 'selected' : '' ?>>Mã</option>
            </select>
          </div>
          <div class="form-group">
            <label>Thứ tự</label>
            <select name="dir">
              <option value="DESC" <?= $dir === 'DESC' ? 'selected' : '' ?>>Giảm dần</option>
              <option value="ASC" <?= $dir === 'ASC' ? 'selected' : '' ?>>Tăng dần</option>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Mã</th>
                <th>Họ và tên</th>
                <th>Email</th>
                <th>Vai trò</th>
                <th>Trạng thái</th>
                <th>Thao tác</th>
              </tr>
            </thead>
            <tbody>
              <?php if (!$rows): ?>
                <tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Không có dữ liệu phù hợp.</td></tr>
              <?php endif; ?>
              <?php foreach ($rows as $u): ?>
                <tr>
                  <td><?= e($u['user_code'] ?: '—') ?></td>
                  <td><strong><?= e($u['full_name']) ?></strong></td>
                  <td><?= e($u['email']) ?></td>
                  <td>
                    <?php foreach (array_filter(explode(',', (string)$u['roles_csv'])) as $rc): ?>
                      <?= status_badge($rc) ?>
                    <?php endforeach; ?>
                  </td>
                  <td><?= status_badge($u['status']) ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url('admin/users/edit?id=' . $u['id'])) ?>">Sửa</a>
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url('admin/users/roles?id=' . $u['id'])) ?>">Vai trò</a>
                      <?php if ($u['status'] === 'ACTIVE'): ?>
                        <form method="post" action="<?= e(base_url('admin/users/lock')) ?>" class="inline-form">
                          <?= csrf_field() ?>
                          <input type="hidden" name="id" value="<?= (int)$u['id'] ?>">
                          <input type="hidden" name="version" value="<?= e($u['updated_at']) ?>">
                          <button type="submit" class="btn btn-danger btn-sm" data-confirm="Khóa tài khoản <?= e($u['full_name']) ?>?">Khóa</button>
                        </form>
                      <?php elseif ($u['status'] === 'LOCKED'): ?>
                        <form method="post" action="<?= e(base_url('admin/users/unlock')) ?>" class="inline-form">
                          <?= csrf_field() ?>
                          <input type="hidden" name="id" value="<?= (int)$u['id'] ?>">
                          <input type="hidden" name="version" value="<?= e($u['updated_at']) ?>">
                          <button type="submit" class="btn btn-primary btn-sm" data-confirm="Mở khóa tài khoản <?= e($u['full_name']) ?>?">Mở khóa</button>
                        </form>
                      <?php endif; ?>
                    </div>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php render_pagination($page, $size, $total, 'admin/users', ['q' => $q, 'role' => $roleFilter, 'status' => $statusFilter, 'sort' => $sort, 'dir' => $dir]); ?>
        <?php
        render_footer();
        return;
    }

    if ($subPath === '/admin/users/new') {
        $error = null;
        $form = ['user_code' => '', 'full_name' => '', 'email' => '', 'phone' => '', 'role' => 'STUDENT'];
        if ($method === 'POST') {
            verify_csrf();
            $form['user_code'] = trim((string)($_POST['user_code'] ?? ''));
            $form['full_name'] = trim((string)($_POST['full_name'] ?? ''));
            $form['email'] = trim((string)($_POST['email'] ?? ''));
            $form['phone'] = trim((string)($_POST['phone'] ?? ''));
            $form['role'] = strtoupper(trim((string)($_POST['role'] ?? '')));
            $pass = (string)($_POST['password'] ?? '');
            $confirm = (string)($_POST['confirm_password'] ?? '');

            if ($form['full_name'] === '' || $form['email'] === '' || !filter_var($form['email'], FILTER_VALIDATE_EMAIL)) {
                $error = 'Họ tên và email hợp lệ là bắt buộc.';
            } elseif (!in_array($form['role'], ['ADMIN', 'TEACHER', 'STUDENT'], true)) {
                $error = 'Vui lòng chọn vai trò hợp lệ.';
            } elseif (strlen($pass) < 12 || $pass !== $confirm) {
                $error = 'Mật khẩu phải tối thiểu 12 ký tự và khớp với xác nhận mật khẩu.';
            } else {
                $pdo->beginTransaction();
                try {
                    $now = now_utc();
                    $ins = $pdo->prepare(
                        'INSERT INTO users (user_code, full_name, email, password_hash, phone, status, created_at, updated_at)
                         VALUES (?, ?, ?, ?, ?, ?, ?, ?)'
                    );
                    $ins->execute([
                        $form['user_code'] !== '' ? $form['user_code'] : null,
                        $form['full_name'],
                        $form['email'],
                        hash_password($pass),
                        $form['phone'] !== '' ? $form['phone'] : null,
                        'ACTIVE',
                        $now,
                        $now,
                    ]);
                    $newId = (int)$pdo->lastInsertId();

                    $rStmt = $pdo->prepare('SELECT id FROM roles WHERE role_code = ?');
                    $rStmt->execute([$form['role']]);
                    $roleId = (int)$rStmt->fetchColumn();
                    $pdo->prepare('INSERT INTO user_roles (user_id, role_id, assigned_at, assigned_by) VALUES (?, ?, ?, ?)')
                        ->execute([$newId, $roleId, $now, $actor['id']]);

                    write_audit($actor['id'], 'USER_CREATE', 'USER', $newId, ['role' => $form['role']]);
                    $pdo->commit();
                    flash_set('success', 'Đã tạo tài khoản mới thành công.');
                    redirect('admin/users');
                } catch (PDOException $ex) {
                    $pdo->rollBack();
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Email hoặc mã người dùng đã tồn tại.' : 'Không thể tạo tài khoản.';
                }
            }
        }

        render_header('Thêm tài khoản', $actor, '/admin/users');
        ?>
        <div class="page-head">
          <h1>Thêm tài khoản mới</h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/users')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:640px">
          <form method="post" action="<?= e(base_url('admin/users/new')) ?>">
            <?= csrf_field() ?>
            <div class="grid-2">
              <div class="form-group">
                <label>Họ và tên *</label>
                <input type="text" name="full_name" value="<?= e($form['full_name']) ?>" required>
              </div>
              <div class="form-group">
                <label>Mã người dùng</label>
                <input type="text" name="user_code" value="<?= e($form['user_code']) ?>">
              </div>
            </div>
            <div class="grid-2">
              <div class="form-group">
                <label>Email *</label>
                <input type="email" name="email" value="<?= e($form['email']) ?>" required>
              </div>
              <div class="form-group">
                <label>Số điện thoại</label>
                <input type="text" name="phone" value="<?= e($form['phone']) ?>">
              </div>
            </div>
            <div class="form-group">
              <label>Vai trò ban đầu *</label>
              <select name="role" required>
                <?php foreach (['STUDENT', 'TEACHER', 'ADMIN'] as $r): ?>
                  <option value="<?= e($r) ?>" <?= $form['role'] === $r ? 'selected' : '' ?>><?= e(role_label_vi($r)) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="grid-2">
              <div class="form-group">
                <label>Mật khẩu (tối thiểu 12 ký tự) *</label>
                <input type="password" name="password" minlength="12" required>
              </div>
              <div class="form-group">
                <label>Xác nhận mật khẩu *</label>
                <input type="password" name="confirm_password" minlength="12" required>
              </div>
            </div>
            <button type="submit" class="btn btn-primary">Lưu tài khoản</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($subPath === '/admin/users/edit') {
        $id = (int)($_REQUEST['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT id, user_code, full_name, email, phone, email_verified_at, updated_at FROM users WHERE id = ?');
        $stmt->execute([$id]);
        $target = $stmt->fetch();
        if (!$target) {
            abort_http(404, 'Không tìm thấy người dùng.');
        }

        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $fullName = trim((string)($_POST['full_name'] ?? ''));
            $userCode = trim((string)($_POST['user_code'] ?? ''));
            $email = trim((string)($_POST['email'] ?? ''));
            $phone = trim((string)($_POST['phone'] ?? ''));
            $version = trim((string)($_POST['version'] ?? ''));

            if ($fullName === '' || ($target['email_verified_at'] === null && !filter_var($email, FILTER_VALIDATE_EMAIL))) {
                $error = 'Họ tên và email hợp lệ là bắt buộc.';
            } else {
                $pdo->beginTransaction();
                try {
                    $lockStmt = $pdo->prepare('SELECT id, updated_at, email_verified_at FROM users WHERE id = ? FOR UPDATE');
                    $lockStmt->execute([$id]);
                    $locked = $lockStmt->fetch();
                    if (!$locked || $locked['updated_at'] !== $version) {
                        $pdo->rollBack();
                        abort_http(409, 'Dữ liệu đã được cập nhật bởi phiên khác. Vui lòng tải lại trang.');
                    }
                    $newEmail = $locked['email_verified_at'] !== null ? $target['email'] : $email;
                    $upd = $pdo->prepare('UPDATE users SET full_name = ?, user_code = ?, email = ?, phone = ?, updated_at = ? WHERE id = ?');
                    $upd->execute([
                        $fullName,
                        $userCode !== '' ? $userCode : null,
                        $newEmail,
                        $phone !== '' ? $phone : null,
                        now_utc(),
                        $id,
                    ]);
                    write_audit($actor['id'], 'USER_UPDATE', 'USER', $id);
                    $pdo->commit();
                    flash_set('success', 'Đã cập nhật thông tin người dùng.');
                    redirect('admin/users');
                } catch (PDOException $ex) {
                    if ($pdo->inTransaction()) {
                        $pdo->rollBack();
                    }
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Email hoặc mã người dùng bị trùng.' : 'Không thể cập nhật.';
                }
            }
        }

        render_header('Sửa tài khoản', $actor, '/admin/users');
        ?>
        <div class="page-head">
          <h1>Sửa tài khoản: <?= e($target['full_name']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url('admin/users')) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:640px">
          <form method="post" action="<?= e(base_url('admin/users/edit?id=' . $id)) ?>">
            <?= csrf_field() ?>
            <input type="hidden" name="id" value="<?= $id ?>">
            <input type="hidden" name="version" value="<?= e($target['updated_at']) ?>">
            <div class="grid-2">
              <div class="form-group">
                <label>Họ và tên *</label>
                <input type="text" name="full_name" value="<?= e($target['full_name']) ?>" required>
              </div>
              <div class="form-group">
                <label>Mã người dùng</label>
                <input type="text" name="user_code" value="<?= e((string)$target['user_code']) ?>">
              </div>
            </div>
            <div class="grid-2">
              <div class="form-group">
                <label>Email <?= $target['email_verified_at'] !== null ? '(đã xác minh)' : '*' ?></label>
                <input type="email" name="email" value="<?= e($target['email']) ?>" <?= $target['email_verified_at'] !== null ? 'readonly' : 'required' ?>>
              </div>
              <div class="form-group">
                <label>Số điện thoại</label>
                <input type="text" name="phone" value="<?= e((string)$target['phone']) ?>">
              </div>
            </div>
            <button type="submit" class="btn btn-primary">Lưu thay đổi</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($subPath === '/admin/users/lock' || $subPath === '/admin/users/unlock') {
        if ($method !== 'POST') {
            abort_http(405, 'Phương thức không hợp lệ.');
        }
        verify_csrf();
        $id = (int)($_POST['id'] ?? 0);
        $version = trim((string)($_POST['version'] ?? ''));
        $isLock = $subPath === '/admin/users/lock';

        if ($isLock && $id === $actor['id']) {
            flash_set('error', 'Không thể tự khóa tài khoản của chính mình.');
            redirect('admin/users');
        }

        $pdo->beginTransaction();
        try {
            $pdo->query("SELECT id FROM roles WHERE role_code = 'ADMIN' FOR UPDATE")->fetch();
            $stmt = $pdo->prepare('SELECT id, status, updated_at FROM users WHERE id = ? FOR UPDATE');
            $stmt->execute([$id]);
            $target = $stmt->fetch();
            if (!$target) {
                $pdo->rollBack();
                abort_http(404, 'Không tìm thấy người dùng.');
            }
            if ($target['updated_at'] !== $version) {
                $pdo->rollBack();
                abort_http(409, 'Trạng thái tài khoản đã thay đổi.');
            }
            if ($isLock) {
                $isAdminTarget = (int)$pdo->query("SELECT COUNT(*) FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id={$id} AND r.role_code='ADMIN'")->fetchColumn() > 0;
                if ($isAdminTarget) {
                    $activeAdmins = (int)$pdo->query("SELECT COUNT(DISTINCT u.id) FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE r.role_code='ADMIN' AND u.status='ACTIVE'")->fetchColumn();
                    if ($activeAdmins <= 1) {
                        $pdo->rollBack();
                        flash_set('error', 'Không thể khóa ADMIN hoạt động cuối cùng.');
                        redirect('admin/users');
                    }
                }
                $pdo->prepare("UPDATE users SET status = 'LOCKED', updated_at = ? WHERE id = ? AND status = 'ACTIVE'")->execute([now_utc(), $id]);
                $pdo->prepare('UPDATE login_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL')->execute([now_utc(), $id]);
                write_audit($actor['id'], 'USER_LOCK', 'USER', $id);
                flash_set('success', 'Đã khóa tài khoản và thu hồi các phiên đăng nhập.');
            } else {
                $pdo->prepare("UPDATE users SET status = 'ACTIVE', updated_at = ? WHERE id = ? AND status = 'LOCKED'")->execute([now_utc(), $id]);
                write_audit($actor['id'], 'USER_UNLOCK', 'USER', $id);
                flash_set('success', 'Đã mở khóa tài khoản.');
            }
            $pdo->commit();
        } catch (Throwable $ex) {
            if ($pdo->inTransaction()) {
                $pdo->rollBack();
            }
            flash_set('error', 'Thao tác thất bại.');
        }
        redirect('admin/users');
    }

    if ($subPath === '/admin/users/roles') {
        $id = (int)($_REQUEST['id'] ?? 0);
        $stmt = $pdo->prepare('SELECT id, user_code, full_name, email, status FROM users WHERE id = ?');
        $stmt->execute([$id]);
        $target = $stmt->fetch();
        if (!$target) {
            abort_http(404, 'Không tìm thấy người dùng.');
        }

        if ($method === 'POST') {
            verify_csrf();
            $action = (string)($_POST['action'] ?? '');
            $roleCode = strtoupper(trim((string)($_POST['role'] ?? '')));

            $pdo->beginTransaction();
            try {
                $pdo->query("SELECT id FROM roles WHERE role_code = 'ADMIN' FOR UPDATE")->fetch();
                $pdo->prepare('SELECT id FROM users WHERE id = ? FOR UPDATE')->execute([$id]);

                $rStmt = $pdo->prepare('SELECT id FROM roles WHERE role_code = ?');
                $rStmt->execute([$roleCode]);
                $roleId = (int)$rStmt->fetchColumn();
                if ($roleId <= 0) {
                    $pdo->rollBack();
                    abort_http(400, 'Vai trò không hợp lệ.');
                }

                if ($action === 'grant') {
                    $pdo->prepare('INSERT IGNORE INTO user_roles (user_id, role_id, assigned_at, assigned_by) VALUES (?, ?, ?, ?)')
                        ->execute([$id, $roleId, now_utc(), $actor['id']]);
                    $pdo->prepare('UPDATE login_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL')->execute([now_utc(), $id]);
                    write_audit($actor['id'], 'ROLE_GRANT', 'USER', $id, ['role' => $roleCode]);
                    flash_set('success', "Đã cấp vai trò {$roleCode}.");
                } elseif ($action === 'revoke') {
                    if ($roleCode === 'ADMIN' && $id === $actor['id']) {
                        $pdo->rollBack();
                        flash_set('error', 'Không thể tự thu hồi vai trò ADMIN của chính mình.');
                        redirect('admin/users/roles?id=' . $id);
                    }
                    if ($roleCode === 'ADMIN') {
                        $activeAdmins = (int)$pdo->query("SELECT COUNT(DISTINCT u.id) FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE r.role_code='ADMIN' AND u.status='ACTIVE'")->fetchColumn();
                        if ($activeAdmins <= 1) {
                            $pdo->rollBack();
                            flash_set('error', 'Không thể thu hồi ADMIN hoạt động cuối cùng.');
                            redirect('admin/users/roles?id=' . $id);
                        }
                    }
                    $pdo->prepare('DELETE FROM user_roles WHERE user_id = ? AND role_id = ?')->execute([$id, $roleId]);
                    $pdo->prepare('UPDATE login_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL')->execute([now_utc(), $id]);
                    write_audit($actor['id'], 'ROLE_REVOKE', 'USER', $id, ['role' => $roleCode]);
                    flash_set('success', "Đã thu hồi vai trò {$roleCode}.");
                }
                $pdo->commit();
            } catch (Throwable) {
                if ($pdo->inTransaction()) {
                    $pdo->rollBack();
                }
                flash_set('error', 'Không thể cập nhật vai trò.');
            }
            redirect('admin/users/roles?id=' . $id);
        }

        $allRoles = $pdo->query("SELECT id, role_code, role_name FROM roles ORDER BY FIELD(role_code,'ADMIN','TEACHER','STUDENT')")->fetchAll();
        $assignedStmt = $pdo->prepare('SELECT role_id FROM user_roles WHERE user_id = ?');
        $assignedStmt->execute([$id]);
        $assignedIds = array_map('intval', array_column($assignedStmt->fetchAll(), 'role_id'));

        render_header('Vai trò người dùng', $actor, '/admin/users');
        ?>
        <div class="page-head">
          <div>
            <h1>Vai trò: <?= e($target['full_name']) ?></h1>
            <div class="page-head-sub"><?= e($target['email']) ?></div>
          </div>
          <a class="btn btn-outline" href="<?= e(base_url('admin/users')) ?>">Quay lại danh sách</a>
        </div>
        <div class="table-wrap" style="max-width:640px">
          <table>
            <thead>
              <tr><th>Vai trò</th><th>Trạng thái</th><th>Thao tác</th></tr>
            </thead>
            <tbody>
              <?php foreach ($allRoles as $r): $has = in_array((int)$r['id'], $assignedIds, true); ?>
                <tr>
                  <td><strong><?= e($r['role_code']) ?></strong> — <?= e($r['role_name']) ?></td>
                  <td><?= $has ? '<span class="badge badge-blue">Đang có</span>' : '<span class="badge badge-outline">Chưa có</span>' ?></td>
                  <td>
                    <form method="post" action="<?= e(base_url('admin/users/roles?id=' . $id)) ?>" class="inline-form">
                      <?= csrf_field() ?>
                      <input type="hidden" name="role" value="<?= e($r['role_code']) ?>">
                      <?php if ($has): ?>
                        <input type="hidden" name="action" value="revoke">
                        <button type="submit" class="btn btn-danger btn-sm" data-confirm="Thu hồi vai trò <?= e($r['role_code']) ?>?">Thu hồi</button>
                      <?php else: ?>
                        <input type="hidden" name="action" value="grant">
                        <button type="submit" class="btn btn-primary btn-sm">Cấp vai trò</button>
                      <?php endif; ?>
                    </form>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php
        render_footer();
        return;
    }
}

function render_pagination(int $page, int $size, int $total, string $route, array $query = []): void
{
    $totalPages = max(1, (int)ceil($total / $size));
    if ($totalPages <= 1) {
        return;
    }
    $mkUrl = function (int $p) use ($route, $query, $size): string {
        $q = array_filter(array_merge($query, ['page' => $p, 'size' => $size]), fn($v) => $v !== '' && $v !== null);
        return base_url($route . '?' . http_build_query($q));
    };
    ?>
    <div class="pagination">
      <div>Trang <?= $page ?> / <?= $totalPages ?> (<?= $total ?> mục)</div>
      <div class="pagination-links">
        <?php if ($page > 1): ?>
          <a class="btn btn-outline btn-sm" href="<?= e($mkUrl($page - 1)) ?>">Trước</a>
        <?php endif; ?>
        <?php if ($page < $totalPages): ?>
          <a class="btn btn-outline btn-sm" href="<?= e($mkUrl($page + 1)) ?>">Sau</a>
        <?php endif; ?>
      </div>
    </div>
    <?php
}
