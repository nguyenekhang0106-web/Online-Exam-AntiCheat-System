# Run in a separate PowerShell process from the repository root after clean package.
param(
    [string]$MysqlBin='C:\Program Files\MySQL\MySQL Server 9.6\bin',
    [string]$TomcatHome='C:\Program Files\Apache Software Foundation\Tomcat 10.1',
    [switch]$ExamUiOnly,
    [switch]$CatalogRegression
)
$ErrorActionPreference='Stop'
if(!$env:JAVA_HOME -or !(Test-Path "$env:JAVA_HOME/bin/javac.exe")){throw 'Set JAVA_HOME to JDK 21+ first'}
if(!(Test-Path 'target/online-exam.war')){throw 'Build WAR first'}
$env:ONLINE_EXAM_WS_ORIGINS="http://127.0.0.1:18085"
$env:ONLINE_EXAM_WARNINGS_FROM_UTC=[datetime]::UtcNow.ToString('yyyy-MM-ddTHH:mm:ssZ')
$dir=Join-Path (Resolve-Path target) ('scratch-'+[guid]::NewGuid().ToString('N'))
$env:ONLINE_EXAM_EVIDENCE_DIR="$dir-evidence"
if(netstat -ano -p tcp | Select-String ':(13367|18085)\s+\S+\s+LISTENING'){throw 'Busy test port'}
New-Item -ItemType Directory $dir | Out-Null
& "$MysqlBin\mysqld.exe" --no-defaults --initialize-insecure "--datadir=$dir"
if($LASTEXITCODE){throw 'Init failed'}
$server=Start-Process "$MysqlBin\mysqld.exe" -ArgumentList @('--no-defaults',"--datadir=$dir",'--port=13367','--mysqlx=OFF','--bind-address=127.0.0.1','--skip-log-bin') -WindowStyle Hidden -PassThru
$client=@('--no-defaults','--host=127.0.0.1','--port=13367','--user=root','--protocol=tcp','--batch','--raw','--skip-column-names')
for($i=0;$i -lt 60;$i++){if(netstat -ano -p tcp | Select-String '127\.0\.0\.1:13367\s+\S+\s+LISTENING'){break};Start-Sleep -Milliseconds 500}
$actual=(& "$MysqlBin\mysql.exe" @client -e 'SELECT @@datadir')
if($LASTEXITCODE -or [IO.Path]::GetFullPath($actual).TrimEnd('\') -ne $dir){throw 'Wrong datadir'}
try{
 & scripts/verify-v11-upgrade.ps1 -Mysql "$MysqlBin\mysql.exe"
 $schema='role_test_'+[guid]::NewGuid().ToString('N')
 $env:DB_PASSWORD=[guid]::NewGuid().ToString('N')
 "CREATE DATABASE $schema; CREATE USER 'attempt'@'127.0.0.1' IDENTIFIED BY '$env:DB_PASSWORD'; GRANT ALL ON $schema.* TO 'attempt'@'127.0.0.1';" | & "$MysqlBin\mysql.exe" @client
 if($LASTEXITCODE){throw 'Provision failed'}
 foreach($m in Get-ChildItem database/migrations/V*.sql | Sort-Object { [int]($_.Name -replace '^V(\d+).*','$1') }){Get-Content -Raw -Encoding UTF8 $m.FullName | & "$MysqlBin\mysql.exe" @client $schema;if($LASTEXITCODE){throw 'DDL failed'}}
 $env:DB_URL="jdbc:mysql://127.0.0.1:13367/$schema";$env:DB_USER='attempt';$env:ATTEMPT_BROWSER='1'
 $env:ATTEMPT_FIXTURE_PASSWORD=[guid]::NewGuid().ToString('N')
 $env:EXAM_UI_ONLY=if($ExamUiOnly){'1'}else{'0'}
 if($CatalogRegression){
    & scripts/smoke-test.ps1 -TomcatHome $TomcatHome -Port 18085 -CatalogMysql
    return
 }
 & scripts/smoke-test.ps1 -TomcatHome $TomcatHome -Port 18085 -AttemptMysql
 if($ExamUiOnly){
    if($env:WEBCAM_UI_ONLY -eq '1' -and $env:LIVE_CAMERA_TEST -ne '1'){& scripts/smoke-test.ps1 -TomcatHome $TomcatHome -Port 18085 -AttemptMysql -VerifyRestart}
    return
 }
 & scripts/smoke-test.ps1 -TomcatHome $TomcatHome -Port 18085 -AttemptMysql -VerifyRestart
 & scripts/verify-exam-layout.ps1 -Attempts
}finally{ & "$MysqlBin\mysqladmin.exe" --no-defaults '--host=127.0.0.1' '--port=13367' --user=root shutdown }
