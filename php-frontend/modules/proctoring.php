<?php
declare(strict_types=1);

function handle_proctoring_heartbeat(): void
{
    $user = require_auth(['STUDENT']);
    verify_csrf();
    $pdo = get_db();
    $attemptId = (int)($_POST['attempt'] ?? 0);

    $st = $pdo->prepare('SELECT id, status, deadline_at FROM exam_attempts WHERE id = ? AND student_id = ?');
    $st->execute([$attemptId, $user['id']]);
    $att = $st->fetch();
    if (!$att) {
        json_response(['ok' => false], 404);
    }
    if ($att['status'] === 'FORCED_SUBMITTED') {
        json_response(['ok' => true, 'forcedSubmitted' => true]);
    }
    if ($att['status'] === 'IN_PROGRESS') {
        $pdo->prepare('UPDATE attempt_sessions SET last_seen_at = ? WHERE attempt_id = ? AND closed_at IS NULL')
            ->execute([now_utc(), $attemptId]);
    }
    json_response(['ok' => true, 'forcedSubmitted' => false]);
}

function handle_proctoring_events(string $rolePrefix, string $method): void
{
    $user = require_auth(['STUDENT', 'TEACHER', 'ADMIN']);
    if (strtolower($user['role']) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();

    if ($method === 'POST') {
        if ($user['role'] !== 'STUDENT') abort_http(403, 'Chỉ sinh viên gửi sự kiện giám sát.');
        verify_csrf();

        $attemptId = (int)($_POST['attempt'] ?? 0);
        $eventType = strtoupper(trim((string)($_POST['eventType'] ?? 'INFO')));
        $clientEventId = substr(trim((string)($_POST['eventKey'] ?? '')), 0, 36);
        $payload = (string)($_POST['payload'] ?? '{}');

        $st = $pdo->prepare(
            "SELECT ea.id, ea.exam_id, ea.status, e.policy_snapshot_json
             FROM exam_attempts ea JOIN exams e ON e.id = ea.exam_id
             WHERE ea.id = ? AND ea.student_id = ?"
        );
        $st->execute([$attemptId, $user['id']]);
        $att = $st->fetch();
        if (!$att) json_response(['ok' => false], 404);
        if ($att['status'] !== 'IN_PROGRESS') {
            json_response(['ok' => true, 'forcedSubmitted' => $att['status'] === 'FORCED_SUBMITTED']);
        }

        $severity = match ($eventType) {
            'FULLSCREEN_EXIT', 'TAB_HIDDEN' => 'HIGH',
            'WINDOW_BLUR', 'COPY_ATTEMPT', 'PASTE_ATTEMPT' => 'MEDIUM',
            default => 'LOW',
        };

        $now = now_utc();
        $sessId = $pdo->query("SELECT id FROM attempt_sessions WHERE attempt_id = {$attemptId} AND closed_at IS NULL ORDER BY id DESC LIMIT 1")->fetchColumn() ?: null;

        try {
            $pdo->prepare(
                'INSERT INTO proctoring_events (attempt_id, attempt_session_id, event_code, severity, client_occurred_at, server_received_at, client_event_id, detail_json)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?)'
            )->execute([$attemptId, $sessId, substr($eventType, 0, 60), $severity, $now, $now, $clientEventId ?: null, $payload]);
            $eventId = (int)$pdo->lastInsertId();
        } catch (PDOException) {
            json_response(['ok' => true, 'forcedSubmitted' => false]);
        }

        $forced = false;
        if (in_array($eventType, ['TAB_HIDDEN', 'FULLSCREEN_EXIT'], true)) {
            $pol = $att['policy_snapshot_json'] ? (json_decode($att['policy_snapshot_json'], true) ?: []) : [];
            $limit = $eventType === 'TAB_HIDDEN'
                ? (int)($pol['max_tab_switches'] ?? 3)
                : (int)($pol['max_fullscreen_exits'] ?? 2);

            $cntStmt = $pdo->prepare('SELECT COUNT(*) FROM proctoring_events WHERE attempt_id = ? AND event_code = ?');
            $cntStmt->execute([$attemptId, $eventType]);
            $observed = (int)$cntStmt->fetchColumn();

            if ($observed >= $limit && $limit > 0) {
                $title = $eventType === 'TAB_HIDDEN' ? 'Cảnh báo chuyển tab' : 'Cảnh báo thoát toàn màn hình';
                $body = "Bạn đã vi phạm {$eventType} ({$observed}/{$limit} lần cho phép).";
                $pdo->prepare('INSERT INTO notifications (recipient_id, type, title, body, created_at) VALUES (?, ?, ?, ?, ?)')
                    ->execute([$user['id'], 'PROCTORING_WARNING', $title, $body, $now]);
                $notifId = (int)$pdo->lastInsertId();

                $pdo->prepare(
                    'INSERT INTO proctoring_warnings (attempt_id, rule_code, source_event_id, observed_count, applied_limit, notification_id, created_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?)'
                )->execute([$attemptId, $eventType, $eventId, $observed, $limit, $notifId, $now]);
                $warnId = (int)$pdo->lastInsertId();

                if (!empty($pol['enforce_thresholds']) && $observed > $limit) {
                    $penalty = (float)($pol['penalty_points'] ?? 0);
                    grade_and_submit_attempt($pdo, $attemptId, 'FORCED_SUBMITTED', 'PROCTORING_ENFORCEMENT', $penalty, $warnId);
                    $forced = true;
                }
            }
        }

        json_response(['ok' => true, 'forcedSubmitted' => $forced]);
    }

    // GET event history
    $qExam = trim((string)($_GET['exam'] ?? ''));
    $qStudent = trim((string)($_GET['student'] ?? ''));
    [$page, $size, $offset] = pagination_params(25);

    $where = ['1=1'];
    $params = [];
    if ($user['role'] === 'STUDENT') {
        $where[] = 'ea.student_id = ?';
        $params[] = $user['id'];
    } elseif ($user['role'] === 'TEACHER') {
        $where[] = 'e.created_by = ?';
        $params[] = $user['id'];
    }
    if ($qExam !== '') {
        $where[] = 'e.title LIKE ?';
        $params[] = '%' . addcslashes($qExam, '%_\\') . '%';
    }
    if ($qStudent !== '') {
        $where[] = '(u.user_code LIKE ? OR u.full_name LIKE ?)';
        $like = '%' . addcslashes($qStudent, '%_\\') . '%';
        array_push($params, $like, $like);
    }
    $whereSql = implode(' AND ', $where);

    $cnt = $pdo->prepare(
        "SELECT COUNT(*) FROM proctoring_events pe
         JOIN exam_attempts ea ON ea.id = pe.attempt_id
         JOIN exams e ON e.id = ea.exam_id
         JOIN users u ON u.id = ea.student_id
         WHERE {$whereSql}"
    );
    $cnt->execute($params);
    $total = (int)$cnt->fetchColumn();

    $stmt = $pdo->prepare(
        "SELECT pe.*, ea.exam_id, ea.attempt_no, e.title AS exam_title, u.user_code, u.full_name AS student_name
         FROM proctoring_events pe
         JOIN exam_attempts ea ON ea.id = pe.attempt_id
         JOIN exams e ON e.id = ea.exam_id
         JOIN users u ON u.id = ea.student_id
         WHERE {$whereSql}
         ORDER BY pe.server_received_at DESC LIMIT {$size} OFFSET {$offset}"
    );
    $stmt->execute($params);
    $rows = $stmt->fetchAll();

    render_header('Lịch sử giám sát', $user, '/proctoring/events');
    ?>
    <div class="page-head">
      <div><h1>Lịch sử sự kiện giám sát</h1><div class="page-head-sub">Tổng cộng <?= $total ?> sự kiện</div></div>
    </div>
    <form method="get" action="<?= e(base_url($rolePrefix . '/proctoring/events')) ?>" class="filter-bar">
      <div class="form-group"><label>Đề thi</label><input type="text" name="exam" value="<?= e($qExam) ?>" placeholder="Tên đề thi..."></div>
      <?php if ($user['role'] !== 'STUDENT'): ?>
        <div class="form-group"><label>Sinh viên</label><input type="text" name="student" value="<?= e($qStudent) ?>" placeholder="Mã SV hoặc tên..."></div>
      <?php endif; ?>
      <button type="submit" class="btn btn-dark">Tìm kiếm</button>
    </form>
    <div class="table-wrap">
      <table>
        <thead><tr><th>Thời gian</th><th>Sinh viên</th><th>Đề thi</th><th>Lượt</th><th>Sự kiện</th><th>Mức độ</th></tr></thead>
        <tbody>
          <?php if (!$rows): ?><tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Không có sự kiện nào.</td></tr><?php endif; ?>
          <?php foreach ($rows as $r): ?>
            <tr>
              <td><?= fmt_dt($r['server_received_at']) ?></td>
              <td><?= e($r['student_name']) ?> (<?= e($r['user_code'] ?: '—') ?>)</td>
              <td><?= e($r['exam_title']) ?></td>
              <td>#<?= (int)$r['attempt_no'] ?></td>
              <td><strong><?= e($r['event_code']) ?></strong></td>
              <td><?= status_badge($r['severity']) ?></td>
            </tr>
          <?php endforeach; ?>
        </tbody>
      </table>
    </div>
    <?php render_pagination($page, $size, $total, $rolePrefix . '/proctoring/events', ['exam' => $qExam, 'student' => $qStudent]); ?>
    <?php
    render_footer();
}

function handle_proctoring_warnings(string $subPath, string $method): void
{
    $user = require_auth(['STUDENT', 'TEACHER']);
    $pdo = get_db();

    if ($subPath === '/student/proctoring/warnings/ack' && $method === 'POST') {
        verify_csrf();
        $warnId = (int)($_POST['warning'] ?? 0);
        $pdo->prepare(
            'UPDATE proctoring_warnings pw
             JOIN exam_attempts ea ON ea.id = pw.attempt_id
             SET pw.displayed_at = COALESCE(pw.displayed_at, ?)
             WHERE pw.id = ? AND ea.student_id = ?'
        )->execute([now_utc(), $warnId, $user['id']]);
        json_response(['ok' => true]);
    }

    if ($subPath === '/student/proctoring/warnings' && $method === 'GET') {
        $attemptId = (int)($_GET['attempt'] ?? 0);
        $stmt = $pdo->prepare(
            'SELECT pw.id, pw.rule_code, pw.observed_count, pw.applied_limit, n.title, n.body
             FROM proctoring_warnings pw
             JOIN exam_attempts ea ON ea.id = pw.attempt_id
             JOIN notifications n ON n.id = pw.notification_id
             WHERE pw.attempt_id = ? AND ea.student_id = ? AND pw.displayed_at IS NULL
             ORDER BY pw.id ASC'
        );
        $stmt->execute([$attemptId, $user['id']]);
        json_response(['warnings' => $stmt->fetchAll()]);
    }
}

function handle_violation_reviews(string $rolePrefix, string $actionPath, string $method): void
{
    $user = require_auth(['TEACHER', 'ADMIN']);
    if (strtolower($user['role']) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/proctoring/reviews';

    if ($actionPath === '/detail') {
        $attemptId = (int)($_REQUEST['attempt'] ?? ($_REQUEST['id'] ?? 0));
        $stmt = $pdo->prepare(
            "SELECT ea.*, e.title AS exam_title, e.created_by, u.user_code, u.full_name AS student_name
             FROM exam_attempts ea
             JOIN exams e ON e.id = ea.exam_id
             JOIN users u ON u.id = ea.student_id
             WHERE ea.id = ?"
        );
        $stmt->execute([$attemptId]);
        $att = $stmt->fetch();
        if (!$att) abort_http(404, 'Không tìm thấy lượt thi.');
        if ($user['role'] === 'TEACHER' && (int)$att['created_by'] !== $user['id']) {
            abort_http(403, 'Bạn không quản lý đề thi này.');
        }

        if ($method === 'POST') {
            verify_csrf();
            $decision = strtoupper(trim((string)($_POST['decision'] ?? '')));
            $reason = trim((string)($_POST['reason'] ?? ''));
            $relEvent = (int)($_POST['related_event_id'] ?? 0);

            if (!in_array($decision, ['VALID_EVENT', 'FALSE_POSITIVE', 'WARNING', 'INVALIDATE_ATTEMPT'], true) || $reason === '') {
                flash_set('error', 'Vui lòng chọn quyết định và nhập lý do.');
                redirect($base . '/detail?attempt=' . $attemptId);
            }

            $pdo->beginTransaction();
            try {
                $pdo->prepare(
                    'INSERT INTO violation_reviews (attempt_id, related_event_id, reviewer_id, decision, reason, reviewed_at)
                     VALUES (?, ?, ?, ?, ?, ?)'
                )->execute([$attemptId, $relEvent > 0 ? $relEvent : null, $user['id'], $decision, $reason, now_utc()]);

                if ($decision === 'INVALIDATE_ATTEMPT') {
                    $pdo->prepare("UPDATE exam_attempts SET status = 'INVALIDATED', total_score = 0, percentage = 0, passed = 0 WHERE id = ?")
                        ->execute([$attemptId]);
                }
                write_audit($user['id'], 'VIOLATION_REVIEW_' . $decision, 'EXAM_ATTEMPT', $attemptId, ['reason' => $reason]);
                $pdo->commit();
                flash_set('success', 'Đã lưu kết quả duyệt vi phạm.');
            } catch (Throwable) {
                $pdo->rollBack();
                flash_set('error', 'Không thể lưu đánh giá.');
            }
            redirect($base . '/detail?attempt=' . $attemptId);
        }

        $events = $pdo->prepare('SELECT * FROM proctoring_events WHERE attempt_id = ? ORDER BY server_received_at DESC');
        $events->execute([$attemptId]);
        $evRows = $events->fetchAll();

        $reviews = $pdo->prepare(
            'SELECT vr.*, u.full_name AS reviewer_name
             FROM violation_reviews vr JOIN users u ON u.id = vr.reviewer_id
             WHERE vr.attempt_id = ? ORDER BY vr.reviewed_at DESC'
        );
        $reviews->execute([$attemptId]);
        $revRows = $reviews->fetchAll();

        render_header('Chi tiết duyệt vi phạm', $user, '/proctoring/reviews');
        ?>
        <div class="page-head">
          <div>
            <h1>Duyệt vi phạm · Lượt thi #<?= $attemptId ?></h1>
            <div class="page-head-sub"><?= e($att['exam_title']) ?> · <?= e($att['student_name']) ?> (<?= e($att['user_code'] ?: '—') ?>) · <?= status_badge($att['status']) ?></div>
          </div>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>

        <div class="grid-2">
          <div class="card">
            <h2 class="card-title">Lập biên bản / Quyết định</h2>
            <form method="post" action="<?= e(base_url($base . '/detail?attempt=' . $attemptId)) ?>">
              <?= csrf_field() ?>
              <div class="form-group">
                <label>Quyết định *</label>
                <select name="decision" required>
                  <option value="VALID_EVENT">VALID_EVENT (Xác nhận vi phạm)</option>
                  <option value="FALSE_POSITIVE">FALSE_POSITIVE (Báo nhầm)</option>
                  <option value="WARNING">WARNING (Cảnh cáo)</option>
                  <option value="INVALIDATE_ATTEMPT">INVALIDATE_ATTEMPT (Hủy kết quả lượt thi)</option>
                </select>
              </div>
              <div class="form-group">
                <label>Sự kiện liên quan (tùy chọn)</label>
                <select name="related_event_id">
                  <option value="0">Toàn bộ lượt thi</option>
                  <?php foreach ($evRows as $ev): ?>
                    <option value="<?= (int)$ev['id'] ?>">#<?= (int)$ev['id'] ?> · <?= e($ev['event_code']) ?> (<?= fmt_dt($ev['server_received_at']) ?>)</option>
                  <?php endforeach; ?>
                </select>
              </div>
              <div class="form-group"><label>Lý do *</label><textarea name="reason" rows="3" required></textarea></div>
              <button type="submit" class="btn btn-primary">Lưu quyết định</button>
            </form>
          </div>

          <div class="card">
            <h2 class="card-title">Lịch sử duyệt (<?= count($revRows) ?>)</h2>
            <?php if (!$revRows): ?><p style="color:var(--gray-500)">Chưa có đánh giá nào.</p><?php endif; ?>
            <?php foreach ($revRows as $rv): ?>
              <div style="border-bottom:1px solid var(--gray-200);padding:8px 0">
                <div><?= status_badge($rv['decision']) ?> · <strong><?= e($rv['reviewer_name']) ?></strong> <small style="color:var(--gray-500)"><?= fmt_dt($rv['reviewed_at']) ?></small></div>
                <div style="margin-top:4px"><?= e($rv['reason']) ?></div>
              </div>
            <?php endforeach; ?>
          </div>
        </div>

        <div class="card">
          <h2 class="card-title">Sự kiện giám sát trong lượt thi (<?= count($evRows) ?>)</h2>
          <div class="table-wrap">
            <table>
              <thead><tr><th>ID</th><th>Thời gian</th><th>Sự kiện</th><th>Mức độ</th></tr></thead>
              <tbody>
                <?php if (!$evRows): ?><tr><td colspan="4" style="text-align:center;color:var(--gray-500)">Không có sự kiện nào.</td></tr><?php endif; ?>
                <?php foreach ($evRows as $ev): ?>
                  <tr>
                    <td>#<?= (int)$ev['id'] ?></td>
                    <td><?= fmt_dt($ev['server_received_at']) ?></td>
                    <td><strong><?= e($ev['event_code']) ?></strong></td>
                    <td><?= status_badge($ev['severity']) ?></td>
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

    // List monitored attempts
    [$page, $size, $offset] = pagination_params(20);
    $where = $user['role'] === 'TEACHER' ? 'e.created_by = ?' : '1=1';
    $params = $user['role'] === 'TEACHER' ? [$user['id']] : [];

    $cnt = $pdo->prepare(
        "SELECT COUNT(DISTINCT ea.id) FROM exam_attempts ea
         JOIN exams e ON e.id = ea.exam_id
         JOIN proctoring_events pe ON pe.attempt_id = ea.id
         WHERE {$where}"
    );
    $cnt->execute($params);
    $total = (int)$cnt->fetchColumn();

    $stmt = $pdo->prepare(
        "SELECT ea.id, ea.attempt_no, ea.status, ea.started_at, e.title AS exam_title, u.user_code, u.full_name AS student_name,
                COUNT(pe.id) AS event_count,
                (SELECT COUNT(*) FROM violation_reviews vr WHERE vr.attempt_id = ea.id) AS review_count
         FROM exam_attempts ea
         JOIN exams e ON e.id = ea.exam_id
         JOIN users u ON u.id = ea.student_id
         JOIN proctoring_events pe ON pe.attempt_id = ea.id
         WHERE {$where}
         GROUP BY ea.id
         ORDER BY ea.started_at DESC LIMIT {$size} OFFSET {$offset}"
    );
    $stmt->execute($params);
    $rows = $stmt->fetchAll();

    render_header('Duyệt vi phạm', $user, '/proctoring/reviews');
    ?>
    <div class="page-head">
      <div><h1>Duyệt vi phạm giám sát</h1><div class="page-head-sub">Tổng cộng <?= $total ?> lượt thi có sự kiện giám sát</div></div>
    </div>
    <div class="table-wrap">
      <table>
        <thead><tr><th>Lượt thi</th><th>Đề thi</th><th>Sinh viên</th><th>Số sự kiện</th><th>Đã duyệt</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
        <tbody>
          <?php if (!$rows): ?><tr><td colspan="7" style="text-align:center;color:var(--gray-500)">Chưa có lượt thi nào cần duyệt.</td></tr><?php endif; ?>
          <?php foreach ($rows as $r): ?>
            <tr>
              <td>#<?= (int)$r['id'] ?> (Lần <?= (int)$r['attempt_no'] ?>)</td>
              <td><strong><?= e($r['exam_title']) ?></strong></td>
              <td><?= e($r['student_name']) ?> (<?= e($r['user_code'] ?: '—') ?>)</td>
              <td><?= (int)$r['event_count'] ?></td>
              <td><?= (int)$r['review_count'] ?></td>
              <td><?= status_badge($r['status']) ?></td>
              <td><a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '/detail?attempt=' . $r['id'])) ?>">Xem &amp; Duyệt</a></td>
            </tr>
          <?php endforeach; ?>
        </tbody>
      </table>
    </div>
    <?php render_pagination($page, $size, $total, $base); ?>
    <?php
    render_footer();
}
