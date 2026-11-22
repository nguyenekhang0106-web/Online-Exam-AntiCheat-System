CREATE TABLE proctoring_warnings (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    attempt_id BIGINT NOT NULL,
    rule_code ENUM('TAB_HIDDEN','FULLSCREEN_EXIT') NOT NULL,
    source_event_id BIGINT NOT NULL,
    observed_count BIGINT NOT NULL,
    applied_limit BIGINT NOT NULL,
    notification_id BIGINT NOT NULL UNIQUE,
    created_at DATETIME(3) NOT NULL,
    claim_token CHAR(36) NULL,
    claim_until DATETIME(3) NULL,
    displayed_at DATETIME(3) NULL,
    UNIQUE (attempt_id, rule_code),
    FOREIGN KEY (attempt_id) REFERENCES exam_attempts(id),
    FOREIGN KEY (source_event_id) REFERENCES proctoring_events(id),
    FOREIGN KEY (notification_id) REFERENCES notifications(id),
    CHECK (observed_count > applied_limit AND applied_limit >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
