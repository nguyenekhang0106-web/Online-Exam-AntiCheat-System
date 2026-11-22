-- Chỉ dùng trên MySQL local. Mở tab Workbench riêng, chạy toàn bộ file (Ctrl+Shift+Enter).
-- Điều kiện: online_exam_dev đã có V1–V8 và dữ liệu DEV_TEACHER, DEV_STUDENT, WEB101, DEV_WEB.
-- Không chạy đồng thời hai bản script. Dữ liệu mẫu được ghi trong một transaction.
USE online_exam_dev;
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS seed_web101_exam_preview_v1()
SQL SECURITY INVOKER
demo: BEGIN
    DECLARE teacher, student, subject_key, offering, topic, bank, question_key, version_key BIGINT;
    DECLARE fixed_exam, random_exam, draft_exam BIGINT;
    DECLARE run_at DATETIME(3);
    DECLARE items, item JSON;
    DECLARE i, j INT DEFAULT 0;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    SET subject_key = (SELECT id FROM subjects WHERE subject_code='WEB101' AND status='ACTIVE' FOR UPDATE);
    SET teacher = (SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
                   WHERE u.user_code='DEV_TEACHER' AND u.status='ACTIVE' AND r.role_code='TEACHER');
    SET student = (SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
                   WHERE u.user_code='DEV_STUDENT' AND u.status='ACTIVE' AND r.role_code='STUDENT');
    SET offering = (SELECT o.id FROM course_offerings o JOIN classes c ON c.id=o.class_id
                    JOIN course_enrollments n ON n.offering_id=o.id
                    WHERE o.subject_id=subject_key AND o.teacher_id=teacher AND c.class_code='DEV_WEB'
                      AND o.academic_year='2026-2027' AND o.semester='1' AND o.status='ACTIVE'
                      AND n.student_id=student AND n.status='ENROLLED');
    IF offering IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Thiếu tài khoản DEV, môn WEB101 hoặc ghi danh DEV_WEB học kỳ 1 năm 2026-2027.';
    END IF;
    IF EXISTS (SELECT 1 FROM topics WHERE subject_id=subject_key AND topic_code='DEMO_WEB_PREVIEW_V1') THEN
        COMMIT;
        SELECT 'Gói demo đã tồn tại. Giữ nguyên dữ liệu và lịch đã đặt.' AS ket_qua;
        LEAVE demo;
    END IF;

    SET run_at=UTC_TIMESTAMP(3);
    INSERT INTO topics(subject_id,topic_code,topic_name,display_order)
    VALUES(subject_key,'DEMO_WEB_PREVIEW_V1','Ôn tập Công nghệ Web',10);
    SET topic=LAST_INSERT_ID();
    INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,
                      selection_mode,question_count,result_release_mode,shuffle_options)
    VALUES(subject_key,teacher,'[Demo] Kiểm tra Web cơ bản',20,3,50,'FIXED',NULL,'IMMEDIATE',1);
    SET fixed_exam=LAST_INSERT_ID();
    INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,
                      selection_mode,question_count,result_release_mode,shuffle_options)
    VALUES(subject_key,teacher,'[Demo] Kiểm tra tổng hợp Web',30,2,60,'RANDOM_PER_ATTEMPT',15,'IMMEDIATE',1);
    SET random_exam=LAST_INSERT_ID();
    INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage)
    VALUES(subject_key,teacher,'[Demo] Đề nháp JSP và JDBC',15,1,50);
    SET draft_exam=LAST_INSERT_ID();

    -- Mỗi dòng gồm nội dung, đáp án đúng, ba phương án nhiễu.
    SET items=JSON_ARRAY(
        JSON_ARRAY('Sau khi nhận HTTP 404, trình duyệt biết điều gì?', 'Máy chủ không tìm thấy tài nguyên yêu cầu', 'Máy chủ đã tạo tài nguyên', 'Yêu cầu thiếu mật khẩu', 'Nội dung đã được chuyển vĩnh viễn'),
        JSON_ARRAY('Mã HTTP nào phù hợp khi tạo tài nguyên thành công?', '201', '204', '301', '404'),
        JSON_ARRAY('Thành phần nào của URL bắt đầu sau dấu hỏi?', 'Query string', 'Tên miền', 'Scheme', 'Fragment'),
        JSON_ARRAY('Header nào mô tả kiểu dữ liệu của phần thân phản hồi?', 'Content-Type', 'Host', 'Accept-Language', 'Location'),
        JSON_ARRAY('Khi trả về HTTP 303 sau khi xử lý form, server dùng header nào để chỉ URL tiếp theo?', 'Location', 'Cookie', 'Content-Length', 'Origin'),
        JSON_ARRAY('Phương thức nào phù hợp để xem danh sách đề thi?', 'GET', 'DELETE', 'PATCH', 'CONNECT'),
        JSON_ARRAY('HTML nào cho phép chọn nhiều đáp án độc lập?', 'input type=checkbox', 'input type=radio cùng tên', 'input type=hidden', 'textarea readonly'),
        JSON_ARRAY('Thuộc tính nào của ô nhập liệu trở thành tên tham số khi gửi form HTML?', 'name', 'class', 'placeholder', 'title'),
        JSON_ARRAY('Để liên kết nhãn với một ô nhập theo id, dùng thuộc tính nào của label?', 'for', 'value', 'alt', 'href'),
        JSON_ARRAY('CSS media query nào áp dụng khi viewport rộng tối đa 600 px?', '(max-width: 600px)', '(min-width: 600px)', '(width: 601px)', '(min-height: 600px)'),
        JSON_ARRAY('Đơn vị CSS nào dựa vào kích thước chữ của phần tử gốc?', 'rem', 'vh', 'vw', 'cm'),
        JSON_ARRAY('Trình duyệt lưu dữ liệu nào chỉ cho phiên của một tab và cùng origin?', 'sessionStorage', 'localStorage', 'Cơ sở dữ liệu MySQL', 'ServletContext'),
        JSON_ARRAY('Trong MVC, lớp nào nhận HTTP request và chọn View?', 'Controller', 'DAO', 'JDBC driver', 'Java Bean'),
        JSON_ARRAY('Servlet đọc tham số từ form bằng phương thức nào?', 'getParameter', 'getRequestURI', 'getMethod', 'getContextPath'),
        JSON_ARRAY('Để chuyển dữ liệu từ Servlet tới JSP trong cùng request, dùng gì?', 'request.setAttribute', 'response.setStatus', 'session.invalidate', 'response.resetBuffer'),
        JSON_ARRAY('Trang JSP đặt trong WEB-INF được hiển thị cho người dùng bằng cách nào?', 'Servlet forward bằng RequestDispatcher', 'Truy cập trực tiếp URL của JSP', 'Đổi phương thức GET thành HEAD', 'Mở cổng MySQL'),
        JSON_ARRAY('Đối tượng nào giữ trạng thái đăng nhập qua nhiều request của một người dùng?', 'HttpSession', 'HttpServletResponse', 'ResultSet', 'PreparedStatement'),
        JSON_ARRAY('Maven packaging nào phù hợp để deploy JSP/Servlet lên Tomcat?', 'war', 'pom', 'ear', 'rar'),
        JSON_ARRAY('Interface JDBC nào dùng để gắn giá trị vào dấu hỏi trong SQL?', 'PreparedStatement', 'DatabaseMetaData', 'ResultSetMetaData', 'Driver'),
        JSON_ARRAY('Phương thức JDBC nào thực thi SELECT và trả về ResultSet?', 'executeQuery', 'executeUpdate', 'commit', 'rollback'),
        JSON_ARRAY('Khi một bước trong transaction thất bại, thao tác nào hủy các thay đổi chưa commit?', 'rollback', 'commit', 'createStatement', 'getCatalog'),
        JSON_ARRAY('Hai DAO tham gia cùng một transaction JDBC cần dùng chung gì?', 'Connection', 'ResultSet', 'Đối tượng Servlet', 'HttpServletResponse'),
        JSON_ARRAY('Ràng buộc nào bảo đảm mỗi lựa chọn thuộc về một phiên bản câu hỏi tồn tại?', 'FOREIGN KEY', 'ORDER BY', 'LIMIT', 'DISTINCT'),
        JSON_ARRAY('Trong SQL, mệnh đề nào sắp câu hỏi theo thứ tự hiển thị?', 'ORDER BY', 'GROUP BY', 'HAVING', 'UNION')
    );
    WHILE i < JSON_LENGTH(items) DO
        IF i IN (0,12) THEN
            INSERT INTO question_banks(subject_id,owner_id,bank_name,visibility)
            VALUES(subject_key,teacher,IF(i=0,'[Demo] HTTP và giao diện Web','[Demo] Servlet, JSP và JDBC'),'PRIVATE');
            SET bank=LAST_INSERT_ID();
        END IF;
        SET item=JSON_EXTRACT(items,CONCAT('$[',i,']'));
        INSERT INTO questions(bank_id,topic_id,author_id,question_type,difficulty,status)
        VALUES(bank,topic,teacher,'SINGLE_CHOICE',IF(i<12,'EASY','MEDIUM'),'PUBLISHED');
        SET question_key=LAST_INSERT_ID();
        INSERT INTO question_versions(question_id,version_no,content,default_points,created_by)
        VALUES(question_key,1,JSON_UNQUOTE(JSON_EXTRACT(item,'$[0]')),1,teacher);
        SET version_key=LAST_INSERT_ID();
        SET j=0;
        WHILE j<4 DO
            INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order)
            VALUES(version_key,JSON_UNQUOTE(JSON_EXTRACT(item,CONCAT('$[',j+1,']'))),j=0,1+MOD(i+j,4));
            SET j=j+1;
        END WHILE;
        INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(random_exam,version_key,1,i+1);
        IF i<12 THEN
            INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(fixed_exam,version_key,1,i+1);
        ELSEIF i<18 THEN
            INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(draft_exam,version_key,1,i-11);
        END IF;
        SET i=i+1;
    END WHILE;

    INSERT INTO exam_course_assignments(exam_id,offering_id,opens_at,closes_at,assigned_by)
    VALUES(fixed_exam,offering,run_at-INTERVAL 10 MINUTE,run_at+INTERVAL 7 DAY,teacher),
          (random_exam,offering,run_at+INTERVAL 1 DAY,run_at+INTERVAL 8 DAY,teacher);
    -- Snapshot của hai đề mới dùng cấu hình mặc định, không gắn mẫu giám sát.
    UPDATE exams e SET status='PUBLISHED',published_at=UTC_TIMESTAMP(3),
        policy_snapshot_json=JSON_OBJECT('duration_minutes',e.duration_minutes,'max_attempts',e.max_attempts,
            'pass_percentage',e.pass_percentage,'grading_policy',e.grading_policy,'attempt_score_policy',e.attempt_score_policy,
            'result_release_mode',e.result_release_mode,'answer_release_mode',e.answer_release_mode,
            'shuffle_questions',e.shuffle_questions,'shuffle_options',e.shuffle_options,'policy_id',NULL,'policy_name',NULL,
            'require_fullscreen',NULL,'warn_on_focus_loss',NULL,'detect_paste',NULL,'max_tab_switches',NULL,
            'max_fullscreen_exits',NULL,'max_parallel_sessions',NULL,'require_camera',NULL)
    WHERE e.id IN (fixed_exam,random_exam);
    COMMIT;
    SELECT e.title,e.status,e.selection_mode,e.question_count,
           (SELECT COUNT(*) FROM exam_questions q WHERE q.exam_id=e.id) AS so_cau_nguon,
           a.opens_at AS mo_luc_utc,a.closes_at AS dong_luc_utc
    FROM exams e LEFT JOIN exam_course_assignments a ON a.exam_id=e.id
    WHERE e.id IN (fixed_exam,random_exam,draft_exam) ORDER BY e.id;
END$$
DELIMITER ;
CALL seed_web101_exam_preview_v1();
DROP PROCEDURE seed_web101_exam_preview_v1;
