param(
    [string]$MysqlBin = 'C:\Program Files\MySQL\MySQL Server 9.6\bin',
    [string]$TomcatHome = 'C:\Program Files\Apache Software Foundation\Tomcat 10.1',
    [int]$MysqlPort = 13369,
    [int]$HttpPort = 18091,
    [string]$ArtifactDirectory
)
$ErrorActionPreference = 'Stop'

$root = Split-Path $PSScriptRoot -Parent
if (!$ArtifactDirectory) { $ArtifactDirectory = Join-Path $root 'target' }
$ArtifactDirectory = (Resolve-Path -LiteralPath $ArtifactDirectory).ProviderPath
$war = Join-Path $ArtifactDirectory 'online-exam.war'
$warLib = Join-Path $ArtifactDirectory 'online-exam/WEB-INF/lib'
$warClasses = Join-Path $ArtifactDirectory 'online-exam/WEB-INF/classes'
if (!(Test-Path $war)) { throw 'Build WAR first: .\mvnw.cmd -o package' }
if (!$env:JAVA_HOME) {
    $props = & cmd.exe /d /c 'java -XshowSettings:properties -version 2>&1'
    $env:JAVA_HOME = ($props | Select-String '^\s*java\.home = (.+)$').Matches.Groups[1].Value
}

if (!(Test-Path (Join-Path $MysqlBin 'mysqld.exe'))) {
    $found = Get-ChildItem 'C:\Program Files\MySQL' -Recurse -Filter mysqld.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($found) { $MysqlBin = $found.DirectoryName }
}
$mysqld = Join-Path $MysqlBin 'mysqld.exe'
$mysql = Join-Path $MysqlBin 'mysql.exe'
$mysqladmin = Join-Path $MysqlBin 'mysqladmin.exe'

$shutdownPort = $HttpPort + 1000
$shutdownToken = [guid]::NewGuid().ToString('N')
foreach ($port in @($MysqlPort, $HttpPort, $shutdownPort)) {
    if (netstat -ano -p tcp | Select-String ":$port\s+\S+\s+LISTENING\s") {
        throw "Port $port is already occupied."
    }
}

