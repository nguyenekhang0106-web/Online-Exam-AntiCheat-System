param(
    [string]$MysqlBin = 'C:\Program Files\MySQL\MySQL Server 9.6\bin',
    [string]$TomcatHome = 'C:\Program Files\Apache Software Foundation\Tomcat 10.1',
    [int]$MysqlPort = 13367,
    [int]$HttpPort = 18089,
    [switch]$AccountLifecycle,
    [int]$SmtpPort = 18125,
    [string]$ArtifactDirectory
)
$ErrorActionPreference = 'Stop'

$root = Split-Path $PSScriptRoot -Parent
if (!$ArtifactDirectory) { $ArtifactDirectory = Join-Path $root 'target' }
$ArtifactDirectory = (Resolve-Path -LiteralPath $ArtifactDirectory).ProviderPath
$war = Join-Path $ArtifactDirectory 'online-exam.war'
$warLib = Join-Path $ArtifactDirectory 'online-exam/WEB-INF/lib'
$warClasses = Join-Path $ArtifactDirectory 'online-exam/WEB-INF/classes'
if (!(Test-Path $war)) { throw 'Build WAR first: .\mvnw.cmd package' }
if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME first.' }

$mysqld = Join-Path $MysqlBin 'mysqld.exe'
$mysql = Join-Path $MysqlBin 'mysql.exe'
$mysqladmin = Join-Path $MysqlBin 'mysqladmin.exe'

$ports = @($MysqlPort, $HttpPort)
if ($AccountLifecycle) { $ports += @($SmtpPort, ($SmtpPort + 1)) }
foreach ($port in $ports) {
    if ($port -lt 1024 -or $port -gt 65535) { throw "Invalid scratch port: $port" }
    if (netstat -ano -p tcp | Select-String ":$port\s+\S+\s+LISTENING\s") {
        throw "Port $port is already occupied. Check for an active runner."
    }
}
if (($ports | Select-Object -Unique).Count -ne $ports.Count) { throw 'Scratch ports must be distinct.' }

