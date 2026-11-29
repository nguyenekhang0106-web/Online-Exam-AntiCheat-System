CREATE TABLE exam_public_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    exam_id BIGINT NOT NULL,
    opens_at DATETIME(3) NOT NULL,
    closes_at DATETIME(3) NOT NULL,
    max_attempts_override SMALLINT NULL,
    assigned_by BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uq_exam_public_assignments_1 UNIQUE (exam_id),
    CONSTRAINT fk_exam_public_assignments_1 FOREIGN KEY (exam_id)
        REFERENCES exams (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    INDEX ix_exam_public_assignments_2 (assigned_by),
    CONSTRAINT fk_exam_public_assignments_3 FOREIGN KEY (assigned_by)
        REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_exam_public_assignments_1 CHECK (closes_at > opens_at),
    CONSTRAINT ck_exam_public_assignments_2 CHECK (max_attempts_override IS NULL OR max_attempts_override >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE exam_class_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    exam_id BIGINT NOT NULL,
    class_id BIGINT NOT NULL,
    opens_at DATETIME(3) NOT NULL,
    closes_at DATETIME(3) NOT NULL,
    max_attempts_override SMALLINT NULL,
    assigned_by BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uq_exam_class_assignments_1 UNIQUE (exam_id, class_id),
    INDEX ix_exam_class_assignments_1 (class_id, opens_at, closes_at),
    CONSTRAINT fk_exam_class_assignments_1 FOREIGN KEY (exam_id)
        REFERENCES exams (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_exam_class_assignments_2 FOREIGN KEY (class_id)
        REFERENCES classes (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    INDEX ix_exam_class_assignments_2 (assigned_by),
    CONSTRAINT fk_exam_class_assignments_3 FOREIGN KEY (assigned_by)
        REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_exam_class_assignments_1 CHECK (closes_at > opens_at),
    CONSTRAINT ck_exam_class_assignments_2 CHECK (max_attempts_override IS NULL OR max_attempts_override >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
    