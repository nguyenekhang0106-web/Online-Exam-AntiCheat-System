, page_rows AS (SELECT * FROM participant p WHERE %s ORDER BY %s LIMIT ? OFFSET ?)
SELECT JSON_OBJECT('studentId',p.studentId,'studentCode',p.studentCode,'fullName',p.fullName,'attemptId',p.attemptId,
 'attemptNumber',p.attemptNumber,'attemptStatus',p.attemptStatus,'startedAt',p.startedAt,'deadlineAt',p.deadlineAt,'submittedAt',p.submittedAt,
 'totalQuestionCount',q.total,'answeredQuestionCount',q.answered,'progressPercent',COALESCE(ROUND(100*q.answered/NULLIF(q.total,0),2),0),
 'warningCount',p.warningCount,'latestWarningAt',p.latestWarningAt,'latestEventType',ev.event_code,'latestEventAt',ev.server_received_at,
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
 LEFT JOIN proctoring_events ev ON ev.id=(SELECT v.id FROM proctoring_events v WHERE v.attempt_id=p.attemptId ORDER BY v.server_received_at DESC,v.id DESC LIMIT 1)
 ORDER BY %s