$dbDir = Join-Path $root ("target/profile-mysql-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
$dataDir = Join-Path $dbDir 'data'
New-Item -ItemType Directory -Force $dataDir | Out-Null

& $mysqld --no-defaults --initialize-insecure --datadir="$dataDir" --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
if ($LASTEXITCODE) { throw 'mysqld initialize failed' }

$dbProc = Start-Process -FilePath $mysqld -ArgumentList @(
    '--no-defaults', "--datadir=$dataDir", '--bind-address=127.0.0.1', "--port=$MysqlPort",
    '--character-set-server=utf8mb4', '--collation-server=utf8mb4_0900_ai_ci', '--mysqlx=OFF', '--skip-log-bin'
) -WindowStyle Hidden -PassThru

$tcBase = Join-Path $dbDir 'tomcat'
$tcProc = $null
$smtpProc = $null

function Start-IsolatedTomcat {
    foreach ($d in @('conf', 'logs', 'temp', 'webapps', 'work')) {
        New-Item -ItemType Directory -Force (Join-Path $tcBase $d) | Out-Null
    }
    foreach ($f in @('web.xml', 'catalina.properties')) {
        Copy-Item -Force (Join-Path $TomcatHome "conf/$f") (Join-Path $tcBase "conf/$f")
    }
    @"
<Server port="-1">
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
    $args = @('-Djdbc.drivers=com.mysql.cj.jdbc.Driver', "-Dcatalina.home=`"$TomcatHome`"", "-Dcatalina.base=`"$tcBase`"",
        "-Djava.io.tmpdir=`"$tcBase/temp`"", '-cp', "`"$cp`"", 'org.apache.catalina.startup.Bootstrap', 'start')
    $p = Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin/java.exe') -ArgumentList $args `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $tcBase 'logs/stdout.log') `
        -RedirectStandardError (Join-Path $tcBase 'logs/stderr.log')
    $script:tcProc = $p
    for ($i = 0; $i -lt 50; $i++) {
        if ($p.HasExited) { throw "Tomcat exited early. Check $tcBase/logs/stderr.log" }
        try {
            $r = Invoke-WebRequest "http://127.0.0.1:$HttpPort/online-exam/home" -UseBasicParsing -TimeoutSec 2
            if ($r.StatusCode -eq 200) { return $p }
        } catch { Start-Sleep -Milliseconds 400 }
    }
    throw "Tomcat did not become ready on port $HttpPort"
}

try {
    $dbReady = $false
    for ($i = 0; $i -lt 40; $i++) {
        try {
            & $mysqladmin --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root ping 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) { $dbReady = $true; break }
        } catch {}
        Start-Sleep -Milliseconds 400
    }
    if (!$dbReady) { throw 'Scratch MySQL did not start' }
    $actualDataDir = & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root -N -B -e 'SELECT @@datadir'
    if ($LASTEXITCODE -or [IO.Path]::GetFullPath($actualDataDir).TrimEnd('\') -ne $dataDir) {
        throw 'MySQL connection is outside the expected scratch data directory.'
    }

    $schema = 'role_test_' + [guid]::NewGuid().ToString('N')
    $scratchPassword = [guid]::NewGuid().ToString('N')
    "CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci; CREATE USER 'profile_check'@'127.0.0.1' IDENTIFIED BY '$scratchPassword'; GRANT ALL ON $schema.* TO 'profile_check'@'127.0.0.1';" |
        & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root
    if ($LASTEXITCODE) { throw 'Scratch database or user creation failed' }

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
        'V11__add_attempt_enforcement.sql'
    )
    foreach ($m in $migrations) {
        Get-Content -Raw -Encoding UTF8 (Join-Path $root "database/migrations/$m") |
            & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --default-character-set=utf8mb4 $schema
        if ($LASTEXITCODE) { throw "Migration failed: $m" }
    }

    $env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/${schema}?sslMode=REQUIRED"
    $env:DB_USER = 'profile_check'
    $env:DB_PASSWORD = $scratchPassword
    $env:ACCOUNT_LIFECYCLE_ENABLED = '0'

    $checkClasses = Join-Path $root 'target/profile-check'
    New-Item -ItemType Directory -Force $checkClasses | Out-Null
    $javaCp = "$warClasses;$warLib/*;$checkClasses"
    & "$env:JAVA_HOME/bin/javac.exe" --release 21 -encoding UTF-8 -cp $javaCp -d $checkClasses "$root/scripts/VerifyProfile.java"
    if ($LASTEXITCODE) { throw 'VerifyProfile compilation failed' }

    $tcProc = Start-IsolatedTomcat
    & "$env:JAVA_HOME/bin/java.exe" -cp $javaCp VerifyProfile "$HttpPort"
    if ($LASTEXITCODE) { throw 'VerifyProfile phase 1 failed' }

    # Restart Tomcat against same MySQL scratch schema to verify persistence
    if ($tcProc -and !$tcProc.HasExited) { Stop-Process -Id $tcProc.Id -Force; $tcProc.WaitForExit() }
    Start-Sleep -Milliseconds 500
    if ($AccountLifecycle) {
        Get-Content -Raw -Encoding UTF8 (Join-Path $root 'database/migrations/V12__add_account_registration_and_otp.sql') |
            & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --default-character-set=utf8mb4 $schema
        if ($LASTEXITCODE) { throw 'Migration V12 failed on populated V11' }
        Write-Output 'PASS additive migration V12 on populated scratch V11'
        foreach ($migration in Get-ChildItem (Join-Path $root 'database/migrations') -File -Filter 'V*.sql' |
            Where-Object { $_.Name -match '^V(1[3-5])__' } | Sort-Object Name) {
            Get-Content -Raw -Encoding UTF8 $migration.FullName |
                & $mysql --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root --default-character-set=utf8mb4 $schema
            if ($LASTEXITCODE) { throw "Migration failed: $($migration.Name)" }
        }
        Write-Output 'PASS V13-V15 on populated scratch V12'
        $env:ACCOUNT_TEST_SINK_TOKEN = [guid]::NewGuid().ToString('N')
        $env:ACCOUNT_OTP_HMAC_SECRET = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes([guid]::NewGuid().ToString('N')))
        $env:ACCOUNT_SMTP_HOST = '127.0.0.1'
        $env:ACCOUNT_SMTP_PORT = "$SmtpPort"
        $env:ACCOUNT_SMTP_SECURITY = 'LOOPBACK_TEST'
        $env:ACCOUNT_SMTP_FROM = 'sender@example.invalid'
        $env:ACCOUNT_SMTP_USER = ''
        $env:ACCOUNT_SMTP_PASSWORD = ''
        $env:ACCOUNT_LIFECYCLE_ENABLED = '1'
        $env:ONLINE_EXAM_WS_ORIGINS = "http://127.0.0.1:$HttpPort"
        $sinkOut = Join-Path $dbDir 'smtp.out.log'
        $smtpProc = Start-Process -FilePath (Get-Command node.exe).Source -ArgumentList @('scripts/account-smtp-sink.mjs', "$SmtpPort") `
            -WindowStyle Hidden -PassThru -RedirectStandardOutput $sinkOut -RedirectStandardError (Join-Path $dbDir 'smtp.err.log')
        for ($i = 0; $i -lt 40 -and !(Select-String -Path $sinkOut -Pattern 'PASS isolated SMTP' -Quiet); $i++) {
            if ($smtpProc.HasExited) { throw 'SMTP sink exited early' }
            Start-Sleep -Milliseconds 200
        }
        if (!(Select-String -Path $sinkOut -Pattern 'PASS isolated SMTP' -Quiet)) { throw 'SMTP sink did not start' }
    }
    $tcProc = Start-IsolatedTomcat
    & "$env:JAVA_HOME/bin/java.exe" -cp $javaCp VerifyProfile "$HttpPort" restart
    if ($LASTEXITCODE) { throw 'VerifyProfile restart phase failed' }

    if ($AccountLifecycle) {
        & "$env:JAVA_HOME/bin/java.exe" -cp $javaCp "$root/scripts/VerifyAccountLifecycle.java" "$HttpPort" "$($SmtpPort + 1)"
        if ($LASTEXITCODE) { throw 'VerifyAccountLifecycle failed' }
    }

    Write-Output 'PASS VerifyProfile complete (3 roles, security, concurrency, Edge 390/1280, and Tomcat restart)'
} finally {
    if ($tcProc -and !$tcProc.HasExited) { Stop-Process -Id $tcProc.Id -Force; $tcProc.WaitForExit() }
    if ($smtpProc -and !$smtpProc.HasExited) { Stop-Process -Id $smtpProc.Id -Force; $smtpProc.WaitForExit() }
    if ($dbProc -and !$dbProc.HasExited) {
        try { & $mysqladmin --no-defaults --protocol=TCP -h 127.0.0.1 -P $MysqlPort -u root shutdown 2>$null | Out-Null } catch {}
        if (!$dbProc.WaitForExit(5000)) { Stop-Process -Id $dbProc.Id -Force }
    }
    $resolvedData = (Resolve-Path -LiteralPath $dataDir).ProviderPath
    $resolvedTarget = (Resolve-Path -LiteralPath (Join-Path $root 'target')).ProviderPath
    if ($resolvedData.StartsWith($resolvedTarget + '\profile-mysql-', [StringComparison]::OrdinalIgnoreCase) `
            -and (Split-Path $resolvedData -Leaf) -eq 'data') {
        Remove-Item -LiteralPath $resolvedData -Recurse -Force -ErrorAction SilentlyContinue
    }
}
