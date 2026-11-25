<?php
declare(strict_types=1);

if (PHP_SAPI === 'cli-server') {
    $reqPath = parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH) ?: '/';
    $staticFile = __DIR__ . $reqPath;
    if ($reqPath !== '/' && is_file($staticFile)) {
        return false;
    }
}

session_set_cookie_params([
    'httponly' => true,
    'samesite' => 'Lax',
]);
session_start();

require_once dirname(__DIR__) . '/config/db.php';
require_once dirname(__DIR__) . '/lib/helpers.php';
require_once dirname(__DIR__) . '/lib/auth.php';
require_once dirname(__DIR__) . '/lib/layout.php';

require_once dirname(__DIR__) . '/modules/auth.php';
require_once dirname(__DIR__) . '/modules/users.php';
require_once dirname(__DIR__) . '/modules/subjects.php';
require_once dirname(__DIR__) . '/modules/classes.php';
require_once dirname(__DIR__) . '/modules/offerings.php';
require_once dirname(__DIR__) . '/modules/enrollments.php';
require_once dirname(__DIR__) . '/modules/catalog.php';
require_once dirname(__DIR__) . '/modules/exams.php';
require_once dirname(__DIR__) . '/modules/attempts.php';
require_once dirname(__DIR__) . '/modules/proctoring.php';

$method = strtoupper($_SERVER['REQUEST_METHOD'] ?? 'GET');
$uriPath = parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH) ?: '/';
$scriptDir = rtrim(str_replace('\\', '/', dirname($_SERVER['SCRIPT_NAME'] ?? '')), '/');
if ($scriptDir !== '' && $scriptDir !== '/' && str_starts_with($uriPath, $scriptDir)) {
    $uriPath = substr($uriPath, strlen($scriptDir));
}
$path = '/' . trim($uriPath, '/');
if ($path === '/' || $path === '/home') {
    handle_home();
    exit;
}

if ($path === '/login') {
    handle_login($method);
} elseif ($path === '/logout') {
    handle_logout($method);
} elseif ($path === '/switch-role') {
    handle_switch_role($method);
} elseif (preg_match('#^/(admin|teacher|student)/account$#', $path, $m)) {
    handle_account($m[1]);
} elseif (str_starts_with($path, '/admin/users')) {
    handle_users($path, $method);
} elseif (preg_match('#^/(admin|teacher|student)/subjects(/.*)?$#', $path, $m)) {
    handle_subjects($m[1], $m[2] ?? '', $method);
} elseif (preg_match('#^/(admin|teacher|student)/classes(/.*)?$#', $path, $m)) {
    handle_classes($m[1], $m[2] ?? '', $method);
} elseif (preg_match('#^/(admin|teacher|student)/offerings(/.*)?$#', $path, $m)) {
    handle_offerings($m[1], $m[2] ?? '', $method);
} elseif (preg_match('#^/(admin|teacher|student)/enrollments(/.*)?$#', $path, $m)) {
    handle_enrollments($m[1], $m[2] ?? '', $method);
} elseif (preg_match('#^/(admin|teacher)/(topics|banks|questions)(/.*)?$#', $path, $m)) {
    handle_catalog($m[1], $m[2], $m[3] ?? '', $method);
} elseif (preg_match('#^/(admin|teacher)/exams$#', $path, $m)) {
    handle_exams($m[1], $method);
} elseif ($path === '/student/schedule') {
    handle_student_schedule();
} elseif (preg_match('#^/(student|teacher|admin)/attempts$#', $path, $m)) {
    handle_attempts($m[1], $method);
} elseif ($path === '/student/proctoring/heartbeat') {
    handle_proctoring_heartbeat();
} elseif (preg_match('#^/(student|teacher|admin)/proctoring/events$#', $path, $m)) {
    handle_proctoring_events($m[1], $method);
} elseif (str_starts_with($path, '/student/proctoring/warnings')) {
    handle_proctoring_warnings($path, $method);
} elseif (preg_match('#^/(teacher|admin)/proctoring/reviews(/.*)?$#', $path, $m)) {
    handle_violation_reviews($m[1], $m[2] ?? '', $method);
} else {
    abort_http(404, 'Không tìm thấy trang yêu cầu.');
}
