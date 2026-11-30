, camera_counts AS (
 SELECT v.attempt_id,COUNT(*) n,MAX(v.server_received_at) latest
 FROM exam e JOIN attempt a ON JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') IN ('OPTIONAL','REQUIRED')
 JOIN proctoring_events v ON v.attempt_id=a.id
 WHERE v.event_code IN ('NO_FACE','MULTIPLE_FACES')
 GROUP BY v.attempt_id
), camera_enriched AS (
 SELECT p.*,
 CASE WHEN COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode'),'OFF')='OFF' THEN 'OFF'
 WHEN p.attemptStatus='NOT_STARTED' THEN 'NOT_STARTED'
 WHEN p.connectionStatus<>'CONNECTED' OR p.activeSessionCount<>1 THEN 'UNKNOWN'
 WHEN cam.event_code='CAMERA_OFF' THEN 'NOT_STARTED'
 WHEN cam.event_code IS NULL OR cam.event_code IN ('HEARTBEAT_TIMEOUT','CONNECTION_LOST','SESSION_REVOKED','SESSION_EXPIRED','SESSION_ACCESS_CHANGED') THEN 'UNKNOWN' ELSE cam.event_code END webcamState,
 cam.server_received_at webcamReportedAt,
 COALESCE(cc.n,0) faceEventCount,
 cc.latest latestFaceAt
 FROM participant p CROSS JOIN exam e
 LEFT JOIN LATERAL (
  SELECT v.event_code,v.server_received_at FROM exam ex JOIN proctoring_events v ON v.attempt_id=p.attemptId
  WHERE JSON_VALUE(ex.policy_snapshot_json,'$.webcam.mode') IN ('OPTIONAL','REQUIRED')
  AND v.event_code IN ('CAMERA_READY','CAMERA_OFF','CAMERA_INTERRUPTED','AI_UNAVAILABLE','HEARTBEAT_TIMEOUT','CONNECTION_LOST','SESSION_REVOKED','SESSION_EXPIRED','SESSION_ACCESS_CHANGED')
  ORDER BY v.server_received_at DESC,v.id DESC LIMIT 1
 ) cam ON TRUE
 LEFT JOIN camera_counts cc ON cc.attempt_id=p.attemptId
), page_rows AS (SELECT * FROM camera_enriched p WHERE %s ORDER BY %s LIMIT ? OFFSET ?)
SELECT JSON_OBJECT('studentId',p.studentId,'studentCode',p.studentCode,'fullName',p.fullName,'attemptId',p.attemptId,
 'attemptNumber',p.attemptNumber,'attemptStatus',p.attemptStatus,'startedAt',p.startedAt,'deadlineAt',p.deadlineAt,'submittedAt',p.submittedAt,
 'totalQuestionCount',q.total,'answeredQuestionCount',q.answered,'progressPercent',COALESCE(ROUND(100*q.answered/NULLIF(q.total,0),2),0),
 'warningCount',p.warningCount,'latestWarningAt',p.latestWarningAt,'latestEventType',ev.event_code,'latestEventAt',ev.server_received_at,
 'webcamState',p.webcamState,'webcamReportedAt',p.webcamReportedAt,'faceEventCount',p.faceEventCount,'latestFaceAt',p.latestFaceAt,
 'warningThreshold',CAST(e.policy_snapshot_json->>'$.enforcement.warning_limit' AS UNSIGNED),
 'autoEnforcementEnabled',IF(e.policy_snapshot_json->>'$.enforcement.enabled'='1',TRUE,FALSE),
 'lastHeartbeatAt',p.lastHeartbeatAt,'activeSessionCount',p.activeSessionCount,'connectionStatus',p.connectionStatus,
 'concurrentSessionDetected',p.activeSessionCount>1,
 'rawScore',IF(p.gradedAt IS NOT NULL AND p.attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED'),p.rawScore,NULL),
 'penaltyScore',IF(p.gradedAt IS NOT NULL AND p.attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED'),p.penaltyScore,NULL),
 'finalScore',IF(p.gradedAt IS NOT NULL AND p.attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED'),p.finalScore,NULL),
 'forcedSubmissionReason',IF(p.attemptStatus='FORCED_SUBMITTED',p.submitReason,NULL),'forcedSubmittedAt',IF(p.attemptStatus='FORCED_SUBMITTED',p.submittedAt,NULL))
 FROM page_rows p CROSS JOIN exam e JOIN LATERAL (
 SELECT COUNT(*) total,COUNT(IF(EXISTS(SELECT 1 FROM attempt_answers ans JOIN attempt_answer_choices ch ON ch.answer_id=ans.id
 JOIN attempt_option_orders opt ON opt.attempt_question_id=aq.id AND opt.option_id=ch.option_id WHERE ans.attempt_question_id=aq.id),1,NULL)) answered
 FROM attempt_questions aq WHERE aq.attempt_id=p.attemptId) q ON TRUE
 LEFT JOIN LATERAL (
 SELECT v.event_code,v.server_received_at FROM proctoring_events v WHERE v.attempt_id=p.attemptId ORDER BY v.server_received_at DESC,v.id DESC LIMIT 1
 ) ev ON TRUE
 ORDER BY %s
