-- Additive account lifecycle storage. Apply after V11 to an explicitly selected database.
CREATE TABLE student_registration_requests (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    phone VARCHAR(20) NULL,
    password_hash VARCHAR(255) NULL,
    state ENUM('EMAIL_PENDING','PENDING_APPROVAL','APPROVED','REJECTED') NOT NULL,
    email_verified_at DATETIME(3) NULL,
    reviewed_at DATETIME(3) NULL,
    reviewed_by BIGINT NULL,
    approved_user_id BIGINT NULL,
    created_at DATETIME(3) NOT NULL,
    purge_after DATETIME(3) NOT NULL,
    UNIQUE KEY uq_registration_email (email),
    UNIQUE KEY uq_registration_user (approved_user_id),
    KEY ix_registration_queue (state, email_verified_at, id),
    KEY ix_registration_purge (purge_after),
    KEY ix_registration_reviewer (reviewed_by),
    FOREIGN KEY (reviewed_by) REFERENCES users(id),
    FOREIGN KEY (approved_user_id) REFERENCES users(id),
    CHECK ((state IN ('EMAIL_PENDING','PENDING_APPROVAL')) = (password_hash IS NOT NULL)),
    CHECK ((state = 'EMAIL_PENDING') = (email_verified_at IS NULL)),
    CHECK ((state IN ('APPROVED','REJECTED') AND reviewed_at IS NOT NULL AND reviewed_by IS NOT NULL)
        OR (state IN ('EMAIL_PENDING','PENDING_APPROVAL') AND reviewed_at IS NULL AND reviewed_by IS NULL)),
    CHECK ((state = 'APPROVED') = (approved_user_id IS NOT NULL)),
    CHECK (purge_after > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE account_otp_challenges (
    purpose ENUM('REGISTER','RESET_PASSWORD') NOT NULL,
    email VARCHAR(254) NOT NULL,
    generation BINARY(16) NOT NULL,
    flow_mac BINARY(32) NOT NULL,
    otp_mac BINARY(32) NULL,
    credential_mac BINARY(32) NULL,
    user_id BIGINT NULL,
    failed_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    state ENUM('SENDING','READY','FAILED','CONSUMED') NOT NULL,
    requested_at DATETIME(3) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    PRIMARY KEY (purpose, email),
    KEY ix_account_otp_expiry (expires_at),
    KEY ix_account_otp_user (user_id),
    FOREIGN KEY (user_id) REFERENCES users(id),
    CHECK (failed_attempts <= 5),
    CHECK (expires_at > requested_at),
    CHECK (state = 'FAILED' OR otp_mac IS NOT NULL),
    CHECK ((purpose = 'RESET_PASSWORD' AND user_id IS NOT NULL AND credential_mac IS NOT NULL)
        OR (purpose = 'REGISTER' AND user_id IS NULL AND credential_mac IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE account_otp_rate_limits (
    purpose ENUM('REGISTER','RESET_PASSWORD') NOT NULL,
    operation ENUM('SEND','VERIFY') NOT NULL,
    scope ENUM('EMAIL','IP') NOT NULL,
    subject_mac BINARY(32) NOT NULL,
    window_start DATETIME(3) NOT NULL,
    purge_after DATETIME(3) NOT NULL,
    used_count SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (purpose, operation, scope, subject_mac),
    KEY ix_account_otp_rate_purge (purge_after)
) ENGINE=InnoDB;
