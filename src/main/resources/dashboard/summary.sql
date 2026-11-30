, ranked AS (
 SELECT p.*, ROW_NUMBER() OVER(PARTITION BY p.studentId ORDER BY (p.attemptStatus='IN_PROGRESS') DESC,p.attemptNumber DESC,p.attemptId DESC) priority
 FROM participant p
)
SELECT JSON_OBJECT('examId',e.id,'examTitle',e.title,'examStatus',e.status,
 'publicExam',CAST(IF(EXISTS(SELECT 1 FROM exam_public_assignments pa WHERE pa.exam_id=e.id),'true','false') AS JSON),
 'liveCameraEnabled',CAST(IF(ANY_VALUE(JSON_VALUE(e.policy_snapshot_json,'$.webcam.live'))='1' AND ANY_VALUE(JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode')) IN ('OPTIONAL','REQUIRED'),'true','false') AS JSON),
 'webcamMode',COALESCE(ANY_VALUE(JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode')),'OFF'),
 'generatedAtUtc',CONCAT(REPLACE(UTC_TIMESTAMP(3),' ','T'),'Z'),
 'assignedStudentCount',(SELECT COUNT(*) FROM assigned),'notStartedStudentCount',COUNT(IF(attemptStatus='NOT_STARTED',1,NULL)),
 'inProgressStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS',1,NULL)),
 'submittedStudentCount',COUNT(IF(attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED'),1,NULL)),
 'forcedSubmittedStudentCount',COUNT(IF(attemptStatus='FORCED_SUBMITTED',1,NULL)),
 'warnedStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS' AND warningCount>0,1,NULL)),
 'disconnectedStudentCount',COUNT(IF(connectionStatus='DISCONNECTED',1,NULL)),
 'concurrentSessionStudentCount',COUNT(IF(activeSessionCount>1,1,NULL)),
 'readyCameraCount',COUNT(IF(cam.event_code='CAMERA_READY',1,NULL)),
 'totalAttemptCount',(SELECT COUNT(*) FROM attempt),'totalWarningCount',(SELECT COALESCE(SUM(n),0) FROM warnings))
 FROM exam e LEFT JOIN ranked p ON p.priority=1
 LEFT JOIN LATERAL (
  SELECT v.event_code FROM proctoring_events v
  WHERE JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') IN ('OPTIONAL','REQUIRED')
  AND p.attemptStatus='IN_PROGRESS' AND p.connectionStatus='CONNECTED' AND p.activeSessionCount=1
  AND v.attempt_id=p.attemptId
  AND v.event_code IN ('CAMERA_READY','CAMERA_OFF','CAMERA_INTERRUPTED','AI_UNAVAILABLE','HEARTBEAT_TIMEOUT','CONNECTION_LOST','SESSION_REVOKED','SESSION_EXPIRED','SESSION_ACCESS_CHANGED')
  ORDER BY v.server_received_at DESC,v.id DESC LIMIT 1
 ) cam ON TRUE
 GROUP BY e.id,e.title,e.status
