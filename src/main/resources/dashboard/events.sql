, event_page AS (
 SELECT v.id,p.attemptId,p.studentId,p.fullName,p.attemptStatus,p.warningCount,v.event_code,v.detail_json->>'$.source' source,v.severity,v.server_received_at,w.id warningId,a.trigger_warning_id
 FROM attempt a STRAIGHT_JOIN proctoring_events v ON v.attempt_id=a.id JOIN participant p ON p.attemptId=v.attempt_id
 LEFT JOIN proctoring_warnings w ON w.source_event_id=v.id WHERE %s ORDER BY %s LIMIT ? OFFSET ?
)
, event_counts AS (
 SELECT keys_in_page.attemptId,keys_in_page.event_code,COUNT(*) observations
 FROM (SELECT DISTINCT attemptId,event_code FROM event_page) keys_in_page
 JOIN proctoring_events v ON v.attempt_id=keys_in_page.attemptId AND v.event_code=keys_in_page.event_code
 GROUP BY keys_in_page.attemptId,keys_in_page.event_code
)
SELECT JSON_OBJECT('eventId',ep.id,'attemptId',ep.attemptId,'studentId',ep.studentId,'studentName',ep.fullName,
 'eventType',ep.event_code,'source',ep.source,'severity',ep.severity,'serverAcceptedAt',ep.server_received_at,
 'attemptStatus',ep.attemptStatus,'observations',ec.observations,
 'hasEvidence',EXISTS(SELECT 1 FROM proctoring_evidence x WHERE x.event_id=ep.id AND x.deleted_at IS NULL AND x.expires_at>UTC_TIMESTAMP(3)),
 'reviewStatus',(SELECT r.decision FROM violation_reviews r WHERE r.related_event_id=ep.id AND r.attempt_id=ep.attemptId ORDER BY r.reviewed_at DESC,r.id DESC LIMIT 1),
 'warningId',ep.warningId,'triggeredForcedSubmission',IF(ep.trigger_warning_id=ep.warningId,TRUE,FALSE))
 FROM event_page ep JOIN event_counts ec ON ec.attemptId=ep.attemptId AND ec.event_code=ep.event_code
 ORDER BY %s
