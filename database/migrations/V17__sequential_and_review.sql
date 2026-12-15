-- V16 -> V17. No release is implied for existing exams.
ALTER TABLE exams DROP CHECK ck_exams_7,
    MODIFY answer_release_mode VARCHAR(48) NOT NULL DEFAULT 'NEVER',
    ADD CONSTRAINT ck_exams_release_v17 CHECK (answer_release_mode IN
        ('NEVER','AFTER_SUBMIT','AFTER_ATTEMPTS_EXHAUSTED','AFTER_CLOSE','AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE','MANUAL'));
ALTER TABLE exam_attempts ADD COLUMN current_position INT NOT NULL DEFAULT 1,
    ADD CONSTRAINT ck_attempt_position CHECK (current_position > 0);
CREATE TABLE exam_answer_publications (
    exam_id BIGINT NOT NULL PRIMARY KEY,
    published_by BIGINT NOT NULL,
    published_at DATETIME(3) NOT NULL,
    FOREIGN KEY (exam_id) REFERENCES exams(id),
    FOREIGN KEY (published_by) REFERENCES users(id)
) ENGINE=InnoDB;
CREATE TABLE exam_question_explanations (
    exam_question_id BIGINT NOT NULL PRIMARY KEY,
    explanation TEXT NOT NULL,
    FOREIGN KEY (exam_question_id) REFERENCES exam_questions(id) ON DELETE CASCADE
) ENGINE=InnoDB;
