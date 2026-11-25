<?php
declare(strict_types=1);

function handle_catalog(string $rolePrefix, string $entity, string $actionPath, string $method): void
{
    $user = require_auth(['ADMIN', 'TEACHER']);
    if (strtolower($user['role']) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $isAdmin = $user['role'] === 'ADMIN';
    $base = "{$rolePrefix}/{$entity}";

    if ($entity === 'topics') {
        handle_topics($pdo, $user, $base, $actionPath, $method);
        return;
    }
    if ($entity === 'banks') {
        handle_banks($pdo, $user, $isAdmin, $base, $actionPath, $method);
        return;
    }
    if ($entity === 'questions') {
        handle_questions($pdo, $user, $isAdmin, $base, $actionPath, $method);
        return;
    }
}

function handle_topics(PDO $pdo, array $user, string $base, string $actionPath, string $method): void
{
    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $subjectId = (int)($_GET['subject_id'] ?? 0);
        [$page, $size, $offset] = pagination_params(20);

        $where = ['1=1'];
        $params = [];
        if ($q !== '') {
            $where[] = '(t.topic_code LIKE ? OR t.topic_name LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like);
        }
        if ($subjectId > 0) {
            $where[] = 't.subject_id = ?';
            $params[] = $subjectId;
        }
        $whereSql = implode(' AND ', $where);
        $cnt = $pdo->prepare("SELECT COUNT(*) FROM topics t WHERE {$whereSql}");
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT t.*, s.subject_code, s.subject_name, p.topic_name AS parent_name
             FROM topics t
             JOIN subjects s ON s.id = t.subject_id
             LEFT JOIN topics p ON p.id = t.parent_topic_id
             WHERE {$whereSql}
             ORDER BY s.subject_code ASC, t.display_order ASC, t.id ASC
             LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();
        $subjects = $pdo->query("SELECT id, subject_code, subject_name FROM subjects WHERE status = 'ACTIVE' ORDER BY subject_code")->fetchAll();

        render_header('Chủ đề câu hỏi', $user, '/topics');
        ?>
        <div class="page-head">
          <div><h1>Danh sách chủ đề</h1><div class="page-head-sub">Tổng cộng <?= $total ?> chủ đề</div></div>
          <a class="btn btn-primary" href="<?= e(base_url($base . '/new')) ?>">+ Thêm chủ đề</a>
        </div>
        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group"><label>Tìm kiếm</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Mã hoặc tên chủ đề..."></div>
          <div class="form-group">
            <label>Môn học</label>
            <select name="subject_id">
              <option value="">Tất cả</option>
              <?php foreach ($subjects as $s): ?>
                <option value="<?= (int)$s['id'] ?>" <?= $subjectId === (int)$s['id'] ? 'selected' : '' ?>><?= e($s['subject_code']) ?> — <?= e($s['subject_name']) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>
        <div class="table-wrap">
          <table>
            <thead><tr><th>Mã chủ đề</th><th>Tên chủ đề</th><th>Môn học</th><th>Chủ đề cha</th><th>Thứ tự</th><th>Thao tác</th></tr></thead>
            <tbody>
              <?php if (!$rows): ?><tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Không có chủ đề nào.</td></tr><?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td><strong><?= e($r['topic_code']) ?></strong></td>
                  <td><?= e($r['topic_name']) ?></td>
                  <td><?= e($r['subject_code']) ?></td>
                  <td><?= e($r['parent_name'] ?: '—') ?></td>
                  <td><?= (int)$r['display_order'] ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/edit?id=' . $r['id'])) ?>">Sửa</a>
                    </div>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php render_pagination($page, $size, $total, $base, ['q' => $q, 'subject_id' => $subjectId ?: '']); ?>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/new' || $actionPath === '/edit') {
        $isEdit = $actionPath === '/edit';
        $id = $isEdit ? (int)($_REQUEST['id'] ?? 0) : 0;
        $topic = ['subject_id' => 0, 'parent_topic_id' => '', 'topic_code' => '', 'topic_name' => '', 'display_order' => 1];
        if ($isEdit) {
            $st = $pdo->prepare('SELECT * FROM topics WHERE id = ?');
            $st->execute([$id]);
            $topic = $st->fetch();
            if (!$topic) abort_http(404, 'Không tìm thấy chủ đề.');
        }

        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $topic['subject_id'] = (int)($_POST['subject_id'] ?? 0);
            $topic['parent_topic_id'] = trim((string)($_POST['parent_topic_id'] ?? ''));
            $topic['topic_code'] = strtoupper(trim((string)($_POST['topic_code'] ?? '')));
            $topic['topic_name'] = trim((string)($_POST['topic_name'] ?? ''));
            $topic['display_order'] = max(0, (int)($_POST['display_order'] ?? 0));

            if ($topic['subject_id'] <= 0 || $topic['topic_code'] === '' || $topic['topic_name'] === '') {
                $error = 'Môn học, mã chủ đề và tên chủ đề là bắt buộc.';
            } else {
                try {
                    $parent = $topic['parent_topic_id'] !== '' ? (int)$topic['parent_topic_id'] : null;
                    if ($isEdit) {
                        $pdo->prepare('UPDATE topics SET subject_id = ?, parent_topic_id = ?, topic_code = ?, topic_name = ?, display_order = ? WHERE id = ?')
                            ->execute([$topic['subject_id'], $parent, $topic['topic_code'], $topic['topic_name'], $topic['display_order'], $id]);
                        flash_set('success', 'Đã cập nhật chủ đề.');
                    } else {
                        $pdo->prepare('INSERT INTO topics (subject_id, parent_topic_id, topic_code, topic_name, display_order, created_at) VALUES (?, ?, ?, ?, ?, ?)')
                            ->execute([$topic['subject_id'], $parent, $topic['topic_code'], $topic['topic_name'], $topic['display_order'], now_utc()]);
                        flash_set('success', 'Đã tạo chủ đề mới.');
                    }
                    redirect($base);
                } catch (PDOException $ex) {
                    $error = str_contains($ex->getMessage(), 'Duplicate') ? 'Mã chủ đề đã tồn tại trong môn này.' : 'Không thể lưu chủ đề.';
                }
            }
        }

        $subjects = $pdo->query("SELECT id, subject_code, subject_name FROM subjects WHERE status = 'ACTIVE' ORDER BY subject_code")->fetchAll();
        $allTopics = $pdo->query('SELECT id, topic_code, topic_name FROM topics ORDER BY topic_code')->fetchAll();

        render_header($isEdit ? 'Sửa chủ đề' : 'Thêm chủ đề', $user, '/topics');
        ?>
        <div class="page-head">
          <h1><?= $isEdit ? 'Sửa chủ đề' : 'Thêm chủ đề mới' ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url($base . ($isEdit ? '/edit?id=' . $id : '/new'))) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Môn học *</label>
              <select name="subject_id" required>
                <option value="">-- Chọn môn --</option>
                <?php foreach ($subjects as $s): ?>
                  <option value="<?= (int)$s['id'] ?>" <?= (int)$topic['subject_id'] === (int)$s['id'] ? 'selected' : '' ?>><?= e($s['subject_code']) ?> — <?= e($s['subject_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="form-group">
              <label>Chủ đề cha</label>
              <select name="parent_topic_id">
                <option value="">Không có</option>
                <?php foreach ($allTopics as $pt): if ($isEdit && (int)$pt['id'] === $id) continue; ?>
                  <option value="<?= (int)$pt['id'] ?>" <?= (string)$topic['parent_topic_id'] === (string)$pt['id'] ? 'selected' : '' ?>><?= e($pt['topic_code']) ?> — <?= e($pt['topic_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="grid-2">
              <div class="form-group"><label>Mã chủ đề *</label><input type="text" name="topic_code" value="<?= e($topic['topic_code']) ?>" maxlength="30" required></div>
              <div class="form-group"><label>Thứ tự hiển thị</label><input type="number" name="display_order" value="<?= (int)$topic['display_order'] ?>" min="0"></div>
            </div>
            <div class="form-group"><label>Tên chủ đề *</label><input type="text" name="topic_name" value="<?= e($topic['topic_name']) ?>" maxlength="150" required></div>
            <button type="submit" class="btn btn-primary">Lưu chủ đề</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }
}

function handle_banks(PDO $pdo, array $user, bool $isAdmin, string $base, string $actionPath, string $method): void
{
    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        [$page, $size, $offset] = pagination_params(20);

        $where = ['1=1'];
        $params = [];
        if (!$isAdmin) {
            $where[] = "(qb.owner_id = ? OR qb.visibility = 'SHARED')";
            $params[] = $user['id'];
        }
        if ($q !== '') {
            $where[] = '(qb.bank_name LIKE ? OR s.subject_code LIKE ?)';
            $like = '%' . addcslashes($q, '%_\\') . '%';
            array_push($params, $like, $like);
        }
        $whereSql = implode(' AND ', $where);
        $cnt = $pdo->prepare("SELECT COUNT(*) FROM question_banks qb JOIN subjects s ON s.id = qb.subject_id WHERE {$whereSql}");
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT qb.*, s.subject_code, s.subject_name, u.full_name AS owner_name,
                    (SELECT COUNT(*) FROM questions q WHERE q.bank_id = qb.id AND q.status <> 'ARCHIVED') AS question_count
             FROM question_banks qb
             JOIN subjects s ON s.id = qb.subject_id
             JOIN users u ON u.id = qb.owner_id
             WHERE {$whereSql}
             ORDER BY qb.id DESC LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        render_header('Ngân hàng câu hỏi', $user, '/banks');
        ?>
        <div class="page-head">
          <div><h1>Ngân hàng câu hỏi</h1><div class="page-head-sub">Tổng cộng <?= $total ?> ngân hàng</div></div>
          <a class="btn btn-primary" href="<?= e(base_url($base . '/new')) ?>">+ Tạo ngân hàng</a>
        </div>
        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group"><label>Tìm kiếm</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Tên ngân hàng, mã môn..."></div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>
        <div class="table-wrap">
          <table>
            <thead><tr><th>Tên ngân hàng</th><th>Môn học</th><th>Chủ sở hữu</th><th>Phạm vi</th><th>Số câu hỏi</th><th>Thao tác</th></tr></thead>
            <tbody>
              <?php if (!$rows): ?><tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Chưa có ngân hàng câu hỏi nào.</td></tr><?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td><strong><?= e($r['bank_name']) ?></strong></td>
                  <td><?= e($r['subject_code']) ?></td>
                  <td><?= e($r['owner_name']) ?></td>
                  <td><?= status_badge($r['visibility']) ?></td>
                  <td><?= (int)$r['question_count'] ?></td>
                  <td>
                    <div class="actions-row">
                      <?php if ($isAdmin || (int)$r['owner_id'] === $user['id']): ?>
                        <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/edit?id=' . $r['id'])) ?>">Sửa</a>
                      <?php endif; ?>
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url(dirname($base) . '/questions?bank_id=' . $r['id'])) ?>">Xem câu hỏi</a>
                    </div>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php render_pagination($page, $size, $total, $base, ['q' => $q]); ?>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/new' || $actionPath === '/edit') {
        $isEdit = $actionPath === '/edit';
        $id = $isEdit ? (int)($_REQUEST['id'] ?? 0) : 0;
        $bank = ['subject_id' => 0, 'bank_name' => '', 'description' => '', 'visibility' => 'PRIVATE'];
        if ($isEdit) {
            $st = $pdo->prepare('SELECT * FROM question_banks WHERE id = ?');
            $st->execute([$id]);
            $bank = $st->fetch();
            if (!$bank) abort_http(404, 'Không tìm thấy ngân hàng câu hỏi.');
            if (!$isAdmin && (int)$bank['owner_id'] !== $user['id']) abort_http(403, 'Bạn không phải chủ sở hữu ngân hàng này.');
        }

        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $bank['subject_id'] = (int)($_POST['subject_id'] ?? 0);
            $bank['bank_name'] = trim((string)($_POST['bank_name'] ?? ''));
            $bank['description'] = trim((string)($_POST['description'] ?? ''));
            $bank['visibility'] = in_array($_POST['visibility'] ?? '', ['PRIVATE', 'SHARED'], true) ? $_POST['visibility'] : 'PRIVATE';
            if ($bank['subject_id'] <= 0 || $bank['bank_name'] === '') {
                $error = 'Môn học và tên ngân hàng là bắt buộc.';
            } else {
                $now = now_utc();
                if ($isEdit) {
                    $pdo->prepare('UPDATE question_banks SET subject_id = ?, bank_name = ?, description = ?, visibility = ?, updated_at = ? WHERE id = ?')
                        ->execute([$bank['subject_id'], $bank['bank_name'], $bank['description'] ?: null, $bank['visibility'], $now, $id]);
                    flash_set('success', 'Đã cập nhật ngân hàng câu hỏi.');
                } else {
                    $pdo->prepare('INSERT INTO question_banks (subject_id, owner_id, bank_name, description, visibility, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
                        ->execute([$bank['subject_id'], $user['id'], $bank['bank_name'], $bank['description'] ?: null, $bank['visibility'], $now, $now]);
                    flash_set('success', 'Đã tạo ngân hàng câu hỏi.');
                }
                redirect($base);
            }
        }

        $subjects = $pdo->query("SELECT id, subject_code, subject_name FROM subjects WHERE status = 'ACTIVE' ORDER BY subject_code")->fetchAll();
        render_header($isEdit ? 'Sửa ngân hàng' : 'Tạo ngân hàng', $user, '/banks');
        ?>
        <div class="page-head">
          <h1><?= $isEdit ? 'Sửa ngân hàng câu hỏi' : 'Tạo ngân hàng câu hỏi' ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:600px">
          <form method="post" action="<?= e(base_url($base . ($isEdit ? '/edit?id=' . $id : '/new'))) ?>">
            <?= csrf_field() ?>
            <div class="form-group">
              <label>Môn học *</label>
              <select name="subject_id" required>
                <option value="">-- Chọn môn --</option>
                <?php foreach ($subjects as $s): ?>
                  <option value="<?= (int)$s['id'] ?>" <?= (int)$bank['subject_id'] === (int)$s['id'] ? 'selected' : '' ?>><?= e($s['subject_code']) ?> — <?= e($s['subject_name']) ?></option>
                <?php endforeach; ?>
              </select>
            </div>
            <div class="form-group"><label>Tên ngân hàng *</label><input type="text" name="bank_name" value="<?= e($bank['bank_name']) ?>" required></div>
            <div class="form-group">
              <label>Phạm vi</label>
              <select name="visibility">
                <option value="PRIVATE" <?= $bank['visibility'] === 'PRIVATE' ? 'selected' : '' ?>>PRIVATE (Cá nhân)</option>
                <option value="SHARED" <?= $bank['visibility'] === 'SHARED' ? 'selected' : '' ?>>SHARED (Chia sẻ)</option>
              </select>
            </div>
            <div class="form-group"><label>Mô tả</label><textarea name="description" rows="3"><?= e((string)$bank['description']) ?></textarea></div>
            <button type="submit" class="btn btn-primary">Lưu ngân hàng</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }
}

