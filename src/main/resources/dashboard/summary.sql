, ranked AS (
 SELECT p.*, ROW_NUMBER() OVER(PARTITION BY p.studentId ORDER BY (p.attemptStatus='IN_PROGRESS') DESC,p.attemptNumber DESC,p.attemptId DESC) priority
 FROM participant p
)
SELECT JSON_OBJECT('examId',e.id,'examTitle',e.title,'examStatus',e.status,
 'publicExam',CAST(IF(EXISTS(SELECT 1 FROM exam_public_assignments pa WHERE pa.exam_id=e.id),'true','false') AS JSON),
 'generatedAtUtc',CONCAT(REPLACE(UTC_TIMESTAMP(3),' ','T'),'Z'),
 'assignedStudentCount',(SELECT COUNT(*) FROM assigned),'notStartedStudentCount',COUNT(IF(attemptStatus='NOT_STARTED',1,NULL)),
 'inProgressStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS',1,NULL)),
 'submittedStudentCount',COUNT(IF(attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED'),1,NULL)),
 'forcedSubmittedStudentCount',COUNT(IF(attemptStatus='FORCED_SUBMITTED',1,NULL)),
 'warnedStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS' AND warningCount>0,1,NULL)),
 'disconnectedStudentCount',COUNT(IF(connectionStatus='DISCONNECTED',1,NULL)),
 'concurrentSessionStudentCount',COUNT(IF(activeSessionCount>1,1,NULL)),
 'totalAttemptCount',(SELECT COUNT(*) FROM attempt),'totalWarningCount',(SELECT COALESCE(SUM(n),0) FROM warnings))
 FROM exam e LEFT JOIN ranked p ON p.priority=1 GROUP BY e.id,e.title,e.status
