-- Additive optimization and retention support. Apply after V13 with active IN_PROGRESS attempts = 0.
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';

-- 1. Replace ATTEMPT_SAVE audit_logs writes and correlated subqueries with row-level answer revisions
ALTER TABLE attempt_answers
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT ck_attempt_answers_4 CHECK (revision >= 1);

-- 2. Store original assignment grant on exam_attempts and covering index for overdue IN_PROGRESS lookup
ALTER TABLE exam_attempts
    ADD COLUMN grant_scope VARCHAR(20) NULL,
    ADD COLUMN grant_id BIGINT NULL,
    ADD INDEX ix_exam_attempts_2 (status, deadline_at, student_id);

-- 3. Decouple optimistic concurrency stamps and question save idempotency from audit_logs
ALTER TABLE exams
    ADD COLUMN version_stamp BIGINT NOT NULL DEFAULT 1;

ALTER TABLE course_offerings
    ADD COLUMN version_stamp BIGINT NOT NULL DEFAULT 1;

ALTER TABLE topics
    ADD COLUMN version_stamp BIGINT NOT NULL DEFAULT 1;

ALTER TABLE question_banks
    ADD COLUMN version_stamp BIGINT NOT NULL DEFAULT 1;

ALTER TABLE questions
    ADD COLUMN version_stamp BIGINT NOT NULL DEFAULT 1;

ALTER TABLE question_versions
    ADD COLUMN save_key VARCHAR(100) NULL,
    ADD INDEX ix_question_versions_2 (created_by, save_key);

-- 4. Deduplicate notifications and index read/unread TTL batch cleanup
ALTER TABLE notifications
    ADD COLUMN dedup_key VARCHAR(120) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT uq_notifications_dedup UNIQUE (recipient_id, dedup_key),
    ADD INDEX ix_notifications_2 (read_at, created_at);

-- 5. Targeted indexes backed by EXPLAIN for batch retention cleanup and hot proctoring/session paths
ALTER TABLE audit_logs
    ADD INDEX ix_audit_logs_3 (created_at, action_code);

ALTER TABLE login_sessions
    ADD INDEX ix_login_sessions_2 (revoked_at),
    ADD INDEX ix_login_sessions_3 (expires_at);

ALTER TABLE password_reset_tokens
    ADD INDEX ix_password_reset_tokens_2 (expires_at),
    ADD INDEX ix_password_reset_tokens_3 (used_at);

ALTER TABLE attempt_sessions
    ADD INDEX ix_attempt_sessions_2 (close_reason, closed_at, last_seen_at),
    ADD INDEX ix_attempt_sessions_3 (closed_at, last_seen_at);

ALTER TABLE proctoring_events
    ADD INDEX ix_proctoring_events_3 (attempt_id, event_code, server_received_at);
