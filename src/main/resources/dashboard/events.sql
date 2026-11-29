SELECT JSON_OBJECT('eventId',v.id,'attemptId',p.attemptId,'studentId',p.studentId,'studentName',p.fullName,
 'eventType',v.event_code,'source',v.detail_json->>'$.source','severity',v.severity,'serverAcceptedAt',v.server_received_at,
 'reviewStatus',(SELECT r.decision FROM violation_reviews r WHERE r.related_event_id=v.id AND r.attempt_id=v.attempt_id ORDER BY r.reviewed_at DESC,r.id DESC LIMIT 1),
 'warningId',w.id,'triggeredForcedSubmission',IF(a.trigger_warning_id=w.id,TRUE,FALSE))
 FROM attempt a STRAIGHT_JOIN proctoring_events v ON v.attempt_id=a.id JOIN participant p ON p.attemptId=v.attempt_id
 LEFT JOIN proctoring_warnings w ON w.source_event_id=v.id WHERE %s ORDER BY %s LIMIT ? OFFSET ?
