-- Apply to the selected Online Exam schema after V15. Additive, no backfill.
CREATE TABLE attempt_audio_plays (
    id BIGINT NOT NULL AUTO_INCREMENT,
    attempt_id BIGINT NOT NULL,
    audio_key BINARY(32) NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    play_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    session_ref VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    opened_at DATETIME(3) NOT NULL,
    touched_at DATETIME(3) NOT NULL,
    progress_ms INT NOT NULL DEFAULT 0,
    recovery_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    finished_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_attempt_audio_request (attempt_id, audio_key, request_id),
    KEY ix_attempt_audio_latest (attempt_id, audio_key, id),
    CONSTRAINT fk_attempt_audio_attempt FOREIGN KEY (attempt_id)
        REFERENCES exam_attempts (id) ON DELETE CASCADE,
    CONSTRAINT ck_attempt_audio_progress CHECK (progress_ms >= 0)
) ENGINE=InnoDB;
