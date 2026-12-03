-- Explicit operations bootstrap for MySQL 8.0.46. Apply once to the selected
-- online_exam_prod database after verified backup and during a quiet window.
-- This file is independent of application migrations V1–V15.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;

-- Keep the latch outside the application's database-wide DML grant.
CREATE DATABASE IF NOT EXISTS online_exam_admission_ops;
CREATE TABLE IF NOT EXISTS online_exam_admission_ops.ops_exam_admission_gate (
    singleton TINYINT UNSIGNED NOT NULL PRIMARY KEY CHECK (singleton = 1),
    gate_owner VARCHAR(49) CHARACTER SET ascii COLLATE ascii_bin NULL,
    closed_at DATETIME(3) NULL,
    CHECK ((gate_owner IS NULL) = (closed_at IS NULL))
) ENGINE=InnoDB;

-- Re-running bootstrap preserves a gate that was already closed.
INSERT IGNORE INTO online_exam_admission_ops.ops_exam_admission_gate(singleton) VALUES (1);

DELIMITER //
CREATE TRIGGER IF NOT EXISTS ops_exam_admission_before_insert
BEFORE INSERT ON exam_attempts
FOR EACH ROW
BEGIN
    DECLARE blocked TINYINT DEFAULT 1;
    SELECT gate_owner IS NOT NULL INTO blocked
      FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton = 1 FOR SHARE;
    IF blocked <> 0 THEN
        SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO = 30001, MESSAGE_TEXT = 'ONLINE_EXAM_ADMISSION_CLOSED';
    END IF;
END//
DELIMITER ;
