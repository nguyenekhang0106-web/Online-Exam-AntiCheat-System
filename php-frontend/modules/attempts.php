<?php
declare(strict_types=1);

function handle_attempts(string $rolePrefix, string $method): void
{
    $user = require_auth(['STUDENT', 'TEACHER', 'ADMIN']);
    if (strtolower($user['role']) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $base = $rolePrefix . '/attempts';
    $action = (string)($_REQUEST['action'] ?? 'history');

    if ($method === 'POST') {
        verify_csrf();
        if ($user['role'] !== 'STUDENT') {
            abort_http(403, 'Chỉ sinh viên được phép thực hiện thao tác làm bài.');
        }

        if ($action === 'start') {
            $examId = (int)($_POST['exam'] ?? 0);
            $adm = check_exam_admission($pdo, $examId, $user['id']);
            if (!$adm['allowed']) {
                flash_set('error', $adm['reason']);
                redirect('student/schedule');
            }

            // Nếu đang có lượt IN_PROGRESS thì tiếp tục lượt đó
            $inProg = $pdo->prepare("SELECT id FROM exam_attempts WHERE exam_id = ? AND student_id = ? AND status = 'IN_PROGRESS' LIMIT 1");
            $inProg->execute([$examId, $user['id']]);
            $existingId = (int)$inProg->fetchColumn();
            if ($existingId > 0) {
                redirect('student/attempts?action=take&id=' . $existingId);
            }

            $exam = $adm['exam'];
            $pdo->beginTransaction();
            try {
                $maxNo = (int)$pdo->query("SELECT COALESCE(MAX(attempt_no), 0) FROM exam_attempts WHERE exam_id = {$examId} AND student_id = {$user['id']}")->fetchColumn();
                $now = now_utc();
                $deadlineTs = min(
                    time() + ((int)$exam['duration_minutes'] * 60),
                    (new DateTimeImmutable($adm['closes_at'], new DateTimeZone('UTC')))->getTimestamp()
                );
                if ($deadlineTs <= time()) {
                    $deadlineTs = time() + 60;
                }
                $deadline = gmdate('Y-m-d H:i:s.000', $deadlineTs);

                $pdo->prepare(
                    "INSERT INTO exam_attempts (exam_id, student_id, attempt_no, started_at, deadline_at, status)
                     VALUES (?, ?, ?, ?, ?, 'IN_PROGRESS')"
                )->execute([$examId, $user['id'], $maxNo + 1, $now, $deadline]);
                $attemptId = (int)$pdo->lastInsertId();

                // Snapshot questions
                $eqStmt = $pdo->prepare('SELECT id, question_version_id, points, fixed_order FROM exam_questions WHERE exam_id = ? ORDER BY fixed_order ASC');
                $eqStmt->execute([$examId]);
                $eqs = $eqStmt->fetchAll();

                if ($exam['selection_mode'] === 'RANDOM_PER_ATTEMPT' && $exam['question_count']) {
                    shuffle($eqs);
                    $eqs = array_slice($eqs, 0, (int)$exam['question_count']);
                } elseif ($exam['shuffle_questions']) {
                    shuffle($eqs);
                }

                $aqIns = $pdo->prepare('INSERT INTO attempt_questions (attempt_id, exam_question_id, display_order, points_snapshot) VALUES (?, ?, ?, ?)');
                $aoIns = $pdo->prepare('INSERT INTO attempt_option_orders (attempt_question_id, option_id, display_order) VALUES (?, ?, ?)');

                foreach ($eqs as $idx => $eq) {
                    $aqIns->execute([$attemptId, (int)$eq['id'], $idx + 1, $eq['points']]);
                    $aqId = (int)$pdo->lastInsertId();

                    $optStmt = $pdo->prepare('SELECT id FROM question_version_options WHERE question_version_id = ? ORDER BY display_order ASC');
                    $optStmt->execute([(int)$eq['question_version_id']]);
                    $optIds = array_column($optStmt->fetchAll(), 'id');
                    if ($exam['shuffle_options']) {
                        shuffle($optIds);
                    }
                    foreach ($optIds as $oIdx => $oid) {
                        $aoIns->execute([$aqId, (int)$oid, $oIdx + 1]);
                    }
                }

                // Attempt session
                $sessTok = hash('sha256', bin2hex(random_bytes(32)));
                $pdo->prepare(
                    'INSERT INTO attempt_sessions (attempt_id, session_token_hash, ip_address, user_agent, opened_at, last_seen_at)
                     VALUES (?, ?, ?, ?, ?, ?)'
                )->execute([
                    $attemptId,
                    $sessTok,
                    substr((string)($_SERVER['REMOTE_ADDR'] ?? ''), 0, 45),
                    substr((string)($_SERVER['HTTP_USER_AGENT'] ?? ''), 0, 512),
                    $now,
                    $now,
                ]);

                $pdo->commit();
                redirect('student/attempts?action=take&id=' . $attemptId);
            } catch (Throwable) {
                $pdo->rollBack();
                flash_set('error', 'Không thể khởi tạo lượt thi.');
                redirect('student/schedule');
            }
        }

        if ($action === 'save') {
            $attemptId = (int)($_POST['id'] ?? 0);
            $aqId = (int)($_POST['question'] ?? 0);
            $optIds = array_values(array_unique(array_filter(array_map('intval', (array)($_POST['option'] ?? [])), fn($v) => $v > 0)));

            $att = fetch_student_attempt($pdo, $attemptId, $user['id']);
            if ($att['status'] !== 'IN_PROGRESS') {
                json_response(['ok' => false, 'forcedSubmitted' => $att['status'] === 'FORCED_SUBMITTED'], 409);
            }

            $now = now_utc();
            $pdo->beginTransaction();
            try {
                $ansStmt = $pdo->prepare('SELECT id FROM attempt_answers WHERE attempt_question_id = ?');
                $ansStmt->execute([$aqId]);
                $ansId = (int)$ansStmt->fetchColumn();
                if ($ansId <= 0) {
                    $pdo->prepare('INSERT INTO attempt_answers (attempt_question_id, last_saved_at) VALUES (?, ?)')
                        ->execute([$aqId, $now]);
                    $ansId = (int)$pdo->lastInsertId();
                } else {
                    $pdo->prepare('UPDATE attempt_answers SET last_saved_at = ? WHERE id = ?')->execute([$now, $ansId]);
                    $pdo->prepare('DELETE FROM attempt_answer_choices WHERE answer_id = ?')->execute([$ansId]);
                }

                $chIns = $pdo->prepare('INSERT INTO attempt_answer_choices (answer_id, option_id, selected_at) VALUES (?, ?, ?)');
                foreach ($optIds as $oid) {
                    $chIns->execute([$ansId, $oid, $now]);
                }
                $pdo->prepare('UPDATE exam_attempts SET last_saved_at = ? WHERE id = ?')->execute([$now, $attemptId]);
                $pdo->commit();
                json_response(['ok' => true]);
            } catch (Throwable) {
                $pdo->rollBack();
                json_response(['ok' => false], 500);
            }
        }

        if ($action === 'submit' || $action === 'timeout') {
            $attemptId = (int)($_POST['id'] ?? 0);
            $att = fetch_student_attempt($pdo, $attemptId, $user['id']);
            if ($att['status'] === 'IN_PROGRESS') {
                grade_and_submit_attempt($pdo, $attemptId, $action === 'timeout' ? 'AUTO_SUBMITTED' : 'SUBMITTED', $action === 'timeout' ? 'TIMEOUT' : 'MANUAL_SUBMIT');
            }
            redirect('student/attempts?action=confirm&id=' . $attemptId);
        }
    }

    // GET actions
    if ($action === 'start') {
        if ($user['role'] !== 'STUDENT') abort_http(403, 'Chỉ sinh viên được vào thi.');
        $examId = (int)($_GET['exam'] ?? 0);
        $adm = check_exam_admission($pdo, $examId, $user['id']);
        if (!$adm['allowed']) {
            flash_set('error', $adm['reason']);
            redirect('student/schedule');
        }
        $exam = $adm['exam'];
        $pol = $exam['policy_snapshot_json'] ? (json_decode($exam['policy_snapshot_json'], true) ?: []) : [];

        render_header('Chuẩn bị vào thi', $user, '/attempts');
        ?>
        <div class="page-head">
          <h1><?= e($exam['title']) ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url('student/schedule')) ?>">Quay lại lịch thi</a>
        </div>
        <div class="card" style="max-width:720px">
          <table>
            <tbody>
              <tr><th style="width:200px">Thời lượng</th><td><?= (int)$exam['duration_minutes'] ?> phút</td></tr>
              <tr><th>Số lượt đã dùng</th><td><?= (int)$adm['used_attempts'] ?> / <?= (int)$adm['limit'] ?></td></tr>
              <tr><th>Điểm đạt</th><td><?= e((string)$exam['pass_percentage']) ?>%</td></tr>
              <tr><th>Hạn đóng đề</th><td><?= fmt_dt($adm['closes_at']) ?></td></tr>
              <?php if ($exam['instructions']): ?>
                <tr><th>Hướng dẫn</th><td><?= nl2br(e($exam['instructions'])) ?></td></tr>
              <?php endif; ?>
            </tbody>
          </table>

          <?php if ($pol): ?>
            <div class="alert alert-info" style="margin-top:14px">
              <strong>Quy định giám sát:</strong>
              <?= !empty($pol['require_fullscreen']) ? 'Bắt buộc toàn màn hình. ' : '' ?>
              <?= !empty($pol['warn_on_focus_loss']) ? 'Theo dõi chuyển tab/cửa sổ. ' : '' ?>
              <?= !empty($pol['detect_paste']) ? 'Chặn copy/paste. ' : '' ?>
              Giới hạn chuyển tab: <?= (int)($pol['max_tab_switches'] ?? 3) ?> lần.
            </div>
          <?php endif; ?>

          <form method="post" action="<?= e(base_url('student/attempts')) ?>" style="margin-top:14px">
            <?= csrf_field() ?>
            <input type="hidden" name="action" value="start">
            <input type="hidden" name="exam" value="<?= $examId ?>">
            <button type="submit" class="btn btn-primary">Bắt đầu làm bài</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($action === 'take') {
        if ($user['role'] !== 'STUDENT') abort_http(403, 'Chỉ sinh viên được làm bài.');
        $attemptId = (int)($_GET['id'] ?? 0);
        $att = fetch_student_attempt($pdo, $attemptId, $user['id']);
        if ($att['status'] !== 'IN_PROGRESS') {
            redirect('student/attempts?action=confirm&id=' . $attemptId);
        }

        $examStmt = $pdo->prepare('SELECT * FROM exams WHERE id = ?');
        $examStmt->execute([(int)$att['exam_id']]);
        $exam = $examStmt->fetch();
        $pol = $exam['policy_snapshot_json'] ? (json_decode($exam['policy_snapshot_json'], true) ?: []) : [];

        $deadlineTs = (new DateTimeImmutable($att['deadline_at'], new DateTimeZone('UTC')))->getTimestamp();
        $remainingSec = max(0, $deadlineTs - time());
        if ($remainingSec <= 0) {
            grade_and_submit_attempt($pdo, $attemptId, 'AUTO_SUBMITTED', 'TIMEOUT');
            redirect('student/attempts?action=confirm&id=' . $attemptId);
        }

        $qStmt = $pdo->prepare(
            "SELECT aq.id AS aq_id, aq.display_order, aq.points_snapshot, qv.content, q.question_type
             FROM attempt_questions aq
             JOIN exam_questions eq ON eq.id = aq.exam_question_id
             JOIN question_versions qv ON qv.id = eq.question_version_id
             JOIN questions q ON q.id = qv.question_id
             WHERE aq.attempt_id = ? ORDER BY aq.display_order ASC"
        );
        $qStmt->execute([$attemptId]);
        $questions = $qStmt->fetchAll();

        $optStmt = $pdo->prepare(
            "SELECT aoo.attempt_question_id, qvo.id AS option_id, qvo.option_content
             FROM attempt_option_orders aoo
             JOIN question_version_options qvo ON qvo.id = aoo.option_id
             JOIN attempt_questions aq ON aq.id = aoo.attempt_question_id
             WHERE aq.attempt_id = ?
             ORDER BY aoo.attempt_question_id, aoo.display_order ASC"
        );
        $optStmt->execute([$attemptId]);
        $optionsByAq = [];
        foreach ($optStmt->fetchAll() as $op) {
            $optionsByAq[(int)$op['attempt_question_id']][] = $op;
        }

        $selStmt = $pdo->prepare(
            "SELECT aa.attempt_question_id, aac.option_id
             FROM attempt_answers aa
             JOIN attempt_answer_choices aac ON aac.answer_id = aa.id
             JOIN attempt_questions aq ON aq.id = aa.attempt_question_id
             WHERE aq.attempt_id = ?"
        );
        $selStmt->execute([$attemptId]);
        $selectedByAq = [];
        foreach ($selStmt->fetchAll() as $sel) {
            $selectedByAq[(int)$sel['attempt_question_id']][] = (int)$sel['option_id'];
        }

        render_header('Làm bài thi: ' . $exam['title'], $user, '/attempts');
        ?>
        <div id="examTakeRoot"
             data-attempt-id="<?= $attemptId ?>"
             data-remaining-seconds="<?= $remainingSec ?>"
             data-base-url="<?= e(rtrim(base_url(''), '/')) ?>"
             data-require-fullscreen="<?= !empty($pol['require_fullscreen']) ? '1' : '0' ?>"
             data-monitor-focus="<?= !empty($pol['warn_on_focus_loss']) ? '1' : '0' ?>"
             data-block-copy-paste="<?= !empty($pol['detect_paste']) ? '1' : '0' ?>">

          <div class="page-head">
            <div>
              <h1><?= e($exam['title']) ?></h1>
              <div class="page-head-sub">Lượt thi #<?= (int)$att['attempt_no'] ?> · <?= count($questions) ?> câu hỏi</div>
            </div>
            <?php if (!empty($pol['require_fullscreen'])): ?>
              <button type="button" id="enterFullscreenBtn" class="btn btn-dark">Bật toàn màn hình</button>
            <?php endif; ?>
          </div>

          <div class="exam-take-layout">
            <div>
              <?php foreach ($questions as $q):
                  $aqId = (int)$q['aq_id'];
                  $opts = $optionsByAq[$aqId] ?? [];
                  $chosen = $selectedByAq[$aqId] ?? [];
                  $inputType = $q['question_type'] === 'MULTIPLE_CHOICE' ? 'checkbox' : 'radio';
              ?>
                <div class="question-card" id="q-<?= $aqId ?>" data-question-id="<?= $aqId ?>">
                  <div class="question-header">
                    <strong>Câu <?= (int)$q['display_order'] ?></strong>
                    <span class="badge badge-outline"><?= e((string)$q['points_snapshot']) ?> điểm</span>
                  </div>
                  <p style="font-size:14.5px;margin:0 0 12px"><?= nl2br(e($q['content'])) ?></p>
                  <?php foreach ($opts as $op): $oid = (int)$op['option_id']; ?>
                    <label class="option-item">
                      <input type="<?= $inputType ?>" name="opt_<?= $aqId ?>[]" value="<?= $oid ?>" <?= in_array($oid, $chosen, true) ? 'checked' : '' ?>>
                      <span><?= e($op['option_content']) ?></span>
                    </label>
                  <?php endforeach; ?>
                </div>
              <?php endforeach; ?>
            </div>

            <div class="exam-sidebar-sticky">
              <div class="timer-box">
                <div style="font-size:11px;text-transform:uppercase;color:#94a3b8">Thời gian còn lại</div>
                <div class="timer-digits" id="examTimerDigits">--:--:--</div>
              </div>

              <div class="card">
                <div class="card-title">Danh sách câu hỏi</div>
                <div class="palette-grid" style="margin-bottom:14px">
                  <?php foreach ($questions as $q):
                      $aqId = (int)$q['aq_id'];
                      $isAns = !empty($selectedByAq[$aqId]);
                  ?>
                    <a class="palette-btn <?= $isAns ? 'answered' : '' ?>" data-question-id="<?= $aqId ?>" href="#q-<?= $aqId ?>"><?= (int)$q['display_order'] ?></a>
                  <?php endforeach; ?>
                </div>

                <form method="post" action="<?= e(base_url('student/attempts')) ?>">
                  <?= csrf_field() ?>
                  <input type="hidden" name="action" value="submit">
                  <input type="hidden" name="id" value="<?= $attemptId ?>">
                  <button type="submit" class="btn btn-primary btn-block" data-confirm="Bạn chắc chắn muốn nộp bài?">Nộp bài</button>
                </form>
                <form id="timeoutSubmitForm" method="post" action="<?= e(base_url('student/attempts')) ?>" style="display:none">
                  <?= csrf_field() ?>
                  <input type="hidden" name="action" value="timeout">
                  <input type="hidden" name="id" value="<?= $attemptId ?>">
                </form>
              </div>
            </div>
          </div>
        </div>
        <script src="<?= e(base_url('assets/js/proctoring.js')) ?>"></script>
        <?php
        render_footer();
        return;
    }

    if ($action === 'confirm') {
        $attemptId = (int)($_GET['id'] ?? 0);
        $stmt = $pdo->prepare(
            "SELECT ea.*, e.title, e.result_release_mode, e.pass_percentage, u.full_name AS student_name
             FROM exam_attempts ea
             JOIN exams e ON e.id = ea.exam_id
             JOIN users u ON u.id = ea.student_id
             WHERE ea.id = ?"
        );
        $stmt->execute([$attemptId]);
        $att = $stmt->fetch();
        if (!$att) abort_http(404, 'Không tìm thấy lượt thi.');
        if ($user['role'] === 'STUDENT' && (int)$att['student_id'] !== $user['id']) {
            abort_http(403, 'Bạn không có quyền xem lượt thi này.');
        }

        render_header('Kết quả lượt thi', $user, '/attempts');
        ?>
        <div class="page-head">
          <h1>Kết quả lượt thi #<?= $attemptId ?></h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <div class="card" style="max-width:680px">
          <table>
            <tbody>
              <tr><th style="width:200px">Đề thi</th><td><strong><?= e($att['title']) ?></strong></td></tr>
              <tr><th>Sinh viên</th><td><?= e($att['student_name']) ?></td></tr>
              <tr><th>Lần thi</th><td>Lượt #<?= (int)$att['attempt_no'] ?></td></tr>
              <tr><th>Trạng thái</th><td><?= status_badge($att['status']) ?></td></tr>
              <tr><th>Bắt đầu</th><td><?= fmt_dt($att['started_at']) ?></td></tr>
              <tr><th>Nộp bài</th><td><?= fmt_dt($att['submitted_at']) ?></td></tr>
              <?php if ($user['role'] !== 'STUDENT' || $att['result_release_mode'] === 'IMMEDIATE' || $att['status'] === 'FORCED_SUBMITTED'): ?>
                <?php if ($att['status'] === 'FORCED_SUBMITTED'): ?>
                  <tr><th>Điểm gốc / Điểm trừ</th><td><?= e((string)$att['raw_score']) ?> / -<?= e((string)$att['penalty_score']) ?></td></tr>
                <?php endif; ?>
                <tr><th>Điểm số</th><td><strong><?= e((string)$att['total_score']) ?> / <?= e((string)$att['max_score']) ?></strong> (<?= e((string)$att['percentage']) ?>%)</td></tr>
                <tr><th>Kết quả</th><td><?= $att['passed'] ? '<span class="badge badge-blue">ĐẠT</span>' : '<span class="badge badge-danger">CHƯA ĐẠT</span>' ?></td></tr>
              <?php else: ?>
                <tr><th>Điểm số</th><td>Chờ công bố kết quả (<?= e($att['result_release_mode']) ?>)</td></tr>
              <?php endif; ?>
            </tbody>
          </table>
        </div>
        <?php
        render_footer();
        return;
    }

    // History list
    [$page, $size, $offset] = pagination_params(20);
    $where = ['1=1'];
    $params = [];
    if ($user['role'] === 'STUDENT') {
        $where[] = 'ea.student_id = ?';
        $params[] = $user['id'];
    } elseif ($user['role'] === 'TEACHER') {
        $where[] = 'e.created_by = ?';
        $params[] = $user['id'];
    }
    $whereSql = implode(' AND ', $where);

    $cnt = $pdo->prepare("SELECT COUNT(*) FROM exam_attempts ea JOIN exams e ON e.id = ea.exam_id WHERE {$whereSql}");
    $cnt->execute($params);
    $total = (int)$cnt->fetchColumn();

    $stmt = $pdo->prepare(
        "SELECT ea.*, e.title, u.user_code, u.full_name AS student_name
         FROM exam_attempts ea
         JOIN exams e ON e.id = ea.exam_id
         JOIN users u ON u.id = ea.student_id
         WHERE {$whereSql}
         ORDER BY ea.started_at DESC LIMIT {$size} OFFSET {$offset}"
    );
    $stmt->execute($params);
    $rows = $stmt->fetchAll();

    render_header('Lượt thi & Kết quả', $user, '/attempts');
    ?>
    <div class="page-head">
      <div><h1>Lượt thi &amp; Kết quả</h1><div class="page-head-sub">Tổng cộng <?= $total ?> lượt thi</div></div>
    </div>
    <div class="table-wrap">
      <table>
        <thead><tr><th>ID</th><th>Đề thi</th><th>Sinh viên</th><th>Lượt</th><th>Bắt đầu</th><th>Điểm</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
        <tbody>
          <?php if (!$rows): ?><tr><td colspan="8" style="text-align:center;color:var(--gray-500)">Chưa có lượt thi nào.</td></tr><?php endif; ?>
          <?php foreach ($rows as $r): ?>
            <tr>
              <td>#<?= (int)$r['id'] ?></td>
              <td><strong><?= e($r['title']) ?></strong></td>
              <td><?= e($r['student_name']) ?> (<?= e($r['user_code'] ?: '—') ?>)</td>
              <td>#<?= (int)$r['attempt_no'] ?></td>
              <td><?= fmt_dt($r['started_at']) ?></td>
              <td><?= $r['total_score'] !== null ? e($r['total_score'] . '/' . $r['max_score']) : '—' ?></td>
              <td><?= status_badge($r['status']) ?></td>
              <td>
                <?php if ($user['role'] === 'STUDENT' && $r['status'] === 'IN_PROGRESS'): ?>
                  <a class="btn btn-primary btn-sm" href="<?= e(base_url('student/attempts?action=take&id=' . $r['id'])) ?>">Tiếp tục</a>
                <?php else: ?>
                  <a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '?action=confirm&id=' . $r['id'])) ?>">Xem kết quả</a>
                <?php endif; ?>
              </td>
            </tr>
          <?php endforeach; ?>
        </tbody>
      </table>
    </div>
    <?php render_pagination($page, $size, $total, $base); ?>
    <?php
    render_footer();
}

