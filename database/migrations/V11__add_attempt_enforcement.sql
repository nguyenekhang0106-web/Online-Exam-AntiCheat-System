-- Apply with application writers stopped. Existing rows remain in place.
ALTER TABLE proctoring_warnings
    ADD UNIQUE KEY uq_warning_event (source_event_id),
    ADD UNIQUE KEY uq_warning_attempt (id,attempt_id),
    ADD INDEX ix_warning_rule (attempt_id,rule_code),
    ADD CONSTRAINT fk_warning_event_attempt FOREIGN KEY (source_event_id,attempt_id)
        REFERENCES proctoring_events(id,attempt_id);

-- V10's unnamed unique index takes the name of its first column.
ALTER TABLE proctoring_warnings DROP INDEX attempt_id;

ALTER TABLE exam_attempts
    DROP CHECK ck_exam_attempts_6,
    ADD CONSTRAINT ck_attempt_status_v11 CHECK (status IN
        ('IN_PROGRESS','SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED','CANCELLED','INVALIDATED')),
    ADD raw_score DECIMAL(9,2) NULL,
    ADD penalty_score DECIMAL(9,2) NULL,
    ADD trigger_warning_id BIGINT NULL,
    ADD CONSTRAINT fk_attempt_trigger_warning FOREIGN KEY (trigger_warning_id,id)
        REFERENCES proctoring_warnings(id,attempt_id),
    ADD CONSTRAINT ck_attempt_forced_score CHECK (status <> 'FORCED_SUBMITTED' OR
        (submit_reason IS NOT NULL AND submit_reason='PROCTORING_THRESHOLD'
        AND submitted_at IS NOT NULL AND graded_at IS NOT NULL AND trigger_warning_id IS NOT NULL
        AND raw_score IS NOT NULL AND penalty_score IS NOT NULL AND max_score IS NOT NULL
        AND total_score IS NOT NULL AND percentage IS NOT NULL AND passed IS NOT NULL
        AND raw_score BETWEEN 0 AND max_score AND penalty_score BETWEEN 0 AND max_score
        AND total_score=GREATEST(0,raw_score-penalty_score)));
