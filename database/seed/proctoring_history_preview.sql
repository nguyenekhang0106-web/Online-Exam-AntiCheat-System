-- Workbench: mở tab riêng trên MySQL LOCAL, chạy toàn bộ file bằng Ctrl+Shift+Enter.
-- Cần schema V10 trở lên và tài khoản/môn development. Đổi mã ở cuối nếu cần.
USE online_exam_dev;
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS seed_proctoring_history_preview_v1(
    IN teacher_code VARCHAR(30), IN student_code VARCHAR(30), IN course_code VARCHAR(30))
SQL SECURITY INVOKER
demo: BEGIN
    DECLARE teacher_key, student_key, subject_key, exam_key, attempt_key BIGINT;
    DECLARE bank_key, question_key, version_key, option_key, item_key, paper_item, answer_key BIGINT;
    DECLARE trigger_event, notification_key, timeout_event, review_key BIGINT;
    DECLARE t DATETIME(3);
    DECLARE demo_title VARCHAR(200) DEFAULT '[Demo GS01] Giám sát bài thi Web';
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;

    START TRANSACTION;
    SET teacher_key=(SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id=u.id
        JOIN roles r ON r.id=ur.role_id WHERE u.user_code=teacher_code AND u.status='ACTIVE' AND r.role_code='TEACHER' FOR UPDATE);
    SET student_key=(SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id=u.id
        JOIN roles r ON r.id=ur.role_id WHERE u.user_code=student_code AND u.status='ACTIVE' AND r.role_code='STUDENT');
    SET subject_key=(SELECT id FROM subjects WHERE subject_code=course_code AND status='ACTIVE');
    IF teacher_key IS NULL OR student_key IS NULL OR subject_key IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Kiểm tra mã giảng viên, mã sinh viên, vai trò ACTIVE và mã môn ở cuối file.';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='proctoring_warnings') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Thiếu bảng proctoring_warnings (V10). Chưa ghi dữ liệu.';
    END IF;
    IF EXISTS(SELECT 1 FROM exams WHERE created_by=teacher_key AND title=demo_title) THEN
        COMMIT;
        SELECT 'Đề demo đã tồn tại. Không thêm bản ghi.' AS ket_qua;
        LEAVE demo;
    END IF;

    SET t=UTC_TIMESTAMP(3)-INTERVAL 15 MINUTE;
    INSERT INTO question_banks(subject_id,owner_id,bank_name,visibility)
        VALUES(subject_key,teacher_key,'[Demo GS01] Câu hỏi giám sát','PRIVATE');
    SET bank_key=LAST_INSERT_ID();
    INSERT INTO questions(bank_id,author_id,question_type,difficulty,status)
        VALUES(bank_key,teacher_key,'SINGLE_CHOICE','EASY','PUBLISHED');
    SET question_key=LAST_INSERT_ID();
    INSERT INTO question_versions(question_id,version_no,content,default_points,created_by)
        VALUES(question_key,1,'HTTP dùng phương thức nào để đọc tài nguyên?',10,teacher_key);
    SET version_key=LAST_INSERT_ID();
    INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order)
        VALUES(version_key,'GET',1,1);
    SET option_key=LAST_INSERT_ID();
    INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order)
        VALUES(version_key,'DELETE',0,2);
    INSERT INTO exams(subject_id,created_by,title,duration_minutes,pass_percentage,status,created_at,published_at,policy_snapshot_json)
        VALUES(subject_key,teacher_key,demo_title,15,50,'CLOSED',t-INTERVAL 2 DAY,t-INTERVAL 1 DAY,
            JSON_OBJECT('policy_name','[Demo GS01] Theo dõi ẩn trang','warn_on_focus_loss',1,'max_tab_switches',2));
    SET exam_key=LAST_INSERT_ID();
    INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(exam_key,version_key,10,1);
    SET item_key=LAST_INSERT_ID();
    INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,submitted_at,graded_at,
                              status,submit_reason,total_score,max_score,percentage,passed)
        VALUES(exam_key,student_key,1,t,t+INTERVAL 15 MINUTE,t+INTERVAL 9 MINUTE,t+INTERVAL 9 MINUTE,
               'SUBMITTED','STUDENT_SUBMIT',10,10,100,1);
    SET attempt_key=LAST_INSERT_ID();
    INSERT INTO attempt_questions(attempt_id,exam_question_id,display_order,points_snapshot) VALUES(attempt_key,item_key,1,10);
    SET paper_item=LAST_INSERT_ID();
    INSERT INTO attempt_option_orders(attempt_question_id,option_id,display_order)
        SELECT paper_item,id,display_order FROM question_version_options WHERE question_version_id=version_key;
    INSERT INTO attempt_answers(attempt_question_id,last_saved_at,graded_at,awarded_points,is_correct)
        VALUES(paper_item,t+INTERVAL 8 MINUTE,t+INTERVAL 9 MINUTE,10,1);
    SET answer_key=LAST_INSERT_ID();
    INSERT INTO attempt_answer_choices(answer_id,option_id,selected_at) VALUES(answer_key,option_key,t+INTERVAL 8 MINUTE);

    INSERT INTO proctoring_events(attempt_id,event_code,severity,client_event_id,client_occurred_at,server_received_at,detail_json)
        SELECT attempt_key,x.code,'INFO',UUID(),t+INTERVAL x.m MINUTE,t+INTERVAL x.m MINUTE,JSON_OBJECT('source','BROWSER')
        FROM (SELECT 1 m,'TAB_HIDDEN' code UNION ALL SELECT 2,'WINDOW_BLUR' UNION ALL SELECT 3,'TAB_HIDDEN') x;
    INSERT INTO proctoring_events(attempt_id,event_code,severity,client_event_id,client_occurred_at,server_received_at,detail_json)
        VALUES(attempt_key,'TAB_HIDDEN','INFO',UUID(),t+INTERVAL 4 MINUTE,t+INTERVAL 4 MINUTE,JSON_OBJECT('source','BROWSER'));
    SET trigger_event=LAST_INSERT_ID();
    INSERT INTO notifications(recipient_id,type,title,body,link_path,created_at)
        VALUES(student_key,'PROCTORING_WARNING','Nhắc nhở trong lượt thi','[Demo GS01] Đã ẩn trang 3 lần, vượt giới hạn 2 lần.',
               '/student/proctoring/warnings',t+INTERVAL 4 MINUTE);
    SET notification_key=LAST_INSERT_ID();
    INSERT INTO proctoring_warnings(attempt_id,rule_code,source_event_id,observed_count,applied_limit,notification_id,created_at,displayed_at)
        VALUES(attempt_key,'TAB_HIDDEN',trigger_event,3,2,notification_key,t+INTERVAL 4 MINUTE,t+INTERVAL 4 MINUTE);
    INSERT INTO proctoring_events(attempt_id,event_code,severity,server_received_at,detail_json)
        VALUES(attempt_key,'HEARTBEAT_TIMEOUT','INFO',t+INTERVAL 6 MINUTE,JSON_OBJECT('source','DERIVED'));
    SET timeout_event=LAST_INSERT_ID();
    INSERT INTO proctoring_events(attempt_id,event_code,severity,server_received_at,detail_json)
        VALUES(attempt_key,'CONNECTION_RESTORED','INFO',t+INTERVAL 7 MINUTE,JSON_OBJECT('source','SERVER'));
    INSERT INTO violation_reviews(attempt_id,related_event_id,reviewer_id,decision,reason,reviewed_at)
        VALUES(attempt_key,timeout_event,teacher_key,'FALSE_POSITIVE','[Demo GS01] Mạng gián đoạn, sinh viên đã kết nối lại.',t+INTERVAL 10 MINUTE);
    SET review_key=LAST_INSERT_ID();
    INSERT INTO audit_logs(actor_user_id,action_code,target_type,target_id,created_at)
        VALUES(teacher_key,'REVIEW_CREATED','violation_reviews',review_key,t+INTERVAL 10 MINUTE);
    COMMIT;
END$$
DELIMITER ;

SET @demo_teacher='DEV_TEACHER', @demo_student='DEV_STUDENT', @demo_subject='WEB101';
CALL seed_proctoring_history_preview_v1(@demo_teacher,@demo_student,@demo_subject);
DROP PROCEDURE IF EXISTS seed_proctoring_history_preview_v1;

SELECT a.id AS id_luot_thi, u.user_code AS giang_vien, s.user_code AS sinh_vien,
       p.server_received_at AS thoi_diem_utc,p.event_code AS su_kien,p.detail_json->>'$.source' AS nguon,
       w.id AS id_canh_bao,r.decision AS quyet_dinh
FROM exams e JOIN users u ON u.id=e.created_by JOIN exam_attempts a ON a.exam_id=e.id
JOIN users s ON s.id=a.student_id JOIN proctoring_events p ON p.attempt_id=a.id
LEFT JOIN proctoring_warnings w ON w.source_event_id=p.id
LEFT JOIN violation_reviews r ON r.related_event_id=p.id AND r.attempt_id=a.id
WHERE e.title='[Demo GS01] Giám sát bài thi Web' AND u.user_code=@demo_teacher
ORDER BY p.server_received_at,p.id;