function fetch_student_attempt(PDO $pdo, int $attemptId, int $studentId): array
{
    $st = $pdo->prepare('SELECT * FROM exam_attempts WHERE id = ? AND student_id = ?');
    $st->execute([$attemptId, $studentId]);
    $att = $st->fetch();
    if (!$att) abort_http(404, 'Không tìm thấy lượt thi.');
    return $att;
}

function check_exam_admission(PDO $pdo, int $examId, int $studentId): array
{
    $st = $pdo->prepare("SELECT * FROM exams WHERE id = ? AND status = 'PUBLISHED'");
    $st->execute([$examId]);
    $exam = $st->fetch();
    if (!$exam) {
        return ['allowed' => false, 'reason' => 'Đề thi không tồn tại hoặc chưa xuất bản.'];
    }

    $now = now_utc();
    $winSql = "
        SELECT opens_at, closes_at, max_attempts_override FROM (
            SELECT opens_at, closes_at, max_attempts_override FROM exam_public_assignments WHERE exam_id = ?
            UNION ALL
            SELECT eca.opens_at, eca.closes_at, eca.max_attempts_override FROM exam_class_assignments eca
            JOIN class_students cs ON cs.class_id = eca.class_id AND cs.student_id = ? AND cs.status = 'ACTIVE'
            WHERE eca.exam_id = ?
            UNION ALL
            SELECT eca.opens_at, eca.closes_at, eca.max_attempts_override FROM exam_course_assignments eca
            JOIN course_enrollments ce ON ce.offering_id = eca.offering_id AND ce.student_id = ? AND ce.status = 'ENROLLED'
            WHERE eca.exam_id = ?
            UNION ALL
            SELECT opens_at, closes_at, max_attempts_override FROM exam_student_assignments WHERE exam_id = ? AND student_id = ?
        ) t
        WHERE ? BETWEEN opens_at AND closes_at
        ORDER BY closes_at DESC LIMIT 1
    ";
    $wSt = $pdo->prepare($winSql);
    $wSt->execute([$examId, $studentId, $examId, $studentId, $examId, $examId, $studentId, $now]);
    $win = $wSt->fetch();
    if (!$win) {
        return ['allowed' => false, 'reason' => 'Hiện không nằm trong thời gian mở đề của bạn.'];
    }

    $used = (int)$pdo->query("SELECT COUNT(*) FROM exam_attempts WHERE exam_id = {$examId} AND student_id = {$studentId}")->fetchColumn();
    $inProg = (int)$pdo->query("SELECT COUNT(*) FROM exam_attempts WHERE exam_id = {$examId} AND student_id = {$studentId} AND status = 'IN_PROGRESS'")->fetchColumn();
    $limit = (int)($win['max_attempts_override'] ?: $exam['max_attempts']);

    if ($inProg === 0 && $used >= $limit) {
        return ['allowed' => false, 'reason' => 'Bạn đã hết lượt làm bài cho đề thi này.'];
    }

    return [
        'allowed' => true,
        'exam' => $exam,
        'closes_at' => $win['closes_at'],
        'used_attempts' => $used,
        'limit' => $limit,
    ];
}

