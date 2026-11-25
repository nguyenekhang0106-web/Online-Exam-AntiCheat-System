<?php
declare(strict_types=1);

/**
 * Xác thực & phiên đăng nhập tương thích với Java AuthenticationService + PasswordHasher.
 * - PBKDF2-SHA256, 600.000 vòng lặp, salt 16 byte, key 256-bit
 * - Phiên lưu trong login_sessions (idle 30 phút, tuyệt đối 8 giờ)
 * - CSRF token bắt buộc cho mọi POST
 */

const PBKDF2_ITERATIONS = 600000;
const SESSION_IDLE_SECONDS = 1800;      // 30 phút
const SESSION_ABSOLUTE_SECONDS = 28800; // 8 giờ

function hash_password(string $password): string
{
    if ($password === '') {
        throw new InvalidArgumentException('Mật khẩu không được để trống');
    }
    $salt = random_bytes(16);
    $derived = hash_pbkdf2('sha256', $password, $salt, PBKDF2_ITERATIONS, 32, true);
    return 'pbkdf2-sha256$' . PBKDF2_ITERATIONS . '$' . base64_encode($salt) . '$' . base64_encode($derived);
}

function verify_password(string $password, ?string $encoded): bool
{
    if ($password === '' || !$encoded) {
        return false;
    }
    $parts = explode('$', $encoded);
    if (count($parts) !== 4 || $parts[0] !== 'pbkdf2-sha256') {
        return false;
    }
    $iterations = (int)$parts[1];
    if ($iterations !== PBKDF2_ITERATIONS) {
        return false;
    }
    $salt = base64_decode($parts[2], true);
    $expected = base64_decode($parts[3], true);
    if ($salt === false || $expected === false || strlen($salt) !== 16 || strlen($expected) !== 32) {
        return false;
    }
    $actual = hash_pbkdf2('sha256', $password, $salt, $iterations, 32, true);
    return hash_equals($expected, $actual);
}

function csrf_token(): string
{
    if (empty($_SESSION['_csrf'])) {
        $_SESSION['_csrf'] = bin2hex(random_bytes(32));
    }
    return $_SESSION['_csrf'];
}

function csrf_field(): string
{
    return '<input type="hidden" name="csrf" value="' . e(csrf_token()) . '">';
}

function verify_csrf(?string $token = null): void
{
    $submitted = $token ?? ($_POST['csrf'] ?? ($_SERVER['HTTP_X_CSRF_TOKEN'] ?? ''));
    $expected = $_SESSION['_csrf'] ?? '';
    if (!$expected || !$submitted || !hash_equals($expected, (string)$submitted)) {
        abort_http(403, 'Phiên làm việc hoặc CSRF token không hợp lệ.');
    }
}

function write_audit(?int $actorId, string $actionCode, string $targetType, ?int $targetId = null, array $detail = []): void
{
    $pdo = get_db();
    $stmt = $pdo->prepare(
        'INSERT INTO audit_logs (actor_user_id, action_code, target_type, target_id, ip_address, detail_json, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)'
    );
    $stmt->execute([
        $actorId,
        $actionCode,
        $targetType,
        $targetId,
        substr((string)($_SERVER['REMOTE_ADDR'] ?? ''), 0, 45),
        $detail ? json_encode($detail, JSON_UNESCAPED_UNICODE) : null,
        now_utc(),
    ]);
}

function current_user(): ?array
{
    if (empty($_SESSION['user_id']) || empty($_SESSION['session_token']) || empty($_SESSION['role_code'])) {
        return null;
    }
    $pdo = get_db();
    $tokenHash = hash('sha256', (string)$_SESSION['session_token']);
    $stmt = $pdo->prepare(
        "SELECT ls.id AS session_id, ls.last_seen_at, ls.expires_at, ls.revoked_at,
                u.id, u.user_code, u.full_name, u.email, u.phone, u.status
         FROM login_sessions ls
         JOIN users u ON u.id = ls.user_id
         WHERE ls.session_hash = ? AND ls.user_id = ?
         LIMIT 1"
    );
    $stmt->execute([$tokenHash, (int)$_SESSION['user_id']]);
    $row = $stmt->fetch();

    if (!$row || $row['revoked_at'] !== null || $row['status'] !== 'ACTIVE') {
        clear_auth_session();
        return null;
    }

    $now = new DateTimeImmutable('now', new DateTimeZone('UTC'));
    $expiresAt = new DateTimeImmutable($row['expires_at'], new DateTimeZone('UTC'));
    $lastSeen = new DateTimeImmutable($row['last_seen_at'], new DateTimeZone('UTC'));

    if ($now >= $expiresAt || ($now->getTimestamp() - $lastSeen->getTimestamp()) > SESSION_IDLE_SECONDS) {
        clear_auth_session();
        return null;
    }

    // Kiểm tra lại role hiện tại trong DB
    $roleStmt = $pdo->prepare(
        'SELECT r.role_code FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?'
    );
    $roleStmt->execute([(int)$row['id']]);
    $roles = array_column($roleStmt->fetchAll(), 'role_code');
    $activeRole = (string)$_SESSION['role_code'];
    if (!in_array($activeRole, $roles, true)) {
        clear_auth_session();
        return null;
    }

    // Cập nhật last_seen_at
    $upd = $pdo->prepare('UPDATE login_sessions SET last_seen_at = ? WHERE id = ?');
    $upd->execute([now_utc(), (int)$row['session_id']]);

    return [
        'id' => (int)$row['id'],
        'user_code' => $row['user_code'],
        'full_name' => $row['full_name'],
        'email' => $row['email'],
        'phone' => $row['phone'],
        'status' => $row['status'],
        'role' => $activeRole,
        'roles' => $roles,
        'session_id' => (int)$row['session_id'],
    ];
}

