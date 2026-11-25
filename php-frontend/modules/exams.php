<?php
declare(strict_types=1);

function handle_exams(string $rolePrefix, string $method): void
{
    $user = require_auth(['ADMIN', 'TEACHER']);
    if (strtolower($user['role']) !== $rolePrefix) {
        abort_http(403, 'Không đúng vùng quyền.');
    }
    $pdo = get_db();
    $isAdmin = $user['role'] === 'ADMIN';
    $base = $rolePrefix . '/exams';
    $action = (string)($_REQUEST['action'] ?? 'list');

    if ($method === 'POST') {
        verify_csrf();
        $id = (int)($_POST['id'] ?? 0);

        if ($action === 'create') {
            $subjectId = (int)($_POST['subject_id'] ?? 0);
            $title = trim((string)($_POST['title'] ?? ''));
            $duration = max(1, (int)($_POST['duration_minutes'] ?? 30));
            $maxAttempts = max(1, (int)($_POST['max_attempts'] ?? 1));
            $passPct = max(0, min(100, (float)($_POST['pass_percentage'] ?? 50)));
            $shuffleQ = isset($_POST['shuffle_questions']) ? 1 : 0;
            $shuffleO = isset($_POST['shuffle_options']) ? 1 : 0;
            $selMode = ($_POST['selection_mode'] ?? 'FIXED') === 'RANDOM_PER_ATTEMPT' ? 'RANDOM_PER_ATTEMPT' : 'FIXED';
            $qCount = $selMode === 'RANDOM_PER_ATTEMPT' ? max(1, (int)($_POST['question_count'] ?? 1)) : null;
            $grading = in_array($_POST['grading_policy'] ?? '', ['ALL_OR_NOTHING', 'PARTIAL_CREDIT'], true) ? $_POST['grading_policy'] : 'ALL_OR_NOTHING';
            $scorePol = in_array($_POST['attempt_score_policy'] ?? '', ['HIGHEST', 'LATEST', 'FIRST'], true) ? $_POST['attempt_score_policy'] : 'HIGHEST';
            $resRel = in_array($_POST['result_release_mode'] ?? '', ['IMMEDIATE', 'AFTER_CLOSE', 'MANUAL'], true) ? $_POST['result_release_mode'] : 'IMMEDIATE';
            $ansRel = in_array($_POST['answer_release_mode'] ?? '', ['NEVER', 'AFTER_CLOSE', 'MANUAL'], true) ? $_POST['answer_release_mode'] : 'NEVER';
            $instructions = trim((string)($_POST['instructions'] ?? ''));

            if ($subjectId <= 0 || $title === '') {
                flash_set('error', 'Vui lòng chọn môn học và nhập tiêu đề đề thi.');
                redirect($base . '?action=new');
            }

            $now = now_utc();
            $pdo->prepare(
                'INSERT INTO exams (subject_id, created_by, title, instructions, duration_minutes, max_attempts, pass_percentage,
                                    shuffle_questions, shuffle_options, grading_policy, attempt_score_policy,
                                    result_release_mode, answer_release_mode, selection_mode, question_count, status, created_at, updated_at)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
            )->execute([
                $subjectId, $user['id'], $title, $instructions ?: null, $duration, $maxAttempts,
                number_format($passPct, 2, '.', ''), $shuffleQ, $shuffleO, $grading, $scorePol,
                $resRel, $ansRel, $selMode, $qCount, 'DRAFT', $now, $now,
            ]);
            $newId = (int)$pdo->lastInsertId();
            write_audit($user['id'], 'EXAM_CREATE', 'EXAM', $newId);
            flash_set('success', 'Đã tạo đề thi nháp.');
            redirect($base . '?action=detail&id=' . $newId);
        }

        $exam = fetch_exam_for_manage($pdo, $id, $user, $isAdmin);

        if ($action === 'edit') {
            if ($exam['status'] !== 'DRAFT') {
                flash_set('error', 'Chỉ có thể sửa cấu hình khi đề ở trạng thái DRAFT.');
                redirect($base . '?action=detail&id=' . $id);
            }
            $title = trim((string)($_POST['title'] ?? ''));
            $duration = max(1, (int)($_POST['duration_minutes'] ?? 30));
            $maxAttempts = max(1, (int)($_POST['max_attempts'] ?? 1));
            $passPct = max(0, min(100, (float)($_POST['pass_percentage'] ?? 50)));
            $shuffleQ = isset($_POST['shuffle_questions']) ? 1 : 0;
            $shuffleO = isset($_POST['shuffle_options']) ? 1 : 0;
            $selMode = ($_POST['selection_mode'] ?? 'FIXED') === 'RANDOM_PER_ATTEMPT' ? 'RANDOM_PER_ATTEMPT' : 'FIXED';
            $qCount = $selMode === 'RANDOM_PER_ATTEMPT' ? max(1, (int)($_POST['question_count'] ?? 1)) : null;
            $instructions = trim((string)($_POST['instructions'] ?? ''));

            $pdo->prepare(
                'UPDATE exams SET title = ?, instructions = ?, duration_minutes = ?, max_attempts = ?, pass_percentage = ?,
                                  shuffle_questions = ?, shuffle_options = ?, selection_mode = ?, question_count = ?, updated_at = ?
                 WHERE id = ?'
            )->execute([
                $title, $instructions ?: null, $duration, $maxAttempts, number_format($passPct, 2, '.', ''),
                $shuffleQ, $shuffleO, $selMode, $qCount, now_utc(), $id,
            ]);
            flash_set('success', 'Đã cập nhật cấu hình đề thi.');
            redirect($base . '?action=detail&id=' . $id);
        }

        if (in_array($action, ['PUBLISHED', 'CLOSED', 'ARCHIVED'], true)) {
            if ($action === 'PUBLISHED') {
                $qCnt = (int)$pdo->query("SELECT COUNT(*) FROM exam_questions WHERE exam_id = {$id}")->fetchColumn();
                if ($qCnt < 1) {
                    flash_set('error', 'Đề thi phải có ít nhất 1 câu hỏi trước khi xuất bản.');
                    redirect($base . '?action=detail&id=' . $id);
                }
                if ($exam['selection_mode'] === 'RANDOM_PER_ATTEMPT' && $qCnt < (int)$exam['question_count']) {
                    flash_set('error', "Đề chọn ngẫu nhiên {$exam['question_count']} câu nhưng mới có {$qCnt} câu trong danh sách.");
                    redirect($base . '?action=detail&id=' . $id);
                }
                $pdo->prepare("UPDATE exams SET status = 'PUBLISHED', published_at = COALESCE(published_at, ?), updated_at = ? WHERE id = ?")
                    ->execute([now_utc(), now_utc(), $id]);
                flash_set('success', 'Đã xuất bản đề thi.');
            } else {
                $pdo->prepare('UPDATE exams SET status = ?, updated_at = ? WHERE id = ?')->execute([$action, now_utc(), $id]);
                flash_set('success', "Đã chuyển trạng thái đề thi sang {$action}.");
            }
            write_audit($user['id'], 'EXAM_' . $action, 'EXAM', $id);
            redirect($base . '?action=detail&id=' . $id);
        }

        if ($action === 'add_item') {
            if ($exam['status'] !== 'DRAFT') {
                flash_set('error', 'Chỉ thêm câu hỏi khi đề đang DRAFT.');
                redirect($base . '?action=detail&id=' . $id);
            }
            $qvId = (int)($_POST['question_version_id'] ?? 0);
            $points = max(0, (float)($_POST['points'] ?? 1));
            $maxOrd = (int)$pdo->query("SELECT COALESCE(MAX(fixed_order), 0) FROM exam_questions WHERE exam_id = {$id}")->fetchColumn();
            if ($qvId > 0) {
                try {
                    $pdo->prepare('INSERT INTO exam_questions (exam_id, question_version_id, points, fixed_order) VALUES (?, ?, ?, ?)')
                        ->execute([$id, $qvId, number_format($points, 2, '.', ''), $maxOrd + 1]);
                    flash_set('success', 'Đã thêm câu hỏi vào đề.');
                } catch (PDOException) {
                    flash_set('error', 'Câu hỏi này đã có trong đề.');
                }
            }
            redirect($base . '?action=detail&id=' . $id);
        }

        if ($action === 'remove_item') {
            if ($exam['status'] !== 'DRAFT') {
                flash_set('error', 'Chỉ xóa câu hỏi khi đề đang DRAFT.');
                redirect($base . '?action=detail&id=' . $id);
            }
            $itemId = (int)($_POST['item_id'] ?? 0);
            $pdo->prepare('DELETE FROM exam_questions WHERE id = ? AND exam_id = ?')->execute([$itemId, $id]);
            flash_set('success', 'Đã xóa câu hỏi khỏi đề.');
            redirect($base . '?action=detail&id=' . $id);
        }

        if ($action === 'customizePolicy') {
            $polName = trim((string)($_POST['policyName'] ?? 'Chính sách đề #' . $id));
            $reqFs = isset($_POST['requireFullscreen']) ? 1 : 0;
            $warnFocus = isset($_POST['focus']) ? 1 : 0;
            $detPaste = isset($_POST['paste']) ? 1 : 0;
            $reqCam = isset($_POST['camera']) ? 1 : 0;
            $maxTabs = max(0, (int)($_POST['maxTabs'] ?? 3));
            $maxFsExits = max(0, (int)($_POST['maxFullscreenExits'] ?? 2));
            $maxParallel = max(1, (int)($_POST['maxParallel'] ?? 1));
            $autoEnforce = isset($_POST['enforceThresholds']);
            $penaltyPts = max(0, (float)($_POST['penaltyPoints'] ?? 0));

            $pdo->beginTransaction();
            try {
                $pdo->prepare(
                    'INSERT INTO proctoring_policies (policy_name, require_fullscreen, warn_on_focus_loss, detect_paste,
                                                      max_tab_switches, max_fullscreen_exits, max_parallel_sessions, require_camera, created_by, created_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
                )->execute([$polName, $reqFs, $warnFocus, $detPaste, $maxTabs, $maxFsExits, $maxParallel, $reqCam, $user['id'], now_utc()]);
                $polId = (int)$pdo->lastInsertId();

                $snapshot = [
                    'policy_name' => $polName,
                    'require_fullscreen' => (bool)$reqFs,
                    'warn_on_focus_loss' => (bool)$warnFocus,
                    'detect_paste' => (bool)$detPaste,
                    'require_camera' => (bool)$reqCam,
                    'max_tab_switches' => $maxTabs,
                    'max_fullscreen_exits' => $maxFsExits,
                    'max_parallel_sessions' => $maxParallel,
                    'enforce_thresholds' => $autoEnforce,
                    'penalty_points' => $penaltyPts,
                ];
                $pdo->prepare('UPDATE exams SET policy_id = ?, policy_snapshot_json = ?, updated_at = ? WHERE id = ?')
                    ->execute([$polId, json_encode($snapshot, JSON_UNESCAPED_UNICODE), now_utc(), $id]);
                $pdo->commit();
                flash_set('success', 'Đã lưu cấu hình giám sát cho đề thi.');
            } catch (Throwable) {
                $pdo->rollBack();
                flash_set('error', 'Không thể lưu chính sách giám sát.');
            }
            redirect($base . '?action=detail&id=' . $id);
        }

        if ($action === 'assign' || $action === 'cancel') {
            $scope = strtoupper(trim((string)($_POST['scope'] ?? '')));
            $target = (int)($_POST['target'] ?? 0);
            if ($action === 'cancel') {
                match ($scope) {
                    'PUBLIC' => $pdo->prepare('DELETE FROM exam_public_assignments WHERE exam_id = ?')->execute([$id]),
                    'CLASS' => $pdo->prepare('DELETE FROM exam_class_assignments WHERE exam_id = ? AND class_id = ?')->execute([$id, $target]),
                    'COURSE' => $pdo->prepare('DELETE FROM exam_course_assignments WHERE exam_id = ? AND offering_id = ?')->execute([$id, $target]),
                    'STUDENT' => $pdo->prepare('DELETE FROM exam_student_assignments WHERE exam_id = ? AND student_id = ?')->execute([$id, $target]),
                    default => null,
                };
                flash_set('success', 'Đã hủy phân công thi.');
                redirect($base . '?action=detail&id=' . $id);
            }

            $opens = input_to_utc($_POST['opens_at'] ?? '');
            $closes = input_to_utc($_POST['closes_at'] ?? '');
            $override = trim((string)($_POST['max_attempts_override'] ?? ''));
            $ovVal = $override !== '' ? max(1, (int)$override) : null;

            if (!$opens || !$closes || $closes <= $opens) {
                flash_set('error', 'Thời gian đóng đề phải sau thời gian mở đề.');
                redirect($base . '?action=detail&id=' . $id);
            }

            try {
                $now = now_utc();
                if ($scope === 'PUBLIC') {
                    $pdo->prepare(
                        'INSERT INTO exam_public_assignments (exam_id, opens_at, closes_at, max_attempts_override, assigned_by, created_at)
                         VALUES (?, ?, ?, ?, ?, ?)
                         ON DUPLICATE KEY UPDATE opens_at = VALUES(opens_at), closes_at = VALUES(closes_at), max_attempts_override = VALUES(max_attempts_override)'
                    )->execute([$id, $opens, $closes, $ovVal, $user['id'], $now]);
                } elseif ($scope === 'CLASS' && $target > 0) {
                    $pdo->prepare(
                        'INSERT INTO exam_class_assignments (exam_id, class_id, opens_at, closes_at, max_attempts_override, assigned_by, created_at)
                         VALUES (?, ?, ?, ?, ?, ?, ?)
                         ON DUPLICATE KEY UPDATE opens_at = VALUES(opens_at), closes_at = VALUES(closes_at), max_attempts_override = VALUES(max_attempts_override)'
                    )->execute([$id, $target, $opens, $closes, $ovVal, $user['id'], $now]);
                } elseif ($scope === 'COURSE' && $target > 0) {
                    $pdo->prepare(
                        'INSERT INTO exam_course_assignments (exam_id, offering_id, opens_at, closes_at, max_attempts_override, assigned_by, created_at)
                         VALUES (?, ?, ?, ?, ?, ?, ?)
                         ON DUPLICATE KEY UPDATE opens_at = VALUES(opens_at), closes_at = VALUES(closes_at), max_attempts_override = VALUES(max_attempts_override)'
                    )->execute([$id, $target, $opens, $closes, $ovVal, $user['id'], $now]);
                } elseif ($scope === 'STUDENT') {
                    $stCode = trim((string)($_POST['student_code'] ?? ''));
                    if ($target <= 0 && $stCode !== '') {
                        $st = $pdo->prepare("SELECT id FROM users WHERE user_code = ? AND status = 'ACTIVE' LIMIT 1");
                        $st->execute([$stCode]);
                        $target = (int)$st->fetchColumn();
                    }
                    if ($target <= 0) {
                        flash_set('error', 'Không tìm thấy sinh viên.');
                        redirect($base . '?action=detail&id=' . $id);
                    }
                    $pdo->prepare(
                        'INSERT INTO exam_student_assignments (exam_id, student_id, opens_at, closes_at, max_attempts_override, assigned_by, created_at)
                         VALUES (?, ?, ?, ?, ?, ?, ?)
                         ON DUPLICATE KEY UPDATE opens_at = VALUES(opens_at), closes_at = VALUES(closes_at), max_attempts_override = VALUES(max_attempts_override)'
                    )->execute([$id, $target, $opens, $closes, $ovVal, $user['id'], $now]);
                }
                flash_set('success', 'Đã lưu phân công lịch thi.');
            } catch (Throwable) {
                flash_set('error', 'Không thể phân công thi.');
            }
            redirect($base . '?action=detail&id=' . $id);
        }
    }

    // GET views
    if ($action === 'new') {
        $subjects = $pdo->query("SELECT id, subject_code, subject_name FROM subjects WHERE status = 'ACTIVE' ORDER BY subject_code")->fetchAll();
        render_header('Tạo đề thi mới', $user, '/exams');
        ?>
        <div class="page-head">
          <h1>Tạo đề thi mới</h1>
          <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
        </div>
        <div class="card" style="max-width:780px">
          <form method="post" action="<?= e(base_url($base)) ?>">
            <?= csrf_field() ?>
            <input type="hidden" name="action" value="create">
            <div class="grid-2">
              <div class="form-group">
                <label>Môn học *</label>
                <select name="subject_id" required>
                  <option value="">-- Chọn môn học --</option>
                  <?php foreach ($subjects as $s): ?>
                    <option value="<?= (int)$s['id'] ?>"><?= e($s['subject_code']) ?> — <?= e($s['subject_name']) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
              <div class="form-group"><label>Tiêu đề đề thi *</label><input type="text" name="title" required></div>
            </div>
            <div class="grid-3">
              <div class="form-group"><label>Thời lượng (phút)</label><input type="number" name="duration_minutes" value="45" min="1" required></div>
              <div class="form-group"><label>Số lượt tối đa</label><input type="number" name="max_attempts" value="1" min="1" required></div>
              <div class="form-group"><label>Điểm đạt (%)</label><input type="number" name="pass_percentage" value="50" min="0" max="100" step="0.5" required></div>
            </div>
            <div class="grid-2">
              <div class="form-group">
                <label>Chế độ chọn câu hỏi</label>
                <select name="selection_mode" id="selectionModeSelect">
                  <option value="FIXED">FIXED (Cố định toàn bộ câu trong đề)</option>
                  <option value="RANDOM_PER_ATTEMPT">RANDOM_PER_ATTEMPT (Ngẫu nhiên mỗi lượt)</option>
                </select>
              </div>
              <div class="form-group" id="questionCountWrap" style="display:none">
                <label>Số câu hỏi mỗi lượt</label>
                <input type="number" name="question_count" value="10" min="1">
              </div>
            </div>
            <div class="grid-4">
              <div class="form-group"><label>Chấm điểm</label><select name="grading_policy"><option value="ALL_OR_NOTHING">ALL_OR_NOTHING</option><option value="PARTIAL_CREDIT">PARTIAL_CREDIT</option></select></div>
              <div class="form-group"><label>Lấy điểm</label><select name="attempt_score_policy"><option value="HIGHEST">HIGHEST</option><option value="LATEST">LATEST</option><option value="FIRST">FIRST</option></select></div>
              <div class="form-group"><label>Công bố điểm</label><select name="result_release_mode"><option value="IMMEDIATE">IMMEDIATE</option><option value="AFTER_CLOSE">AFTER_CLOSE</option><option value="MANUAL">MANUAL</option></select></div>
              <div class="form-group"><label>Công bố đáp án</label><select name="answer_release_mode"><option value="NEVER">NEVER</option><option value="AFTER_CLOSE">AFTER_CLOSE</option><option value="MANUAL">MANUAL</option></select></div>
            </div>
            <div class="actions-row" style="margin-bottom:12px">
              <label><input type="checkbox" name="shuffle_questions"> Trộn thứ tự câu hỏi</label>
              <label><input type="checkbox" name="shuffle_options"> Trộn thứ tự đáp án</label>
            </div>
            <div class="form-group"><label>Hướng dẫn làm bài</label><textarea name="instructions" rows="3"></textarea></div>
            <button type="submit" class="btn btn-primary">Tạo đề thi</button>
          </form>
        </div>
        <?php
        render_footer();
        return;
    }

    if ($action === 'detail') {
        $id = (int)($_GET['id'] ?? 0);
        $exam = fetch_exam_for_manage($pdo, $id, $user, $isAdmin);
        $items = $pdo->prepare(
            "SELECT eq.*, qv.content, qv.version_no, q.question_type, q.difficulty
             FROM exam_questions eq
             JOIN question_versions qv ON qv.id = eq.question_version_id
             JOIN questions q ON q.id = qv.question_id
             WHERE eq.exam_id = ? ORDER BY eq.fixed_order ASC"
        );
        $items->execute([$id]);
        $examItems = $items->fetchAll();

        $availQ = $pdo->prepare(
            "SELECT qv.id AS version_id, q.id AS question_id, qv.content, qv.default_points, q.difficulty
             FROM questions q
             JOIN question_banks qb ON qb.id = q.bank_id
             JOIN question_versions qv ON qv.question_id = q.id AND qv.version_no = (SELECT MAX(version_no) FROM question_versions WHERE question_id = q.id)
             WHERE q.status = 'PUBLISHED' AND qb.subject_id = ?
             ORDER BY q.id DESC LIMIT 100"
        );
        $availQ->execute([(int)$exam['subject_id']]);
        $availableQuestions = $availQ->fetchAll();

        $polSnap = $exam['policy_snapshot_json'] ? (json_decode($exam['policy_snapshot_json'], true) ?: []) : [];
        $pubAssign = $pdo->query("SELECT * FROM exam_public_assignments WHERE exam_id = {$id}")->fetch();
        $clsAssigns = $pdo->query("SELECT a.*, c.class_code, c.class_name FROM exam_class_assignments a JOIN classes c ON c.id = a.class_id WHERE a.exam_id = {$id}")->fetchAll();
        $crsAssigns = $pdo->query("SELECT a.*, s.subject_code, c.class_code FROM exam_course_assignments a JOIN course_offerings co ON co.id = a.offering_id JOIN subjects s ON s.id = co.subject_id JOIN classes c ON c.id = co.class_id WHERE a.exam_id = {$id}")->fetchAll();
        $stuAssigns = $pdo->query("SELECT a.*, u.user_code, u.full_name FROM exam_student_assignments a JOIN users u ON u.id = a.student_id WHERE a.exam_id = {$id}")->fetchAll();

        $classes = $pdo->query("SELECT id, class_code, class_name FROM classes WHERE status = 'ACTIVE' ORDER BY class_code")->fetchAll();
        $offerings = $pdo->query("SELECT co.id, s.subject_code, c.class_code, co.academic_year FROM course_offerings co JOIN subjects s ON s.id = co.subject_id JOIN classes c ON c.id = co.class_id WHERE co.status = 'ACTIVE' ORDER BY co.id DESC")->fetchAll();

        render_header('Chi tiết đề thi', $user, '/exams');
        ?>
        <div class="page-head">
          <div>
            <h1>#<?= $id ?> · <?= e($exam['title']) ?></h1>
            <div class="page-head-sub">Trạng thái: <?= status_badge($exam['status']) ?> · Thời lượng: <?= (int)$exam['duration_minutes'] ?> phút · Đạt: <?= e((string)$exam['pass_percentage']) ?>%</div>
          </div>
          <div class="actions-row">
            <?php if ($exam['status'] === 'DRAFT'): ?>
              <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="PUBLISHED">
                <button type="submit" class="btn btn-primary">Xuất bản đề</button>
              </form>
            <?php elseif ($exam['status'] === 'PUBLISHED'): ?>
              <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="CLOSED">
                <button type="submit" class="btn btn-danger" data-confirm="Đóng đề thi này?">Đóng đề</button>
              </form>
            <?php endif; ?>
            <?php if ($exam['status'] !== 'ARCHIVED'): ?>
              <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="ARCHIVED">
                <button type="submit" class="btn btn-outline" data-confirm="Lưu trữ đề thi?">Lưu trữ</button>
              </form>
            <?php endif; ?>
            <a class="btn btn-outline" href="<?= e(base_url($base)) ?>">Quay lại danh sách</a>
          </div>
        </div>

        <div class="grid-2">
          <!-- Cấu hình đề -->
          <div class="card">
            <h2 class="card-title">Cấu hình đề thi</h2>
            <form method="post" action="<?= e(base_url($base)) ?>">
              <?= csrf_field() ?>
              <input type="hidden" name="id" value="<?= $id ?>">
              <input type="hidden" name="action" value="edit">
              <div class="form-group"><label>Tiêu đề</label><input type="text" name="title" value="<?= e($exam['title']) ?>" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>></div>
              <div class="grid-3">
                <div class="form-group"><label>Thời lượng (phút)</label><input type="number" name="duration_minutes" value="<?= (int)$exam['duration_minutes'] ?>" min="1" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>></div>
                <div class="form-group"><label>Lượt tối đa</label><input type="number" name="max_attempts" value="<?= (int)$exam['max_attempts'] ?>" min="1" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>></div>
                <div class="form-group"><label>Điểm đạt (%)</label><input type="number" name="pass_percentage" value="<?= e((string)$exam['pass_percentage']) ?>" step="0.5" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>></div>
              </div>
              <div class="grid-2">
                <div class="form-group">
                  <label>Chọn câu hỏi</label>
                  <select name="selection_mode" id="selectionModeSelect" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>>
                    <option value="FIXED" <?= $exam['selection_mode'] === 'FIXED' ? 'selected' : '' ?>>FIXED</option>
                    <option value="RANDOM_PER_ATTEMPT" <?= $exam['selection_mode'] === 'RANDOM_PER_ATTEMPT' ? 'selected' : '' ?>>RANDOM_PER_ATTEMPT</option>
                  </select>
                </div>
                <div class="form-group" id="questionCountWrap">
                  <label>Số câu mỗi lượt</label>
                  <input type="number" name="question_count" value="<?= e((string)($exam['question_count'] ?? 1)) ?>" min="1" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>>
                </div>
              </div>
              <div class="actions-row" style="margin-bottom:10px">
                <label><input type="checkbox" name="shuffle_questions" <?= $exam['shuffle_questions'] ? 'checked' : '' ?> <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>> Trộn câu hỏi</label>
                <label><input type="checkbox" name="shuffle_options" <?= $exam['shuffle_options'] ? 'checked' : '' ?> <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>> Trộn đáp án</label>
              </div>
              <div class="form-group"><label>Hướng dẫn</label><textarea name="instructions" rows="2" <?= $exam['status'] !== 'DRAFT' ? 'disabled' : '' ?>><?= e((string)$exam['instructions']) ?></textarea></div>
              <?php if ($exam['status'] === 'DRAFT'): ?>
                <button type="submit" class="btn btn-primary">Lưu cấu hình</button>
              <?php endif; ?>
            </form>
          </div>

          <!-- Chính sách giám sát -->
          <div class="card">
            <h2 class="card-title">Chính sách giám sát chống gian lận</h2>
            <form method="post" action="<?= e(base_url($base)) ?>">
              <?= csrf_field() ?>
              <input type="hidden" name="id" value="<?= $id ?>">
              <input type="hidden" name="action" value="customizePolicy">
              <div class="form-group"><label>Tên chính sách</label><input type="text" name="policyName" value="<?= e($polSnap['policy_name'] ?? ('Chính sách đề #' . $id)) ?>" required></div>
              <div class="grid-3">
                <div class="form-group"><label>Chuyển tab tối đa</label><input type="number" name="maxTabs" value="<?= (int)($polSnap['max_tab_switches'] ?? 3) ?>" min="0"></div>
                <div class="form-group"><label>Thoát toàn màn hình</label><input type="number" name="maxFullscreenExits" value="<?= (int)($polSnap['max_fullscreen_exits'] ?? 2) ?>" min="0"></div>
                <div class="form-group"><label>Phiên song song</label><input type="number" name="maxParallel" value="<?= (int)($polSnap['max_parallel_sessions'] ?? 1) ?>" min="1"></div>
              </div>
              <div class="grid-2" style="margin-bottom:10px">
                <label><input type="checkbox" name="requireFullscreen" <?= !empty($polSnap['require_fullscreen']) ? 'checked' : '' ?>> Bắt buộc toàn màn hình</label>
                <label><input type="checkbox" name="focus" <?= !empty($polSnap['warn_on_focus_loss']) ? 'checked' : '' ?>> Cảnh báo rời màn hình</label>
                <label><input type="checkbox" name="paste" <?= !empty($polSnap['detect_paste']) ? 'checked' : '' ?>> Chặn copy/paste</label>
                <label><input type="checkbox" name="enforceThresholds" <?= !empty($polSnap['enforce_thresholds']) ? 'checked' : '' ?>> Tự động nộp khi vượt ngưỡng</label>
              </div>
              <div class="form-group"><label>Điểm trừ vi phạm (khi tự động nộp)</label><input type="number" name="penaltyPoints" step="0.5" min="0" value="<?= e((string)($polSnap['penalty_points'] ?? 0)) ?>"></div>
              <button type="submit" class="btn btn-dark">Lưu chính sách giám sát</button>
            </form>
          </div>
        </div>

        <!-- Câu hỏi trong đề -->
        <div class="card">
          <h2 class="card-title">Danh sách câu hỏi trong đề (<?= count($examItems) ?>)</h2>
          <?php if ($exam['status'] === 'DRAFT'): ?>
            <form method="post" action="<?= e(base_url($base)) ?>" class="filter-bar" style="padding:10px;margin-bottom:12px">
              <?= csrf_field() ?>
              <input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="add_item">
              <div class="form-group" style="flex:1">
                <label>Thêm câu hỏi đã xuất bản (cùng môn)</label>
                <select name="question_version_id" required>
                  <option value="">-- Chọn câu hỏi --</option>
                  <?php foreach ($availableQuestions as $aq): ?>
                    <option value="<?= (int)$aq['version_id'] ?>">#<?= (int)$aq['question_id'] ?> [<?= e($aq['difficulty']) ?>] <?= e(mb_strimwidth($aq['content'], 0, 80, '...')) ?></option>
                  <?php endforeach; ?>
                </select>
              </div>
              <div class="form-group"><label>Điểm</label><input type="number" name="points" step="0.25" min="0" value="1.00" style="width:90px"></div>
              <button type="submit" class="btn btn-primary">Thêm câu</button>
            </form>
          <?php endif; ?>
          <div class="table-wrap">
            <table>
              <thead><tr><th>STT</th><th>Nội dung</th><th>Loại</th><th>Độ khó</th><th>Điểm</th><?php if ($exam['status'] === 'DRAFT'): ?><th>Thao tác</th><?php endif; ?></tr></thead>
              <tbody>
                <?php if (!$examItems): ?><tr><td colspan="6" style="text-align:center;color:var(--gray-500)">Chưa có câu hỏi nào.</td></tr><?php endif; ?>
                <?php foreach ($examItems as $it): ?>
                  <tr>
                    <td><?= (int)$it['fixed_order'] ?></td>
                    <td><?= e(mb_strimwidth($it['content'], 0, 110, '...')) ?></td>
                    <td><?= e($it['question_type']) ?></td>
                    <td><?= status_badge($it['difficulty']) ?></td>
                    <td><?= e((string)$it['points']) ?></td>
                    <?php if ($exam['status'] === 'DRAFT'): ?>
                      <td>
                        <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                          <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="remove_item"><input type="hidden" name="item_id" value="<?= (int)$it['id'] ?>">
                          <button type="submit" class="btn btn-danger btn-sm">Gỡ</button>
                        </form>
                      </td>
                    <?php endif; ?>
                  </tr>
                <?php endforeach; ?>
              </tbody>
            </table>
          </div>
        </div>

        <!-- Phân công thi -->
        <div class="card">
          <h2 class="card-title">Phân công &amp; Lịch mở đề</h2>
          <div class="grid-2">
            <form method="post" action="<?= e(base_url($base)) ?>" class="card" style="margin:0;background:var(--bg)">
              <?= csrf_field() ?>
              <input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="assign">
              <div class="form-group">
                <label>Phạm vi phân công</label>
                <select name="scope" id="assignScopeSelect">
                  <option value="PUBLIC">PUBLIC (Mọi sinh viên)</option>
                  <option value="CLASS">CLASS (Lớp hành chính)</option>
                  <option value="COURSE">COURSE (Lớp học phần)</option>
                  <option value="STUDENT">STUDENT (Sinh viên cụ thể)</option>
                </select>
              </div>
              <div class="form-group">
                <label>Chọn đối tượng (Lớp / Học phần) hoặc để trống nếu PUBLIC</label>
                <select name="target">
                  <option value="0">-- Chọn lớp / học phần --</option>
                  <?php foreach ($classes as $c): ?><option value="<?= (int)$c['id'] ?>">[Lớp] <?= e($c['class_code']) ?> — <?= e($c['class_name']) ?></option><?php endforeach; ?>
                  <?php foreach ($offerings as $o): ?><option value="<?= (int)$o['id'] ?>">[HP #<?= (int)$o['id'] ?>] <?= e($o['subject_code']) ?> (<?= e($o['class_code']) ?>)</option><?php endforeach; ?>
                </select>
              </div>
              <div class="form-group"><label>Hoặc nhập Mã sinh viên (nếu chọn STUDENT)</label><input type="text" name="student_code" placeholder="VD: DEV_STUDENT"></div>
              <div class="grid-2">
                <div class="form-group"><label>Mở đề *</label><input type="datetime-local" name="opens_at" required></div>
                <div class="form-group"><label>Đóng đề *</label><input type="datetime-local" name="closes_at" required></div>
              </div>
              <div class="form-group"><label>Ghi đè số lượt (tùy chọn)</label><input type="number" name="max_attempts_override" min="1"></div>
              <button type="submit" class="btn btn-primary">Lưu phân công</button>
            </form>

            <div>
              <h3 style="margin-top:0;font-size:14px">Các phân công hiện tại</h3>
              <div class="table-wrap">
                <table>
                  <thead><tr><th>Phạm vi</th><th>Đối tượng</th><th>Thời gian</th><th>Thao tác</th></tr></thead>
                  <tbody>
                    <?php if ($pubAssign): ?>
                      <tr>
                        <td><?= status_badge('PUBLIC') ?></td>
                        <td>Tất cả sinh viên</td>
                        <td><?= fmt_dt($pubAssign['opens_at']) ?> → <?= fmt_dt($pubAssign['closes_at']) ?></td>
                        <td>
                          <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                            <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="cancel"><input type="hidden" name="scope" value="PUBLIC">
                            <button type="submit" class="btn btn-danger btn-sm">Hủy</button>
                          </form>
                        </td>
                      </tr>
                    <?php endif; ?>
                    <?php foreach ($clsAssigns as $a): ?>
                      <tr>
                        <td><?= status_badge('CLASS') ?></td>
                        <td><?= e($a['class_code']) ?></td>
                        <td><?= fmt_dt($a['opens_at']) ?> → <?= fmt_dt($a['closes_at']) ?></td>
                        <td>
                          <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                            <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="cancel"><input type="hidden" name="scope" value="CLASS"><input type="hidden" name="target" value="<?= (int)$a['class_id'] ?>">
                            <button type="submit" class="btn btn-danger btn-sm">Hủy</button>
                          </form>
                        </td>
                      </tr>
                    <?php endforeach; ?>
                    <?php foreach ($crsAssigns as $a): ?>
                      <tr>
                        <td><?= status_badge('COURSE') ?></td>
                        <td><?= e($a['subject_code']) ?> (<?= e($a['class_code']) ?>)</td>
                        <td><?= fmt_dt($a['opens_at']) ?> → <?= fmt_dt($a['closes_at']) ?></td>
                        <td>
                          <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                            <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="cancel"><input type="hidden" name="scope" value="COURSE"><input type="hidden" name="target" value="<?= (int)$a['offering_id'] ?>">
                            <button type="submit" class="btn btn-danger btn-sm">Hủy</button>
                          </form>
                        </td>
                      </tr>
                    <?php endforeach; ?>
                    <?php foreach ($stuAssigns as $a): ?>
                      <tr>
                        <td><?= status_badge('STUDENT') ?></td>
                        <td><?= e($a['full_name']) ?> (<?= e($a['user_code'] ?: '—') ?>)</td>
                        <td><?= fmt_dt($a['opens_at']) ?> → <?= fmt_dt($a['closes_at']) ?></td>
                        <td>
                          <form method="post" action="<?= e(base_url($base)) ?>" class="inline-form">
                            <?= csrf_field() ?><input type="hidden" name="id" value="<?= $id ?>"><input type="hidden" name="action" value="cancel"><input type="hidden" name="scope" value="STUDENT"><input type="hidden" name="target" value="<?= (int)$a['student_id'] ?>">
                            <button type="submit" class="btn btn-danger btn-sm">Hủy</button>
                          </form>
                        </td>
                      </tr>
                    <?php endforeach; ?>
                  </tbody>
                </table>
              </div>
            </div>
          </div>
        </div>
        <?php
        render_footer();
        return;
    }

    // List exams
    $q = trim((string)($_GET['q'] ?? ''));
    $status = strtoupper(trim((string)($_GET['status'] ?? '')));
    [$page, $size, $offset] = pagination_params(20);

    $where = ['1=1'];
    $params = [];
    if (!$isAdmin) {
        $where[] = 'e.created_by = ?';
        $params[] = $user['id'];
    }
    if ($q !== '') {
        $where[] = '(e.title LIKE ? OR s.subject_code LIKE ?)';
        $like = '%' . addcslashes($q, '%_\\') . '%';
        array_push($params, $like, $like);
    }
    if (in_array($status, ['DRAFT', 'PUBLISHED', 'CLOSED', 'ARCHIVED'], true)) {
        $where[] = 'e.status = ?';
        $params[] = $status;
    }
    $whereSql = implode(' AND ', $where);

    $cnt = $pdo->prepare("SELECT COUNT(*) FROM exams e JOIN subjects s ON s.id = e.subject_id WHERE {$whereSql}");
    $cnt->execute($params);
    $total = (int)$cnt->fetchColumn();

    $stmt = $pdo->prepare(
        "SELECT e.*, s.subject_code, u.full_name AS author_name,
                (SELECT COUNT(*) FROM exam_questions eq WHERE eq.exam_id = e.id) AS q_count
         FROM exams e
         JOIN subjects s ON s.id = e.subject_id
         JOIN users u ON u.id = e.created_by
         WHERE {$whereSql} ORDER BY e.id DESC LIMIT {$size} OFFSET {$offset}"
    );
    $stmt->execute($params);
    $rows = $stmt->fetchAll();

    render_header('Đề & Phân công thi', $user, '/exams');
    ?>
    <div class="page-head">
      <div><h1>Danh sách đề thi</h1><div class="page-head-sub">Tổng cộng <?= $total ?> đề thi</div></div>
      <a class="btn btn-primary" href="<?= e(base_url($base . '?action=new')) ?>">+ Tạo đề thi</a>
    </div>
    <form method="get" action="<?= e(base_url($base)) ?>" class="filter-bar">
      <div class="form-group"><label>Tìm kiếm</label><input type="text" name="q" value="<?= e($q) ?>" placeholder="Tên đề, mã môn..."></div>
      <div class="form-group">
        <label>Trạng thái</label>
        <select name="status">
          <option value="">Tất cả</option>
          <?php foreach (['DRAFT', 'PUBLISHED', 'CLOSED', 'ARCHIVED'] as $st): ?>
            <option value="<?= e($st) ?>" <?= $status === $st ? 'selected' : '' ?>><?= e($st) ?></option>
          <?php endforeach; ?>
        </select>
      </div>
      <button type="submit" class="btn btn-dark">Lọc</button>
    </form>
    <div class="table-wrap">
      <table>
        <thead><tr><th>ID</th><th>Tiêu đề</th><th>Môn</th><th>Số câu</th><th>Thời lượng</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
        <tbody>
          <?php if (!$rows): ?><tr><td colspan="7" style="text-align:center;color:var(--gray-500)">Chưa có đề thi nào.</td></tr><?php endif; ?>
          <?php foreach ($rows as $r): ?>
            <tr>
              <td>#<?= (int)$r['id'] ?></td>
              <td><strong><?= e($r['title']) ?></strong></td>
              <td><?= e($r['subject_code']) ?></td>
              <td><?= (int)$r['q_count'] ?></td>
              <td><?= (int)$r['duration_minutes'] ?> phút</td>
              <td><?= status_badge($r['status']) ?></td>
              <td><a class="btn btn-outline btn-sm" href="<?= e(base_url($base . '?action=detail&id=' . $r['id'])) ?>">Chi tiết &amp; Phân công</a></td>
            </tr>
          <?php endforeach; ?>
        </tbody>
      </table>
    </div>
    <?php render_pagination($page, $size, $total, $base, ['q' => $q, 'status' => $status]); ?>
    <?php
    render_footer();
}

