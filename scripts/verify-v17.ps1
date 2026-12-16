param([switch]$SessionOnly)
$ErrorActionPreference='Stop'
if(!$env:JAVA_HOME){throw 'Set JAVA_HOME to JDK 21+'}
$env:V17_TEST_SECRET=[guid]::NewGuid().ToString('N')
$mysqlHome=(Resolve-Path 'target/mysql-8.0.46-winx64/bin').Path
$catalina='C:/Program Files/Apache Software Foundation/Tomcat 10.1'
$root=(Get-Location).Path
$scratch=Join-Path $root ("target/v17-fixture-"+[guid]::NewGuid().ToString('N').Substring(0,8))
$data=Join-Path $scratch data
foreach($port in 13718,18718) {
    if(netstat -ano -p tcp | Select-String ":${port}\s+\S+\s+LISTENING\s") { throw "Fixture port $port is busy" }
}
New-Item -ItemType Directory -Path $data -Force | Out-Null
$mysql=@('--no-defaults','--protocol=TCP','-h','127.0.0.1','-P','13718','-u','root','--default-character-set=utf8mb4',"--init-command=SET time_zone='+00:00'")
$OutputEncoding=[Text.UTF8Encoding]::new($false)
$db=$null
$tc=$null
function Sql([string]$sql,[string[]]$arguments=@()) {
    $sql | & "$mysqlHome/mysql.exe" @mysql @arguments
    if($LASTEXITCODE){throw 'Fixture SQL failed'}
}
try {
    & "$mysqlHome/mysqld.exe" --no-defaults --initialize-insecure "--datadir=$data" --character-set-server=utf8mb4
    if($LASTEXITCODE){throw 'Fixture MySQL init failed'}
    $db=Start-Process "$mysqlHome/mysqld.exe" -ArgumentList @('--no-defaults',"`"--datadir=$data`"",'--bind-address=127.0.0.1','--port=13718','--mysqlx=OFF','--skip-log-bin') -WindowStyle Hidden -PassThru
    $ready=$false
    for($i=0;$i -lt 40;$i++) {
        try {
            & "$mysqlHome/mysqladmin.exe" --no-defaults -h 127.0.0.1 -P 13718 -u root ping 2>$null | Out-Null
            if(!$LASTEXITCODE){$ready=$true;break}
        } catch {}
        Start-Sleep -Milliseconds 400
    }
    if(!$ready){throw 'Fixture MySQL unavailable'}
    $actual=Sql 'SELECT @@datadir;' @('-BN')
    if([IO.Path]::GetFullPath($actual).TrimEnd('\') -ne $data){throw 'Wrong database instance'}
    $schema='ui_test'
    $dbSecret=[guid]::NewGuid().ToString('N')
    Sql "CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci; CREATE USER 'ui_test'@'127.0.0.1' IDENTIFIED BY '$dbSecret'; GRANT ALL ON $schema.* TO 'ui_test'@'127.0.0.1';"
    $migrations=Get-ChildItem database/migrations -Filter 'V*.sql' | Sort-Object { [int]($_.Name -replace '^V(\d+)__.*','$1') }
    foreach($file in ($migrations | Where-Object Name -notmatch '^V1[67]__')){Sql (Get-Content $file.FullName -Encoding UTF8 -Raw) @($schema)}
    Sql ((node scripts/verify-v17.cjs seed) -join "`n") @($schema)
    Sql (Get-Content database/seed/development_data.sql -Raw -Encoding utf8) @($schema)
    Sql @'
UPDATE exams SET status='PUBLISHED', published_at=UTC_TIMESTAMP(3), shuffle_questions=0, shuffle_options=0,
    max_attempts=2, result_release_mode='IMMEDIATE', policy_snapshot_json=JSON_OBJECT('webcam',JSON_OBJECT('mode','OFF'),'warning_modes',JSON_OBJECT('PASTE_ATTEMPT','OFFICIAL'),'detect_paste',1,'enforcement',JSON_OBJECT('enabled',1,'warning_limit',8,'penalty_points',2)) WHERE id=1;
INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,policy_snapshot_json,status,published_at)
SELECT subject_id,created_by,'Bai thi co webcam',45,1,50,JSON_OBJECT('webcam',JSON_OBJECT('mode','REQUIRED','photo',1,'live',1)),'PUBLISHED',UTC_TIMESTAMP(3) FROM exams WHERE id=1;
INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT 2,question_version_id,points,fixed_order FROM exam_questions WHERE exam_id=1;
INSERT INTO exam_public_assignments(exam_id,opens_at,closes_at,assigned_by) SELECT 2,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 1 DAY,created_by FROM exams WHERE id=2;
'@ @($schema)
    $env:EVIDENCE_STORAGE='LOCAL'
    $env:EVIDENCE_S3_ENV=''
    $env:ONLINE_EXAM_EVIDENCE_DIR=Join-Path $scratch 'evidence'
    New-Item -ItemType Directory -Force $env:ONLINE_EXAM_EVIDENCE_DIR | Out-Null
    $env:DB_URL="jdbc:mysql://127.0.0.1:13718/${schema}?sslMode=REQUIRED"
    $env:DB_USER='ui_test'
    $env:DB_PASSWORD=$dbSecret
    $env:ACCOUNT_LIFECYCLE_ENABLED='1'
    $env:ACCOUNT_OTP_HMAC_SECRET=[Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes([guid]::NewGuid().ToString('N')))
    $env:ACCOUNT_SMTP_HOST='127.0.0.1'
    $env:ACCOUNT_SMTP_PORT='18692'
    $env:ACCOUNT_SMTP_SECURITY='LOOPBACK_TEST'
    $env:ACCOUNT_SMTP_FROM='sender@ui.example.invalid'
    $env:ACCOUNT_SMTP_USER=''
    $env:ACCOUNT_SMTP_PASSWORD=''
    $env:ONLINE_EXAM_WS_ORIGINS='http://127.0.0.1:18718'
    $env:QUESTION_MEDIA_STORAGE='LOCAL'
    $env:AWS_REGION='ap-southeast-1'
    $env:AWS_S3_BUCKET='v16-fixture-do-not-upload'
    $env:AWS_ACCESS_KEY_ID=[guid]::NewGuid().ToString()
    $env:AWS_SECRET_ACCESS_KEY=[guid]::NewGuid().ToString()
    $env:AWS_SESSION_TOKEN=''
    $env:PROCTORING_EVIDENCE_STORAGE='LOCAL'
    $snapshotSql="SELECT (SELECT COUNT(*) FROM users),(SELECT COUNT(*) FROM exams),(SELECT COUNT(*) FROM exam_attempts),(SELECT COUNT(*) FROM question_versions),(SELECT COUNT(*) FROM proctoring_evidence),(SELECT SHA2(policy_snapshot_json,256) FROM exams WHERE id=1);"
    $before=(Sql $snapshotSql @($schema,'-BN'))
    Sql (Get-Content database/migrations/V16__add_attempt_audio_plays.sql -Raw -Encoding UTF8) @($schema)
    if((Sql $snapshotSql @($schema,'-BN')) -ne $before){throw 'V16 altered existing fixture data'}
    if((Sql "SELECT COUNT(*) FROM information_schema.key_column_usage WHERE table_schema=DATABASE() AND table_name='attempt_audio_plays' AND referenced_table_name='exam_attempts' AND referenced_column_name='id';" @($schema,'-BN')) -ne '1'){throw 'Incorrect attempt foreign key'}
    Sql (Get-Content database/migrations/V17__sequential_and_review.sql -Raw -Encoding UTF8) @($schema)
    if((Sql $snapshotSql @($schema,'-BN')) -ne $before){throw 'V17 altered existing fixture data'}
    'PASS MySQL V16 to V17 with existing data'
    $fingerprint=[regex]::Match((Get-Content scripts/aws/production.sh -Raw),'(?s)match=\$\(sql "(SELECT\s+\(SELECT COUNT\(\*\) FROM information_schema.columns WHERE table_schema=DATABASE\(\) AND table_name=''exam_attempts''.*?)"\)')
    if(!$fingerprint.Success -or (Sql $fingerprint.Groups[1].Value @($schema,'-BN')) -ne '8'){throw 'Bad schema fingerprint'}
    $phases=if($SessionOnly){'after'}else{@('rollback','after')}
    foreach($phase in $phases){
        $tcBase=Join-Path $scratch $phase
        foreach($dir in 'conf','logs','temp','webapps','work'){New-Item -ItemType Directory -Path (Join-Path $tcBase $dir) -Force | Out-Null}
        foreach($f in 'web.xml','catalina.properties'){Copy-Item "$catalina/conf/$f" "$tcBase/conf/$f"}
        @'
<Server port="-1"><Service name="Catalina"><Connector address="127.0.0.1" port="18718" protocol="HTTP/1.1"/><Engine name="Catalina" defaultHost="localhost"><Host name="localhost" appBase="webapps" unpackWARs="false" autoDeploy="false"/></Engine></Service></Server>
'@ | Set-Content -Encoding utf8 "$tcBase/conf/server.xml"
        $warDir=if($phase -eq 'rollback'){'target/v16-acceptance-war'}elseif($SessionOnly){'target/v171-war'}else{'target/v17-war'}
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [IO.Compression.ZipFile]::ExtractToDirectory((Resolve-Path "$warDir/online-exam.war").Path, "$tcBase/webapps/online-exam")
        if($phase -eq 'after') { $mediaSql=(node scripts/verify-v17.cjs media $tcBase) -join "`n"; Sql $mediaSql @($schema) }
        $cp="$catalina/bin/bootstrap.jar;$catalina/bin/tomcat-juli.jar;$tcBase/webapps/online-exam/WEB-INF/lib/*"
        $args=@('-Djdbc.drivers=com.mysql.cj.jdbc.Driver',"-Dcatalina.home=`"$catalina`"","-Dcatalina.base=`"$tcBase`"","-Djava.io.tmpdir=`"$tcBase/temp`"","-cp","`"$cp`"",'org.apache.catalina.startup.Bootstrap','start')
        $tc=Start-Process "$env:JAVA_HOME/bin/java.exe" -ArgumentList $args -WindowStyle Hidden -PassThru -RedirectStandardOutput "$tcBase/logs/stdout.log" -RedirectStandardError "$tcBase/logs/stderr.log"
        $ready=$false
        for($i=0;$i -lt 50;$i++) {
            if($tc.HasExited){throw "Fixture Tomcat exited early: $tcBase"}
            try {
                if((Invoke-WebRequest 'http://127.0.0.1:18718/online-exam/home' -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200){$ready=$true;break}
            } catch {}
            Start-Sleep -Milliseconds 400
        }
        if(!$ready){throw "Fixture Tomcat unavailable: $tcBase"}
        $env:V16_TEST_PHASE=$phase
        if($SessionOnly){node scripts/verify-session.cjs}else{node scripts/verify-v17.cjs}
        if($LASTEXITCODE){throw "Edge browser checks failed: $phase"}
        Stop-Process -Id $tc.Id
        $tc.WaitForExit()
        $tc=$null
    }
    Sql 'SELECT status,COUNT(*) FROM exam_attempts GROUP BY status;' @($schema,'-BN')
    'PASS V17 fixture'
} finally {
    if($tc -and !$tc.HasExited){Stop-Process -Id $tc.Id; $tc.WaitForExit()}
    if($db -and !$db.HasExited){
        & "$mysqlHome/mysqladmin.exe" --no-defaults -h 127.0.0.1 -P 13718 -u root shutdown
        $db.WaitForExit()
    }
}