function grade_and_submit_attempt(PDO $pdo, int $attemptId, string $targetStatus, string $reason, float $penalty = 0.0, ?int $triggerWarningId = null): void
{
    $pdo->beginTransaction();
    try {
        $attStmt = $pdo->prepare(
            "SELECT ea.*, e.pass_percentage, e.grading_policy
             FROM exam_attempts ea JOIN exams e ON e.id = ea.exam_id
             WHERE ea.id = ? FOR UPDATE"
        );
        $attStmt->execute([$attemptId]);
        $att = $attStmt->fetch();
        if (!$att || $att['status'] !== 'IN_PROGRESS') {
            $pdo->rollBack();
            return;
        }

        $aqStmt = $pdo->prepare(
            "SELECT aq.id AS aq_id, aq.points_snapshot, eq.question_version_id
             FROM attempt_questions aq
             JOIN exam_questions eq ON eq.id = aq.exam_question_id
             WHERE aq.attempt_id = ?"
        );
        $aqStmt->execute([$attemptId]);
        $aqs = $aqStmt->fetchAll();

        $rawScore = 0.0;
        $maxScore = 0.0;
        $now = now_utc();

        foreach ($aqs as $aq) {
            $aqId = (int)$aq['aq_id'];
            $pts = (float)$aq['points_snapshot'];
            $maxScore += $pts;

            $corrStmt = $pdo->prepare('SELECT id FROM question_version_options WHERE question_version_id = ? AND is_correct = 1');
            $corrStmt->execute([(int)$aq['question_version_id']]);
            $correctIds = array_map('intval', array_column($corrStmt->fetchAll(), 'id'));
            sort($correctIds);

            $ansStmt = $pdo->prepare('SELECT id FROM attempt_answers WHERE attempt_question_id = ?');
            $ansStmt->execute([$aqId]);
            $ansId = (int)$ansStmt->fetchColumn();

            $chosenIds = [];
            if ($ansId > 0) {
                $chStmt = $pdo->prepare('SELECT option_id FROM attempt_answer_choices WHERE answer_id = ?');
                $chStmt->execute([$ansId]);
                $chosenIds = array_map('intval', array_column($chStmt->fetchAll(), 'option_id'));
                sort($chosenIds);
            }

            $isCorrect = $correctIds && ($chosenIds === $correctIds);
            $awarded = $isCorrect ? $pts : 0.0;
            $rawScore += $awarded;

            if ($ansId > 0) {
                $pdo->prepare('UPDATE attempt_answers SET graded_at = ?, awarded_points = ?, is_correct = ? WHERE id = ?')
                    ->execute([$now, number_format($awarded, 2, '.', ''), $isCorrect ? 1 : 0, $ansId]);
            }
        }

        $effectivePenalty = $targetStatus === 'FORCED_SUBMITTED' ? min($maxScore, max(0.0, $penalty)) : 0.0;
        $totalScore = max(0.0, $rawScore - $effectivePenalty);
        $pct = $maxScore > 0 ? round(($totalScore / $maxScore) * 100.0, 2) : 0.0;
        $passed = $pct >= (float)$att['pass_percentage'] ? 1 : 0;

        if ($targetStatus === 'FORCED_SUBMITTED') {
            $pdo->prepare(
                "UPDATE exam_attempts
                 SET status = 'FORCED_SUBMITTED', submit_reason = ?, submitted_at = ?, graded_at = ?,
                     raw_score = ?, penalty_score = ?, trigger_warning_id = ?,
                     total_score = ?, max_score = ?, percentage = ?, passed = ?
                 WHERE id = ?"
            )->execute([
                $reason, $now, $now,
                number_format($rawScore, 2, '.', ''), number_format($effectivePenalty, 2, '.', ''), $triggerWarningId,
                number_format($totalScore, 2, '.', ''), number_format($maxScore, 2, '.', ''),
                number_format($pct, 2, '.', ''), $passed, $attemptId,
            ]);
        } else {
            $pdo->prepare(
                "UPDATE exam_attempts
                 SET status = ?, submit_reason = ?, submitted_at = ?, graded_at = ?,
                     total_score = ?, max_score = ?, percentage = ?, passed = ?
                 WHERE id = ?"
            )->execute([
                $targetStatus, $reason, $now, $now,
                number_format($totalScore, 2, '.', ''), number_format($maxScore, 2, '.', ''),
                number_format($pct, 2, '.', ''), $passed, $attemptId,
            ]);
        }

        $pdo->prepare('UPDATE attempt_sessions SET closed_at = ?, close_reason = ? WHERE attempt_id = ? AND closed_at IS NULL')
            ->execute([$now, $reason, $attemptId]);

        $pdo->commit();
    } catch (Throwable) {
        if ($pdo->inTransaction()) $pdo->rollBack();
    }
}
