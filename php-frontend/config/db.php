<?php
declare(strict_types=1);

/**
 * Kết nối MySQL PDO đọc cấu hình từ file .env ở thư mục gốc dự án.
 * Tương thích hoàn toàn với schema online_exam_dev (UTC + utf8mb4).
 */
function get_db(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) {
        return $pdo;
    }

    $env = load_env_config(dirname(__DIR__, 2) . DIRECTORY_SEPARATOR . '.env');

    $dbUrl = $env['DB_URL'] ?? getenv('DB_URL') ?: 'jdbc:mysql://127.0.0.1:3306/online_exam_dev';
    $dbUser = $env['DB_USER'] ?? getenv('DB_USER') ?: 'root';
    $dbPass = $env['DB_PASSWORD'] ?? getenv('DB_PASSWORD') ?: '';

    $host = '127.0.0.1';
    $port = '3306';
    $dbName = 'online_exam_dev';

    if (preg_match('#jdbc:mysql://([^/:]+)(?::(\d+))?/([^?]+)#', $dbUrl, $m)) {
        $host = $m[1];
        $port = $m[2] !== '' ? $m[2] : '3306';
        $dbName = $m[3];
    }

    $dsn = "mysql:host={$host};port={$port};dbname={$dbName};charset=utf8mb4";
    $pdo = new PDO($dsn, $dbUser, $dbPass, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ]);
    $pdo->exec("SET NAMES utf8mb4");
    $pdo->exec("SET time_zone = '+00:00'");

    return $pdo;
}

function load_env_config(string $path): array
{
    $vars = [];
    if (!is_file($path)) {
        return $vars;
    }
    $lines = file($path, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES);
    if ($lines === false) {
        return $vars;
    }
    foreach ($lines as $line) {
        $line = trim($line);
        if ($line === '' || str_starts_with($line, '#')) {
            continue;
        }
        $pos = strpos($line, '=');
        if ($pos === false) {
            continue;
        }
        $key = trim(substr($line, 0, $pos));
        $val = trim(substr($line, $pos + 1));
        if (strlen($val) >= 2 && (($val[0] === '"' && $val[-1] === '"') || ($val[0] === "'" && $val[-1] === "'"))) {
            $val = substr($val, 1, -1);
        }
        $vars[$key] = $val;
    }
    return $vars;
}