function handle_questions(PDO $pdo, array $user, bool $isAdmin, string $base, string $actionPath, string $method): void
{
    if ($actionPath === '' && $method === 'GET') {
        $q = trim((string)($_GET['q'] ?? ''));
        $bankId = (int)($_GET['bank_id'] ?? 0);
        $status = strtoupper(trim((string)($_GET['status'] ?? '')));
        $difficulty = strtoupper(trim((string)($_GET['difficulty'] ?? '')));
        [$page, $size, $offset] = pagination_params(20);

        $where = ['1=1'];
        $params = [];
        if (!$isAdmin) {
            $where[] = "(qb.owner_id = ? OR qb.visibility = 'SHARED')";
            $params[] = $user['id'];
        }
        if ($bankId > 0) {
            $where[] = 'q.bank_id = ?';
            $params[] = $bankId;
        }
        if (in_array($status, ['DRAFT', 'PUBLISHED', 'ARCHIVED'], true)) {
            $where[] = 'q.status = ?';
            $params[] = $status;
        }
        if (in_array($difficulty, ['EASY', 'MEDIUM', 'HARD'], true)) {
            $where[] = 'q.difficulty = ?';
            $params[] = $difficulty;
        }
        if ($q !== '') {
            $where[] = 'qv.content LIKE ?';
            $params[] = '%' . addcslashes($q, '%_\\') . '%';
        }
        $whereSql = implode(' AND ', $where);

        $cnt = $pdo->prepare(
            "SELECT COUNT(*) FROM questions q
             JOIN question_banks qb ON qb.id = q.bank_id
             JOIN question_versions qv ON qv.question_id = q.id AND qv.version_no = (SELECT MAX(version_no) FROM question_versions WHERE question_id = q.id)
             WHERE {$whereSql}"
        );
        $cnt->execute($params);
        $total = (int)$cnt->fetchColumn();

        $stmt = $pdo->prepare(
            "SELECT q.*, qb.bank_name, qb.owner_id, t.topic_name, qv.id AS version_id, qv.version_no, qv.content, qv.default_points
             FROM questions q
             JOIN question_banks qb ON qb.id = q.bank_id
             LEFT JOIN topics t ON t.id = q.topic_id
             JOIN question_versions qv ON qv.question_id = q.id AND qv.version_no = (SELECT MAX(version_no) FROM question_versions WHERE question_id = q.id)
             WHERE {$whereSql}
             ORDER BY q.id DESC LIMIT {$size} OFFSET {$offset}"
        );
        $stmt->execute($params);
        $rows = $stmt->fetchAll();

        $banks = $pdo->query('SELECT id, bank_name FROM question_banks ORDER BY bank_name')->fetchAll();

        render_header('Ngân hàng câu hỏi · Câu hỏi', $user, '/questions');
        ?>
        <div class="page-head">
          <div><h1>Danh sách câu hỏi</h1><div class="page-head-sub">Tổng cộng <?= $total ?> câu hỏi</div></div>
          <a class="btn btn-primary" href="<?= e(base_url($base . '/new')) ?>">+ Thêm câu hỏi</a>
        </div>
        <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
          <div class="form-group"><label>Tìm nội dung</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Từ khóa..."></div>
          <div class="form-group">
            <label>Ngân hàng</label>
            <select name="bank_id">
              <option value="">Tất cả</option>
              <?php foreach ($banks as $b): ?>
                <option value="<?= (int)$b['id'] ?>" <?= $bankId === (int)$b['id'] ? 'selected' : '' ?>><?= e($b['bank_name']) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <div class="form-group">
            <label>Độ khó</label>
            <select name="difficulty">
              <option value="">Tất cả</option>
              <?php foreach (['EASY', 'MEDIUM', 'HARD'] as $d): ?>
                <option value="<?= e($d) ?>" <?= $difficulty === $d ? 'selected' : '' ?>><?= e($d) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <div class="form-group">
            <label>Trạng thái</label>
            <select name="status">
              <option value="">Tất cả</option>
              <?php foreach (['DRAFT', 'PUBLISHED', 'ARCHIVED'] as $st): ?>
                <option value="<?= e($st) ?>" <?= $status === $st ? 'selected' : '' ?>><?= e($st) ?></option>
              <?php endforeach; ?>
            </select>
          </div>
          <button type="submit" class="btn btn-dark">Lọc</button>
        </form>

        <div class="table-wrap">
          <table>
            <thead><tr><th>ID</th><th>Nội dung</th><th>Ngân hàng</th><th>Loại</th><th>Độ khó</th><th>Điểm</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
            <tbody>
              <?php if (!$rows): ?><tr><td colspan="8" style="text-align:center;color:var(--gray-500)">Chưa có câu hỏi nào.</td></tr><?php endif; ?>
              <?php foreach ($rows as $r): ?>
                <tr>
                  <td>#<?= (int)$r['id'] ?> <small style="color:var(--gray-500)">v<?= (int)$r['version_no'] ?></small></td>
                  <td style="max-width:340px"><?= e(mb_strimwidth($r['content'], 0, 100, '...')) ?></td>
                  <td><?= e($r['bank_name']) ?></td>
                  <td><?= e($r['question_type']) ?></td>
                  <td><?= status_badge($r['difficulty']) ?></td>
                  <td><?= e((string)$r['default_points']) ?></td>
                  <td><?= status_badge($r['status']) ?></td>
                  <td>
                    <div class="actions-row">
                      <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/detail?id=' . $r['id'])) ?>">Chi tiết</a>
                      <?php if ($isAdmin || (int)$r['owner_id'] === $user['id']): ?>
                        <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/edit?id=' . $r['id'])) ?>">Sửa</a>
                      <?php endif; ?>
                    </div>
                  </td>
                </tr>
              <?php endforeach; ?>
            </tbody>
          </table>
        </div>
        <?php render_pagination($page, $size, $total, $base, ['q' => $q, 'bank_id' => $bankId ?: '', 'status' => $status, 'difficulty' => $difficulty]); ?>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/detail' && $method === 'GET') {
        $id = (int)($_GET['id'] ?? 0);
        $stmt = $pdo->prepare(
            "SELECT q.*, qb.bank_name, qb.owner_id, t.topic_name, qv.id AS version_id, qv.version_no, qv.content, qv.explanation, qv.default_points
             FROM questions q
             JOIN question_banks qb ON qb.id = q.bank_id
             LEFT JOIN topics t ON t.id = q.topic_id
             JOIN question_versions qv ON qv.question_id = q.id AND qv.version_no = (SELECT MAX(version_no) FROM question_versions WHERE question_id = q.id)
             WHERE q.id = ?"
        );
        $stmt->execute([$id]);
        $q = $stmt->fetch();
        if (!$q) abort_http(404, 'Không tìm thấy câu hỏi.');

        $optStmt = $pdo->prepare('SELECT * FROM question_version_options WHERE question_version_id = ? ORDER BY display_order ASC');
        $optStmt->execute([(int)$q['version_id']]);
        $options = $optStmt->fetchAll();

        render_header('Chi tiết câu hỏi', $user, '/questions');
        ?>
        <div class="page-head">
          <h1>Câu hỏi #<?= (int)$q['id'] ?> (Phiên bản <?= (int)$q['version_no'] ?>)</h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <div class="card">
          <div class="actions-row" style="margin-bottom:12px">
            <?= status_badge($q['status']) ?>
            <?= status_badge($q['difficulty']) ?>
            <span class="badge badge-outline"><?= e($q['question_type']) ?></span>
            <span class="badge badge-outline"><?= e((string)$q['default_points']) ?> điểm</span>
          </div>
          <p style="font-size:15px;font-weight:600;margin-bottom:14px"><?= nl2br(e($q['content'])) ?></p>
          <div>
            <?php foreach ($options as $opt): ?>
              <div class="option-item" style="<?= $opt['is_correct'] ? 'border-color:var(--blue-600);background:var(--blue-50)' : '' ?>">
                <strong><?= $opt['is_correct'] ? '✓' : '○' ?></strong>
                <span><?= e($opt['option_content']) ?></span>
              </div>
            <?php endforeach; ?>
          </div>
          <?php if ($q['explanation']): ?>
            <div class="alert alert-info" style="margin-top:12px"><strong>Giải thích:</strong> <?= nl2br(e($q['explanation'])) ?></div>
          <?php endif; ?>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($actionPath === '/new' || $actionPath === '/edit') {
        $isEdit = $actionPath === '/edit';
        $id = $isEdit ? (int)($_REQUEST['id'] ?? 0) : 0;
        $qData = [
            'bank_id' => 0, 'topic_id' => '', 'question_type' => 'SINGLE_CHOICE',
            'difficulty' => 'MEDIUM', 'status' => 'PUBLISHED', 'content' => '',
            'explanation' => '', 'default_points' => '1.00',
        ];
        $options = [
            ['option_content' => '', 'is_correct' => 1],
            ['option_content' => '', 'is_correct' => 0],
            ['option_content' => '', 'is_correct' => 0],
            ['option_content' => '', 'is_correct' => 0],
        ];

        if ($isEdit) {
            $st = $pdo->prepare(
                "SELECT q.*, qv.id AS version_id, qv.version_no, qv.content, qv.explanation, qv.default_points, qb.owner_id
                 FROM questions q
                 JOIN question_banks qb ON qb.id = q.bank_id
                 JOIN question_versions qv ON qv.question_id = q.id AND qv.version_no = (SELECT MAX(version_no) FROM question_versions WHERE question_id = q.id)
                 WHERE q.id = ?"
            );
            $st->execute([$id]);
            $row = $st->fetch();
            if (!$row) abort_http(404, 'Không tìm thấy câu hỏi.');
            if (!$isAdmin && (int)$row['owner_id'] !== $user['id']) abort_http(403, 'Bạn không có quyền sửa câu hỏi này.');
            $qData = $row;
            $optSt = $pdo->prepare('SELECT option_content, is_correct FROM question_version_options WHERE question_version_id = ? ORDER BY display_order ASC');
            $optSt->execute([(int)$row['version_id']]);
            $fetchedOpts = $optSt->fetchAll();
            if ($fetchedOpts) $options = $fetchedOpts;
        }

        $error = null;
        if ($method === 'POST') {
            verify_csrf();
            $qData['bank_id'] = (int)($_POST['bank_id'] ?? 0);
            $qData['topic_id'] = trim((string)($_POST['topic_id'] ?? ''));
            $qData['question_type'] = in_array($_POST['question_type'] ?? '', ['SINGLE_CHOICE', 'MULTIPLE_CHOICE'], true) ? $_POST['question_type'] : 'SINGLE_CHOICE';
            $qData['difficulty'] = in_array($_POST['difficulty'] ?? '', ['EASY', 'MEDIUM', 'HARD'], true) ? $_POST['difficulty'] : 'MEDIUM';
            $qData['status'] = in_array($_POST['status'] ?? '', ['DRAFT', 'PUBLISHED', 'ARCHIVED'], true) ? $_POST['status'] : 'DRAFT';
            $qData['content'] = trim((string)($_POST['content'] ?? ''));
            $qData['explanation'] = trim((string)($_POST['explanation'] ?? ''));
            $qData['default_points'] = number_format(max(0, (float)($_POST['default_points'] ?? 1)), 2, '.', '');

            $optTexts = $_POST['opt_text'] ?? [];
            $optCorrect = array_map('intval', $_POST['opt_correct'] ?? []);
            $parsedOpts = [];
            foreach ($optTexts as $idx => $txt) {
                $t = trim((string)$txt);
                if ($t !== '') {
                    $parsedOpts[] = ['option_content' => $t, 'is_correct' => in_array((int)$idx, $optCorrect, true) ? 1 : 0];
                }
            }
            $correctCount = array_sum(array_column($parsedOpts, 'is_correct'));

            if ($qData['bank_id'] <= 0 || $qData['content'] === '' || count($parsedOpts) < 2 || $correctCount < 1) {
                $error = 'Cần chọn ngân hàng, nhập nội dung, ít nhất 2 đáp án và ít nhất 1 đáp án đúng.';
            } elseif ($qData['question_type'] === 'SINGLE_CHOICE' && $correctCount !== 1) {
                $error = 'Câu hỏi SINGLE_CHOICE chỉ được có đúng 1 đáp án đúng.';
            } else {
                $pdo->beginTransaction();
                try {
                    $now = now_utc();
                    $topicVal = $qData['topic_id'] !== '' ? (int)$qData['topic_id'] : null;
                    if ($isEdit) {
                        $pdo->prepare('UPDATE questions SET bank_id = ?, topic_id = ?, question_type = ?, difficulty = ?, status = ?, updated_at = ? WHERE id = ?')
                            ->execute([$qData['bank_id'], $topicVal, $qData['question_type'], $qData['difficulty'], $qData['status'], $now, $id]);
                        $nextVer = (int)$qData['version_no'] + 1;
                    } else {
                        $pdo->prepare('INSERT INTO questions (bank_id, topic_id, author_id, question_type, difficulty, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)')
                            ->execute([$qData['bank_id'], $topicVal, $user['id'], $qData['question_type'], $qData['difficulty'], $qData['status'], $now, $now]);
                        $id = (int)$pdo->lastInsertId();
                        $nextVer = 1;
                    }
                    $pdo->prepare('INSERT INTO question_versions (question_id, version_no, content, explanation, default_points, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
                        ->execute([$id, $nextVer, $qData['content'], $qData['explanation'] ?: null, $qData['default_points'], $user['id'], $now]);
                    $verId = (int)$pdo->lastInsertId();

                    $optIns = $pdo->prepare('INSERT INTO question_version_options (question_version_id, option_content, is_correct, display_order) VALUES (?, ?, ?, ?)');
                    foreach ($parsedOpts as $order => $op) {
                        $optIns->execute([$verId, $op['option_content'], $op['is_correct'], $order]);
                    }
                    $pdo->commit();
                    flash_set('success', $isEdit ? "Đã lưu phiên bản v{$nextVer} của câu hỏi." : 'Đã tạo câu hỏi mới.');
                    redirect($base);
                } catch (Throwable) {
                    $pdo->rollBack();
                    $error = 'Không thể lưu câu hỏi.';
                }
            }
        }

        $banks = $isAdmin
            ? $pdo->query('SELECT id, bank_name FROM question_banks ORDER BY bank_name')->fetchAll()
            : $pdo->query("SELECT id, bank_name FROM question_banks WHERE owner_id = {$user['id']} ORDER BY bank_name")->fetchAll();
        $topics = $pdo->query('SELECT id, topic_code, topic_name FROM topics ORDER BY topic_code')->fetchAll();

        render_header($isEdit ? 'Sửa câu hỏi' : 'Thêm câu hỏi', $user, '/questions');
        ?>
        <div class="page-head">
          <h1><?= $isEdit ? 'Sửa câu hỏi #' . $id : 'Thêm câu hỏi mới' ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <?php if ($error): ?><div class="alert alert-error"><?= e($error) ?></div><?php endif; ?>
        <div class="card" style="max-width:760px">
          <form method="post" action="<?= e(base_url($base . ($isEdit ? '/edit?id=' . $id : '/new'))) ?>">
            <?= csrf_field() ?>
            <div class="grid-2">
              <div class="form-group">
                <label>Ngân hàng câu hỏi *</label>
                <select name="bank_id" required>
                  <option value="">-- Chọn ngân hàng --</option>
                  <?php foreach ($banks as $b): ?>
                    <option value="<?= (int)$b['id'] ?>" <?= (int)$qData['bank_id'] === (int)$b['id'] ? 'selected' : '' ?>><?= e($b['bank_name']) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
              <div class="form-group">
                <label>Chủ đề</label>
                <select name="topic_id">
                  <option value="">Không chọn</option>
                  <?php foreach ($topics as $t): ?>
                    <option value="<?= (int)$t['id'] ?>" <?= (string)$qData['topic_id'] === (string)$t['id'] ? 'selected' : '' ?>><?= e($t['topic_code']) ?> — <?= e($t['topic_name']) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
            </div>
            <div class="grid-4">
              <div class="form-group">
                <label>Loại câu hỏi</label>
                <select name="question_type">
                  <option value="SINGLE_CHOICE" <?= $qData['question_type'] === 'SINGLE_CHOICE' ? 'selected' : '' ?>>Một đáp án</option>
                  <option value="MULTIPLE_CHOICE" <?= $qData['question_type'] === 'MULTIPLE_CHOICE' ? 'selected' : '' ?>>Nhiều đáp án</option>
                </select>
              </div>
              <div class="form-group">
                <label>Độ khó</label>
                <select name="difficulty">
                  <?php foreach (['EASY', 'MEDIUM', 'HARD'] as $d): ?>
                    <option value="<?= e($d) ?>" <?= $qData['difficulty'] === $d ? 'selected' : '' ?>><?= e($d) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
              <div class="form-group">
                <label>Điểm mặc định</label>
                <input type="number" name="default_points" step="0.25" min="0" value="<?= e((string)$qData['default_points']) ?>">
              </div>
              <div class="form-group">
                <label>Trạng thái</label>
                <select name="status">
                  <?php foreach (['DRAFT', 'PUBLISHED', 'ARCHIVED'] as $st): ?>
                    <option value="<?= e($st) ?>" <?= $qData['status'] === $st ? 'selected' : '' ?>><?= e($st) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
            </div>
            <div class="form-group">
              <label>Nội dung câu hỏi *</label>
              <textarea name="content" rows="3" required><?= e($qData['content']) ?></textarea>
            </div>
            <div class="form-group">
              <label>Các đáp án (tick vào đáp án đúng)</label>
              <?php for ($i = 0; $i < max(4, count($options)); $i++): $op = $options[$i] ?? ['option_content' => '', 'is_correct' => 0]; ?>
                <div style="display:flex;gap:8px;align-items:center;margin-bottom:6px">
                  <input type="checkbox" name="opt_correct[]" value="<?= $i ?>" <?= !empty($op['is_correct']) ? 'checked' : '' ?>>
                  <input type="text" name="opt_text[<?= $i ?>]" value="<?= e($op['option_content']) ?>" placeholder="Đáp án <?= $i + 1 ?>" style="flex:1">
                </div>
              <?php endfor; ?>
            </div>
            <div class="form-group">
              <label>Giải thích (tùy chọn)</label>
              <textarea name="explanation" rows="2"><?= e((string)$qData['explanation']) ?></textarea>
            </div>
            <button type="submit" class="btn btn-primary">Lưu câu hỏi</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }
}
