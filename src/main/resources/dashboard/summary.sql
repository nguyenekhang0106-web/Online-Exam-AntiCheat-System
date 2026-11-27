SELECT JSON_OBJECT('examId',e.id,'examTitle',e.title,'examStatus',e.status,'generatedAtUtc',CONCAT(REPLACE(UTC_TIMESTAMP(3),' ','T'),'Z'),
 'assignedStudentCount',(SELECT COUNT(*) FROM assigned),'notStartedStudentCount',COUNT(IF(attemptStatus='NOT_STARTED',1,NULL)),
 'inProgressStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS',1,NULL)),
 'submittedStudentCount',COUNT(IF(attemptStatus IN ('SUBMITTED','AUTO_SUBMITTED'),1,NULL)),
 'forcedSubmittedStudentCount',COUNT(IF(attemptStatus='FORCED_SUBMITTED',1,NULL)),
 'warnedStudentCount',COUNT(IF(attemptStatus='IN_PROGRESS' AND warningCount>0,1,NULL)),
 'disconnectedStudentCount',COUNT(IF(connectionStatus='DISCONNECTED',1,NULL)),
 'concurrentSessionStudentCount',COUNT(IF(activeSessionCount>1,1,NULL)),
 'totalAttemptCount',(SELECT COUNT(*) FROM attempt),'totalWarningCount',(SELECT COALESCE(SUM(n),0) FROM warnings))
 FROM exam e LEFT JOIN participant p ON p.priority=1 GROUP BY e.id,e.title,e.status