$workDir = Join-Path $root ("target/opt-mysql-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
$dataDir = Join-Path $workDir 'data'
$tcBase = Join-Path $workDir 'tomcat'
New-Item -ItemType Directory -Force $dataDir | Out-Null

& $mysqld --no-defaults --initialize-insecure --datadir="$dataDir" --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
if ($LASTEXITCODE) { throw 'mysqld initialize failed' }

$dbProc = Start-Process -FilePath $mysqld -ArgumentList @(
    '--no-defaults', "--datadir=$dataDir", '--bind-address=127.0.0.1', "--port=$MysqlPort",
    '--character-set-server=utf8mb4', '--collation-server=utf8mb4_0900_ai_ci', '--mysqlx=OFF', '--skip-log-bin'
) -WindowStyle Hidden -PassThru
$tcProc = $null

try {
    $dbReady = $false
    for ($i = 0; $i -lt 40; $i++) {
        & $mysqladmin --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root ping 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $dbReady = $true; break }
        Start-Sleep -Milliseconds 300
    }
    if (!$dbReady) { throw 'Scratch MySQL did not start' }

    $schema = 'opt_test_' + [guid]::NewGuid().ToString('N')
    $scratchPassword = [guid]::NewGuid().ToString('N')
    "CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci; CREATE USER 'opt_check'@'127.0.0.1' IDENTIFIED BY '$scratchPassword'; GRANT ALL ON $schema.* TO 'opt_check'@'127.0.0.1';" |
        & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root
    if ($LASTEXITCODE) { throw 'Scratch database creation failed' }

    $migrations = @(
        'V1__create_identity_tables.sql',
        'V2__create_academic_tables.sql',
        'V3__create_question_tables.sql',
        'V4__create_exam_tables.sql',
        'V5__create_attempt_tables.sql',
        'V6__create_proctoring_tables.sql',
        'V7__create_common_tables.sql',
        'V8__add_exam_question_selection.sql',
        'V9__add_public_and_class_assignments.sql',
        'V10__create_proctoring_warnings.sql',
        'V11__add_attempt_enforcement.sql',
        'V12__add_account_registration_and_otp.sql',
        'V13__extend_warning_rule_codes.sql',
        'V14__optimize_indexes_and_cleanup.sql',
        'V15__extended_proctoring_and_client_lease.sql'
    )
    foreach ($m in $migrations) {
        if ($m -like 'V14__*') {
            "INSERT INTO audit_logs(target_type,target_id,action_code,created_at) VALUES ('fixtures',14,'V13_SCHEDULER_PROBE',UTC_TIMESTAMP(3)-INTERVAL 400 DAY);" |
                & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root $schema
            if ($LASTEXITCODE) { throw 'V13 upgrade fixture failed' }
        }
        Get-Content -Raw -Encoding UTF8 (Join-Path $root "database/migrations/$m") |
            & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --default-character-set=utf8mb4 $schema
        if ($LASTEXITCODE) { throw "Migration failed: $m" }
    }
    Write-Output 'PASS migrations V1..V15 applied cleanly on scratch MySQL'
    $probe = & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --batch --skip-column-names $schema -e "SELECT COUNT(*) FROM audit_logs WHERE action_code='V13_SCHEDULER_PROBE'"
    if ($LASTEXITCODE -ne 0 -or $probe -ne '1') { throw 'V14 did not preserve the V13 fixture' }
    Write-Output 'PASS V13 audit row survives V14 DDL before retention runs'

    $env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/${schema}?sslMode=REQUIRED"
    $env:DB_USER = 'opt_check'
    $env:DB_PASSWORD = $scratchPassword
    $env:DB_CLEANUP_ENABLED = '1'
    $env:DB_CLEANUP_INTERVAL_MINUTES = '60'
    $env:DB_CLEANUP_INITIAL_DELAY_SECONDS = '2'
    $env:DB_CLEANUP_BATCH_SIZE = '500'
    $env:ONLINE_EXAM_WS_ORIGINS = "http://127.0.0.1:$HttpPort"

    foreach ($d in @('conf', 'logs', 'temp', 'webapps', 'work')) {
        New-Item -ItemType Directory -Force (Join-Path $tcBase $d) | Out-Null
    }
    foreach ($f in @('web.xml', 'catalina.properties')) {
        Copy-Item -Force (Join-Path $TomcatHome "conf/$f") (Join-Path $tcBase "conf/$f")
    }
    @"
<Server address="127.0.0.1" port="$shutdownPort" shutdown="$shutdownToken">
  <Service name="Catalina">
    <Connector address="127.0.0.1" port="$HttpPort" protocol="HTTP/1.1" />
    <Engine name="Catalina" defaultHost="localhost">
      <Host name="localhost" appBase="webapps" unpackWARs="false" autoDeploy="false" />
    </Engine>
  </Service>
</Server>
"@ | Set-Content -Encoding UTF8 (Join-Path $tcBase 'conf/server.xml')
    Copy-Item -Force $war (Join-Path $tcBase 'webapps/online-exam.war')

    $cp = (Join-Path $TomcatHome 'bin/bootstrap.jar') + ';' + (Join-Path $TomcatHome 'bin/tomcat-juli.jar') + ";$warLib/*"
    $tcArgs = @('-Djdbc.drivers=com.mysql.cj.jdbc.Driver', "-Dcatalina.home=`"$TomcatHome`"", "-Dcatalina.base=`"$tcBase`"",
        "-Djava.io.tmpdir=`"$tcBase/temp`"", '-cp', "`"$cp`"", 'org.apache.catalina.startup.Bootstrap', 'start')
    $tcProc = Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin/java.exe') -ArgumentList $tcArgs `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $tcBase 'logs/stdout.log') `
        -RedirectStandardError (Join-Path $tcBase 'logs/stderr.log')

    $tcReady = $false
    for ($i = 0; $i -lt 50; $i++) {
        if ($tcProc.HasExited) { throw "Tomcat exited early. Check $tcBase/logs/stderr.log" }
        try {
            $r = Invoke-WebRequest "http://127.0.0.1:$HttpPort/online-exam/home" -UseBasicParsing -TimeoutSec 2
            if ($r.StatusCode -eq 200) { $tcReady = $true; break }
        } catch { Start-Sleep -Milliseconds 300 }
    }
    if (!$tcReady) { throw 'Scratch Tomcat did not start' }

    for ($i = 0; $i -lt 100; $i++) {
        $probe = & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --batch --skip-column-names $schema -e "SELECT COUNT(*) FROM audit_logs WHERE action_code='V13_SCHEDULER_PROBE'"
        if ($LASTEXITCODE -ne 0) { throw 'Scheduler probe query failed' }
        if ($probe -eq '0') { break }
        Start-Sleep -Milliseconds 250
    }
    if ($probe -ne '0') { throw 'Scheduler did not remove the eligible fixture' }
    Write-Output 'PASS DatabaseCleanupScheduler removed the eligible fixture in Tomcat'

    $checkClasses = Join-Path $workDir 'classes'
    New-Item -ItemType Directory -Force $checkClasses | Out-Null
    $javaCp = "$warClasses;$warLib/*;$checkClasses"
    & "$env:JAVA_HOME/bin/javac.exe" --release 21 -encoding UTF-8 -cp $javaCp -d $checkClasses "$root/scripts/VerifyDatabaseOptimization.java"
    if ($LASTEXITCODE) { throw 'VerifyDatabaseOptimization compilation failed' }

    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & "$env:JAVA_HOME/bin/java.exe" -cp $javaCp VerifyDatabaseOptimization "$HttpPort"
    } finally { $ErrorActionPreference = $previousPreference }
    if ($LASTEXITCODE) { throw 'VerifyDatabaseOptimization failed' }

    $client = [Net.Sockets.TcpClient]::new('127.0.0.1', $shutdownPort)
    try {
        $bytes = [Text.Encoding]::ASCII.GetBytes($shutdownToken)
        $client.GetStream().Write($bytes, 0, $bytes.Length)
    } finally { $client.Dispose() }
    if (!$tcProc.WaitForExit(10000)) { throw 'Scratch Tomcat graceful shutdown timed out' }
    $shutdownLog = Get-Content -Raw (Join-Path $tcBase 'logs/stderr.log')
    if ($shutdownLog -notmatch 'Database cleanup scheduler stopped' -or $shutdownLog -notmatch 'Destroying ProtocolHandler' -or $shutdownLog -match 'failed to stop it.*online-exam-db-cleanup') {
        throw 'Scheduler shutdown callback was not verified'
    }
    Write-Output 'PASS Scratch Tomcat & DatabaseCleanupScheduler stopped cleanly'
} finally {
    if ($tcProc -and !$tcProc.HasExited) { Stop-Process -Id $tcProc.Id -Force; $tcProc.WaitForExit() }
    if ($dbProc -and !$dbProc.HasExited) {
        try { & $mysqladmin --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root shutdown 2>$null | Out-Null } catch {}
        if (!$dbProc.WaitForExit(5000)) { Stop-Process -Id $dbProc.Id -Force }
    }
    if (Test-Path (Join-Path $tcBase 'logs/stderr.log')) {
        Copy-Item -LiteralPath (Join-Path $tcBase 'logs/stderr.log') -Destination (Join-Path $workDir '..\v14-scratch-tomcat.log') -Force
    }
    $resolvedWork = [IO.Path]::GetFullPath($workDir)
    $resolvedTarget = [IO.Path]::GetFullPath((Join-Path $root 'target'))
    if ($resolvedWork.StartsWith($resolvedTarget + '\opt-mysql-', [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolvedWork -Recurse -Force -ErrorAction SilentlyContinue
    }
}
