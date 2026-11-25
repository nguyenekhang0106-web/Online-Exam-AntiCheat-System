# Online Exam Anti-Cheat System — PHP Frontend

Giao diện PHP thuần (PHP 8.1+ & MySQL PDO) kết nối trực tiếp với cơ sở dữ liệu `online_exam_dev` của nhánh `feature/exam-proctoring`.

## Chạy nhanh bằng PHP Built-in Server

1. Đảm bảo đã chạy các migration `database/migrations/V1..V11` và cấu hình file `.env` ở thư mục gốc (`DB_URL`, `DB_USER`, `DB_PASSWORD`).
2. Chạy lệnh tại thư mục `php-frontend`:

```powershell
php -S 127.0.0.1:8000 -t public public/index.php
```

3. Mở trình duyệt: `http://127.0.0.1:8000/login`