function require_auth(array $allowedRoles = []): array
{
    $user = current_user();
    if (!$user) {
        redirect('login');
    }
    if ($allowedRoles && !in_array($user['role'], $allowedRoles, true)) {
        abort_http(403, 'Bạn không có quyền truy cập chức năng này.');
    }
    return $user;
}

function clear_auth_session(): void
{
    unset($_SESSION['user_id'], $_SESSION['session_token'], $_SESSION['role_code']);
}

function login_user(string $email, string $password): array
{
    $pdo = get_db();
    $ip = substr((string)($_SERVER['REMOTE_ADDR'] ?? 'unknown'), 0, 45);

    // Rate limit 10 lần / 5 phút trong session
    $attempts = $_SESSION['_login_attempts'] ?? [];
    $cutoff = time() - 300;
    $attempts = array_values(array_filter($attempts, fn($t) => $t >= $cutoff));
    if (count($attempts) >= 10) {
        return ['ok' => false, 'error' => 'Bạn đã thử đăng nhập quá nhiều lần. Vui lòng thử lại sau 5 phút.'];
    }
    $attempts[] = time();
    $_SESSION['_login_attempts'] = $attempts;

    $pdo->beginTransaction();
    try {
        $stmt = $pdo->prepare('SELECT id, user_code, full_name, email, password_hash, status FROM users WHERE email = ? LIMIT 1 FOR UPDATE');
        $stmt->execute([trim($email)]);
        $user = $stmt->fetch();

        if (!$user || $user['status'] !== 'ACTIVE' || !verify_password($password, $user['password_hash'])) {
            $pdo->rollBack();
            return ['ok' => false, 'error' => 'Email hoặc mật khẩu không đúng, hoặc tài khoản đã bị khóa.'];
        }

        $roleStmt = $pdo->prepare(
            "SELECT r.role_code FROM user_roles ur JOIN roles r ON r.id = ur.role_id
             WHERE ur.user_id = ?
             ORDER BY FIELD(r.role_code, 'ADMIN', 'TEACHER', 'STUDENT')"
        );
        $roleStmt->execute([(int)$user['id']]);
        $roles = array_column($roleStmt->fetchAll(), 'role_code');
        if (!$roles) {
            $pdo->rollBack();
            return ['ok' => false, 'error' => 'Tài khoản chưa được gán vai trò hợp lệ.'];
        }

        $rawToken = bin2hex(random_bytes(32));
        $tokenHash = hash('sha256', $rawToken);
        $now = now_utc();
        $expiresAt = gmdate('Y-m-d H:i:s.000', time() + SESSION_ABSOLUTE_SECONDS);

        $ins = $pdo->prepare(
            'INSERT INTO login_sessions (user_id, session_hash, ip_address, user_agent, created_at, last_seen_at, expires_at)
             VALUES (?, ?, ?, ?, ?, ?, ?)'
        );
        $ins->execute([
            (int)$user['id'],
            $tokenHash,
            $ip,
            substr((string)($_SERVER['HTTP_USER_AGENT'] ?? ''), 0, 512),
            $now,
            $now,
            $expiresAt,
        ]);

        $pdo->prepare('UPDATE users SET last_login_at = ? WHERE id = ?')->execute([$now, (int)$user['id']]);
        write_audit((int)$user['id'], 'LOGIN', 'USER', (int)$user['id'], ['role' => $roles[0]]);

        $pdo->commit();

        session_regenerate_id(true);
        $_SESSION['user_id'] = (int)$user['id'];
        $_SESSION['session_token'] = $rawToken;
        $_SESSION['role_code'] = $roles[0];
        $_SESSION['_csrf'] = bin2hex(random_bytes(32));
        unset($_SESSION['_login_attempts']);

        return ['ok' => true, 'role' => $roles[0]];
    } catch (Throwable $ex) {
        if ($pdo->inTransaction()) {
            $pdo->rollBack();
        }
        return ['ok' => false, 'error' => 'Không thể đăng nhập lúc này.'];
    }
}

function logout_current_user(): void
{
    if (!empty($_SESSION['session_token']) && !empty($_SESSION['user_id'])) {
        $pdo = get_db();
        $tokenHash = hash('sha256', (string)$_SESSION['session_token']);
        $pdo->prepare('UPDATE login_sessions SET revoked_at = ? WHERE session_hash = ? AND revoked_at IS NULL')
            ->execute([now_utc(), $tokenHash]);
        write_audit((int)$_SESSION['user_id'], 'LOGOUT', 'USER', (int)$_SESSION['user_id']);
    }
    clear_auth_session();
    session_regenerate_id(true);
}
