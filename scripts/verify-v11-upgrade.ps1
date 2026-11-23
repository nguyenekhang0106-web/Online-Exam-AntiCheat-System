param([Parameter(Mandatory=$true)][string]$Mysql)
$ErrorActionPreference='Stop'
$client=@('--no-defaults','--host=127.0.0.1','--port=13367','--protocol=tcp','--user=root','--batch','--skip-column-names')
$actual=& $Mysql @client -e 'SELECT @@datadir'
if($LASTEXITCODE){throw 'Cannot verify scratch server'}
$target=(Resolve-Path (Join-Path $PSScriptRoot '../target')).Path
$path=[IO.Path]::GetFullPath($actual).TrimEnd('\')
if([IO.Path]::GetDirectoryName($path) -ne $target -or [IO.Path]::GetFileName($path) -notmatch '^scratch-[a-f0-9]{32}$'){throw 'Expected an isolated test server'}
$schema='upgrade_test_'+[guid]::NewGuid().ToString('N')
& $Mysql @client -e "CREATE DATABASE $schema"
if($LASTEXITCODE){throw 'Cannot provision migration fixture'}
function Execute([string]$Sql){
    $Sql | & $Mysql @client $schema
    if($LASTEXITCODE){throw 'Upgrade fixture SQL failed'}
}
$migrations=Get-ChildItem "$PSScriptRoot/../database/migrations/V*.sql" | Sort-Object { [int]($_.Name -replace '^V(\d+).*','$1') }
foreach($migration in $migrations){
    if($migration.Name -like 'V11_*'){
        Execute @'
INSERT INTO users(id,full_name,email,password_hash) VALUES(1,'Fixture','upgrade@example.invalid','unusable');
INSERT INTO subjects(id,subject_code,subject_name) VALUES(1,'TEST','Fixture');
INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,1,1,'Old',30,50,JSON_OBJECT('legacy',1));
INSERT INTO exam_attempts(id,exam_id,student_id,attempt_no,started_at,deadline_at,status,submitted_at,graded_at,total_score,max_score) VALUES(1,1,1,1,'2025-01-01','2025-01-02','SUBMITTED','2025-01-01','2025-01-01',2,3);
INSERT INTO proctoring_events(id,attempt_id,event_code,severity,server_received_at) VALUES(1,1,'TAB_HIDDEN','INFO','2025-01-01');
INSERT INTO notifications(id,recipient_id,type,title,body,read_at) VALUES(1,1,'PROCTORING_WARNING','Old','Body','2025-01-01');
INSERT INTO proctoring_warnings(id,attempt_id,rule_code,source_event_id,observed_count,applied_limit,notification_id,created_at,displayed_at) VALUES(1,1,'TAB_HIDDEN',1,3,2,1,'2025-01-01','2025-01-01');
'@
    }
    Execute (Get-Content -Raw -Encoding UTF8 $migration.FullName)
}
$ok=Execute "SELECT COUNT(*) FROM proctoring_warnings w JOIN exam_attempts a ON a.id=w.attempt_id JOIN notifications n ON n.id=w.notification_id JOIN exams e ON e.id=a.exam_id WHERE a.status='SUBMITTED' AND a.total_score=2 AND a.raw_score IS NULL AND w.source_event_id=1 AND w.displayed_at='2025-01-01' AND n.body='Body' AND n.read_at='2025-01-01' AND e.policy_snapshot_json->>'$.legacy'='1'"
if($ok -ne '1'){throw 'Old warning or result was changed'}
Write-Output 'PASS populated V10 to V11 upgrade on isolated MySQL'