function fetch_exam_for_manage(PDO $pdo, int $id, array $user, bool $isAdmin): array
{
    $st = $pdo->prepare('SELECT * FROM exams WHERE id = ?');
    $st->execute([$id]);
    $exam = $st->fetch();
    if (!$exam) abort_http(404, 'Không tìm thấy đề thi.');
    if (!$isAdmin && (int)$exam['created_by'] !== $user['id']) abort_http(403, 'Bạn không có quyền quản lý đề thi này.');
    return $exam;
}

function handle_student_schedule(): void
{
    $user = require_auth(['STUDENT']);
    $pdo = get_db();
    $sid = $user['id'];

    $sql = "
        SELECT e.id AS exam_id, e.title, e.duration_minutes, e.max_attempts, s.subject_code, s.subject_name,
               w.scope, w.opens_at, w.closes_at, w.max_attempts_override,
               (SELECT COUNT(*) FROM exam_attempts ea WHERE ea.exam_id = e.id AND ea.student_id = ?) AS used_attempts
        FROM (
            SELECT exam_id, 'PUBLIC' AS scope, opens_at, closes_at, max_attempts_override FROM exam_public_assignments
            UNION ALL
            SELECT eca.exam_id, 'CLASS' AS scope, eca.opens_at, eca.closes_at, eca.max_attempts_override
            FROM exam_class_assignments eca
            JOIN class_students cs ON cs.class_id = eca.class_id AND cs.student_id = ? AND cs.status = 'ACTIVE'
            UNION ALL
            SELECT eca.exam_id, 'COURSE' AS scope, eca.opens_at, eca.closes_at, eca.max_attempts_override
            FROM exam_course_assignments eca
            JOIN course_enrollments ce ON ce.offering_id = eca.offering_id AND ce.student_id = ? AND ce.status = 'ENROLLED'
            UNION ALL
            SELECT esa.exam_id, 'STUDENT' AS scope, esa.opens_at, esa.closes_at, esa.max_attempts_override
            FROM exam_student_assignments esa WHERE esa.student_id = ?
        ) w
        JOIN exams e ON e.id = w.exam_id AND e.status = 'PUBLISHED'
        JOIN subjects s ON s.id = e.subject_id
        ORDER BY w.opens_at ASC
    ";
    $stmt = $pdo->prepare($sql);
    $stmt->execute([$sid, $sid, $sid, $sid]);
    $rows = $stmt->fetchAll();
    $now = now_utc();

    render_header('Lịch thi của tôi', $user, '/schedule');
    ?>
    <div class="page-head">
      <div><h1>Lịch thi của tôi</h1><div class="page-head-sub">Các kỳ thi được phân công cho bạn</div></div>
    </div>
    <div class="table-wrap">
      <table>
        <thead><tr><th>Đề thi</th><th>Môn</th><th>Phạm vi</th><th>Thời gian mở</th><th>Thời lượng</th><th>Lượt đã dùng</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
        <tbody>
          <?php if (!$rows): ?><tr><td colspan="8" style="text-align:center;color:var(--gray-500)">Hiện chưa có lịch thi nào.</td></tr><?php endif; ?>
          <?php foreach ($rows as $r):
              $isOpen = $now >= $r['opens_at'] && $now <= $r['closes_at'];
              $isUpcoming = $now < $r['opens_at'];
              $limit = (int)($r['max_attempts_override'] ?: $r['max_attempts']);
              $state = $isOpen ? 'OPEN' : ($isUpcoming ? 'UPCOMING' : 'CLOSED');
          ?>
            <tr>
              <td><strong><?= e($r['title']) ?></strong></td>
              <td><?= e($r['subject_code']) ?></td>
              <td><?= status_badge($r['scope']) ?></td>
              <td><?= fmt_dt($r['opens_at']) ?> → <?= fmt_dt($r['closes_at']) ?></td>
              <td><?= (int)$r['duration_minutes'] ?> phút</td>
              <td><?= (int)$r['used_attempts'] ?> / <?= $limit ?></td>
              <td><?= status_badge($state) ?></td>
              <td>
                <?php if ($isOpen && (int)$r['used_attempts'] < $limit): ?>
                  <a class="btn btn-primary btn-sm" href="<?= e(base_url('student/attempts?action=start&exam=' . $r['exam_id'])) ?>">Vào thi</a>
                <?php else: ?>
                  <span style="color:var(--gray-500);font-size:12px">—</span>
                <?php endif; ?>
              </td>
            </tr>
          <?php endforeach; ?>
        </tbody>
      </table>
    </div>
    <?php
    render_footer();
}
