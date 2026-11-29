WITH exam AS (SELECT * FROM exams WHERE id=? AND created_by=?),
attempt AS (SELECT a.* FROM exam_attempts a JOIN exam e ON e.id=a.exam_id),
assigned AS (
 SELECT p.student_id FROM exam_student_assignments p JOIN exam e ON e.id=p.exam_id
 UNION SELECT n.student_id FROM exam e STRAIGHT_JOIN exam_course_assignments p ON p.exam_id=e.id
 STRAIGHT_JOIN course_offerings o ON o.id=p.offering_id AND o.subject_id=e.subject_id AND o.status='ACTIVE'
 STRAIGHT_JOIN course_enrollments n ON n.offering_id=o.id AND n.status='ENROLLED'
 UNION SELECT m.student_id FROM exam e STRAIGHT_JOIN exam_class_assignments p ON p.exam_id=e.id
 STRAIGHT_JOIN classes c ON c.id=p.class_id AND c.status='ACTIVE'
 STRAIGHT_JOIN class_students m ON m.class_id=c.id AND m.status='ACTIVE'
 UNION SELECT u.id FROM exam_public_assignments p JOIN exam e ON e.id=p.exam_id
 JOIN users u ON u.status='ACTIVE' JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id AND r.role_code='STUDENT'
), roster AS (SELECT student_id FROM assigned UNION SELECT student_id FROM attempt),
warnings AS (SELECT w.attempt_id,COUNT(*) n,MAX(w.created_at) latest FROM attempt a STRAIGHT_JOIN proctoring_warnings w ON w.attempt_id=a.id GROUP BY w.attempt_id),
sessions AS (
 SELECT s.attempt_id,MAX(s.last_seen_at) lastHeartbeatAt,
 SUM(s.closed_at IS NULL AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 90 SECOND AND l.id IS NOT NULL) activeSessionCount
 FROM attempt a STRAIGHT_JOIN attempt_sessions s ON s.attempt_id=a.id
 LEFT JOIN login_sessions l ON s.closed_at IS NULL AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 90 SECOND
 AND l.user_id=a.student_id AND s.session_token_hash=SHA2(CONCAT(a.id,':',l.session_hash),256)
 AND l.revoked_at IS NULL AND l.expires_at>UTC_TIMESTAMP(3) AND l.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE
 AND EXISTS(SELECT 1 FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE u.id=l.user_id AND u.status='ACTIVE' AND r.role_code='STUDENT')
 GROUP BY s.attempt_id
), participant AS (
 SELECT u.id studentId,u.user_code studentCode,u.full_name fullName,a.id attemptId,a.attempt_no attemptNumber,
 COALESCE(a.status,'NOT_STARTED') attemptStatus,a.started_at startedAt,a.deadline_at deadlineAt,a.submitted_at submittedAt,
 a.raw_score rawScore,a.penalty_score penaltyScore,a.total_score finalScore,a.graded_at gradedAt,a.submit_reason submitReason,
 COALESCE(w.n,0) warningCount,w.latest latestWarningAt,s.lastHeartbeatAt,
 IF(a.status='IN_PROGRESS' AND a.deadline_at>UTC_TIMESTAMP(3),COALESCE(s.activeSessionCount,0),0) activeSessionCount,
 CASE WHEN a.id IS NULL OR a.status<>'IN_PROGRESS' OR a.deadline_at<=UTC_TIMESTAMP(3) THEN 'NOT_APPLICABLE'
 WHEN s.lastHeartbeatAt IS NULL THEN 'UNKNOWN' WHEN s.activeSessionCount>0 THEN 'CONNECTED' ELSE 'DISCONNECTED' END connectionStatus
 FROM roster r JOIN users u ON u.id=r.student_id LEFT JOIN attempt a ON a.student_id=u.id
 LEFT JOIN warnings w ON w.attempt_id=a.id LEFT JOIN sessions s ON s.attempt_id=a.id
)
