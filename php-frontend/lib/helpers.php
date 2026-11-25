<?php
declare(strict_types=1);

function e(?string $val): string
{
    return htmlspecialchars((string)$val, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
}

function base_url(string $path = ''): string
{
    $scriptDir = rtrim(str_replace('\\', '/', dirname($_SERVER['SCRIPT_NAME'] ?? '')), '/');
    if ($scriptDir === '' || $scriptDir === '.') {
        $scriptDir = '';
    }
    if ($path === '') {
        return $scriptDir ?: '/';
    }
    return $scriptDir . '/' . ltrim($path, '/');
}

function redirect(string $path, int $code = 303): never
{
    header('Location: ' . base_url($path), true, $code);
    exit;
}

function flash_set(string $type, string $message): void
{
    $_SESSION['_flash'] = ['type' => $type, 'message' => $message];
}

function flash_get(): ?array
{
    if (!isset($_SESSION['_flash'])) {
        return null;
    }
    $f = $_SESSION['_flash'];
    unset($_SESSION['_flash']);
    return $f;
}

function json_response(array $data, int $status = 200): never
{
    http_response_code($status);
    header('Content-Type: application/json; charset=UTF-8');
    echo json_encode($data, JSON_UNESCAPED_UNICODE);
    exit;
}

function now_utc(): string
{
    return gmdate('Y-m-d H:i:s.000');
}

function fmt_dt(?string $utc): string
{
    if (!$utc) {
        return '—';
    }
    try {
        $dt = new DateTimeImmutable($utc, new DateTimeZone('UTC'));
        $local = $dt->setTimezone(new DateTimeZone('Asia/Ho_Chi_Minh'));
        return $local->format('d/m/Y H:i');
    } catch (Throwable) {
        return e($utc);
    }
}

function dt_to_input(?string $utc): string
{
    if (!$utc) {
        return '';
    }
    try {
        $dt = new DateTimeImmutable($utc, new DateTimeZone('UTC'));
        $local = $dt->setTimezone(new DateTimeZone('Asia/Ho_Chi_Minh'));
        return $local->format('Y-m-d\TH:i');
    } catch (Throwable) {
        return '';
    }
}

function input_to_utc(?string $localInput): ?string
{
    if (!$localInput || trim($localInput) === '') {
        return null;
    }
    try {
        $dt = new DateTimeImmutable(trim($localInput), new DateTimeZone('Asia/Ho_Chi_Minh'));
        return $dt->setTimezone(new DateTimeZone('UTC'))->format('Y-m-d H:i:s.000');
    } catch (Throwable) {
        return null;
    }
}

function pagination_params(int $defaultSize = 20): array
{
    $page = max(1, (int)($_GET['page'] ?? 1));
    $size = (int)($_GET['size'] ?? $defaultSize);
    $size = max(1, min(100, $size));
    return [$page, $size, ($page - 1) * $size];
}

function status_badge(?string $status): string
{
    $s = strtoupper((string)$status);
    $cls = match ($s) {
        'ACTIVE', 'PUBLISHED', 'ENROLLED', 'COMPLETED', 'SUBMITTED', 'PASSED', 'EASY', 'VALID_EVENT' => 'badge-blue',
        'DRAFT', 'IN_PROGRESS', 'UPCOMING', 'MEDIUM', 'PENDING', 'REVIEWING', 'TEACHER', 'STUDENT' => 'badge-outline',
        'ADMIN', 'SHARED', 'RANDOM_PER_ATTEMPT', 'HIGHEST', 'IMMEDIATE', 'WARNING' => 'badge-dark',
        'LOCKED', 'INACTIVE', 'ARCHIVED', 'CLOSED', 'WITHDRAWN', 'LEFT', 'EXPIRED',
        'INVALIDATED', 'CANCELLED', 'FORCED_SUBMITTED', 'AUTO_SUBMITTED', 'HARD', 'FALSE_POSITIVE', 'REJECTED' => 'badge-danger',
        default => 'badge-outline',
    };
    return '<span class="badge ' . $cls . '">' . e($s ?: '—') . '</span>';
}

function role_label_vi(string $role): string
{
    return match (strtoupper($role)) {
        'ADMIN' => 'Quản trị viên',
        'TEACHER' => 'Giảng viên',
        'STUDENT' => 'Sinh viên',
        default => $role,
    };
}

function abort_http(int $code, string $message): never
{
    http_response_code($code);
    $title = match ($code) {
        400 => '400 - Dữ liệu không hợp lệ',
        403 => '403 - Không có quyền truy cập',
        404 => '404 - Không tìm thấy',
        409 => '409 - Xung đột dữ liệu',
        default => "{$code} - Lỗi",
    };
    echo '<!DOCTYPE html><html lang="vi"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
        . '<title>' . e($title) . '</title>'
        . '<link rel="stylesheet" href="' . e(base_url('assets/css/app.css')) . '">'
        . '</head><body class="auth-body"><div class="auth-card"><h1>' . e($title) . '</h1><p>' . e($message) . '</p>'
        . '<div style="margin-top:16px"><a class="btn btn-primary" href="' . e(base_url('home')) . '">Về trang chủ</a></div>'
        . '</div></body></html>';
    exit;
}
