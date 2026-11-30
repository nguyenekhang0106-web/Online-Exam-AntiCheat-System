# Isolated 7F.4 performance, heartbeat, security and local HTTPS/WSS validation runner.
param(
    [string]$MysqlBin = 'C:\Program Files\MySQL\MySQL Server 9.6\bin',
    [string]$TomcatHome = 'C:\Program Files\Apache Software Foundation\Tomcat 10.1',
    [int]$Port = 18086,
    [int]$MysqlPort = 13368,
    [int]$HttpsPort = 18443,
    [string]$Label = 'baseline',
    [switch]$OnlySecurity,
    [switch]$OnlyLoad,
    [switch]$ProfileLoad,
    [string]$WarFile,
    [switch]$Sustained,
    [switch]$SkipHttps
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

if (!$env:JAVA_HOME) {
    $props = & cmd.exe /d /c 'java -XshowSettings:properties -version 2>&1'
    $env:JAVA_HOME = ($props | Select-String '^\s*java\.home = (.+)$').Matches.Groups[1].Value
}
if (!$env:JAVA_HOME -or !(Test-Path "$env:JAVA_HOME/bin/javac.exe")) { throw 'Set JAVA_HOME to JDK 21+ first' }
$war = Join-Path $root 'target/online-exam.war'
if ($WarFile) { $war = (Resolve-Path -LiteralPath $WarFile).Path }
if (!(Test-Path $war)) { throw 'Build WAR first: .\mvnw.cmd -o clean package' }

foreach ($p in @($MysqlPort, $Port, $HttpsPort)) {
    if (netstat -ano -p tcp | Select-String ":$p\s+\S+\s+LISTENING") { throw "Busy test port $p" }
}

$dir = Join-Path (Resolve-Path target) ('scratch-7f4-' + [guid]::NewGuid().ToString('N'))
if ($ProfileLoad) {
    $profileDir = Join-Path $root ('.local/validation-7d4/profile-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory $profileDir | Out-Null
    Get-FileHash -LiteralPath $war | Select-Object Hash,Path | Export-Csv "$profileDir/war.csv" -NoTypeInformation
    Get-Process -Name java,mysqld,msedge,node -ErrorAction SilentlyContinue |
        Select-Object Id,ProcessName,StartTime,CPU | Export-Csv "$profileDir/processes-before.csv" -NoTypeInformation
}
New-Item -ItemType Directory $dir | Out-Null
& "$MysqlBin\mysqld.exe" --no-defaults --initialize-insecure "--datadir=$dir"
if ($LASTEXITCODE) { throw 'MySQL init failed' }

$mysqlProc = Start-Process "$MysqlBin\mysqld.exe" -ArgumentList @(
    '--no-defaults', "--datadir=$dir", "--port=$MysqlPort", '--mysqlx=OFF',
    '--bind-address=127.0.0.1', '--skip-log-bin', '--max-connections=200'
) -WindowStyle Hidden -PassThru

$client = @('--no-defaults', '--host=127.0.0.1', "--port=$MysqlPort", '--user=root', '--protocol=tcp', '--batch', '--raw', '--skip-column-names')
for ($i = 0; $i -lt 60; $i++) {
    if (netstat -ano -p tcp | Select-String "127\.0\.0\.1:$MysqlPort\s+\S+\s+LISTENING") { break }
    Start-Sleep -Milliseconds 500
}
$actual = (& "$MysqlBin\mysql.exe" @client -e 'SELECT @@datadir')
if ($LASTEXITCODE -or [IO.Path]::GetFullPath($actual).TrimEnd('\') -ne $dir) { throw 'Wrong MySQL datadir' }

$tomcatProc = $null
try {
    $schema = 'perf_7f4_' + [guid]::NewGuid().ToString('N')
    $env:DB_PASSWORD = [guid]::NewGuid().ToString('N')
    "CREATE DATABASE $schema; CREATE USER 'perf7f4'@'127.0.0.1' IDENTIFIED BY '$env:DB_PASSWORD'; GRANT ALL ON $schema.* TO 'perf7f4'@'127.0.0.1'; GRANT PROCESS ON *.* TO 'perf7f4'@'127.0.0.1';" | & "$MysqlBin\mysql.exe" @client
    if ($LASTEXITCODE) { throw 'MySQL provision failed' }
    foreach ($m in Get-ChildItem database/migrations/V*.sql | Sort-Object { [int]($_.Name -replace '^V(\d+).*', '$1') }) {
        Get-Content -Raw -Encoding UTF8 $m.FullName | & "$MysqlBin\mysql.exe" @client $schema
        if ($LASTEXITCODE) { throw "DDL failed: $($m.Name)" }
    }

    $env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/$schema"
    $env:DB_USER = 'perf7f4'
    $env:ONLINE_EXAM_WS_ORIGINS = "http://127.0.0.1:$Port,https://127.0.0.1:$HttpsPort"
    $env:ONLINE_EXAM_WARNINGS_FROM_UTC = [datetime]::UtcNow.AddMinutes(-5).ToString('yyyy-MM-ddTHH:mm:ssZ')
    $env:PERF_FIXTURE_PASSWORD = [guid]::NewGuid().ToString('N')
    $env:PERF_LABEL = $Label
    $env:PERF_MODE = if ($Sustained) { 'sustained' } elseif ($OnlySecurity) { 'security' } elseif ($OnlyLoad) { 'load' } else { 'all' }

    $base = "$dir-tomcat"
    foreach ($d in @('conf', 'logs', 'temp', 'webapps', 'work')) {
        New-Item -ItemType Directory -Force (Join-Path $base $d) | Out-Null
    }
    foreach ($file in @('web.xml', 'catalina.properties')) {
        Copy-Item (Join-Path $TomcatHome "conf/$file") (Join-Path $base "conf/$file")
    }
    @"
<Server port="-1">
  <Service name="Catalina">
    <Connector address="127.0.0.1" port="$Port" protocol="HTTP/1.1" />
    <Engine name="Catalina" defaultHost="localhost">
      <Host name="localhost" appBase="webapps" unpackWARs="false" autoDeploy="false" />
    </Engine>
  </Service>
</Server>
"@ | Set-Content -Encoding UTF8 (Join-Path $base 'conf/server.xml')
    Copy-Item $war (Join-Path $base 'webapps/online-exam.war')

    $classpath = (Join-Path $TomcatHome 'bin/bootstrap.jar') + ';' + (Join-Path $TomcatHome 'bin/tomcat-juli.jar') + ";$root/target/online-exam/WEB-INF/lib/*"
    $javaArgs = @(
        '-Djdbc.drivers=com.mysql.cj.jdbc.Driver',
        "-Dcatalina.home=`"$TomcatHome`"",
        "-Dcatalina.base=`"$base`"",
        "-Djava.io.tmpdir=`"$base/temp`"",
        '-cp', "`"$classpath`"",
        'org.apache.catalina.startup.Bootstrap', 'start'
    )
    $tomcatProc = Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin/java.exe') -ArgumentList $javaArgs `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $base 'logs/stdout.log') `
        -RedirectStandardError (Join-Path $base 'logs/stderr.log')

    $url = "http://127.0.0.1:$Port/online-exam"
    $ready = $false
    for ($i = 0; $i -lt 40; $i++) {
        if ($tomcatProc.HasExited) { throw "Tomcat exited. See $base/logs/stderr.log" }
        try {
            $resp = Invoke-WebRequest "$url/home" -UseBasicParsing -TimeoutSec 2
            if ($resp.StatusCode -eq 200) { $ready = $true; break }
        } catch { Start-Sleep -Milliseconds 500 }
    }
    if (!$ready) { throw "Tomcat did not become ready. See $base/logs/stderr.log" }

    $classes = Join-Path $root 'target/perf-7f4'
    New-Item -ItemType Directory -Force $classes | Out-Null
    $cp = "$root/target/classes;$root/target/online-exam/WEB-INF/lib/*;$classes"
    & "$env:JAVA_HOME/bin/javac.exe" -encoding UTF-8 --release 21 -cp $cp -d $classes "$root/scripts/Verify7F4.java"
    if ($LASTEXITCODE) { throw 'Verify7F4 compilation failed' }

    if ($ProfileLoad) {
        & "$MysqlBin/mysql.exe" @client -e "SELECT @@version,@@innodb_flush_log_at_trx_commit,@@sync_binlog,@@max_connections" > "$profileDir/mysql-settings.txt"
        Write-Output "PROFILE $profileDir label=$Label freeBytes=$([IO.DriveInfo]::new([IO.Path]::GetPathRoot($root)).AvailableFreeSpace)"
        & "$env:JAVA_HOME/bin/jcmd.exe" $tomcatProc.Id JFR.start name=load settings=profile 'jdk.InitialEnvironmentVariable#enabled=false' 'jdk.InitialSystemProperty#enabled=false'
        if ($LASTEXITCODE) {throw 'Cannot start JVM profiling'}
        $counter = Start-Process typeperf.exe -ArgumentList @('"\LogicalDisk(D:)\Avg. Disk sec/Write"','"\LogicalDisk(D:)\Avg. Disk sec/Read"','"\LogicalDisk(D:)\Current Disk Queue Length"','"\Processor(_Total)\% Processor Time"','-si','1','-o', ('"'+$profileDir+'/disk.csv"')) -PassThru -WindowStyle Hidden
    }
    try {
        & "$env:JAVA_HOME/bin/java.exe" -cp $cp Verify7F4 "$Port" "$($tomcatProc.Id)" "$Label" "$(Join-Path $base 'logs')"
        $testExit = $LASTEXITCODE
    } finally {
        if ($ProfileLoad) {
            if (!$counter.HasExited) {Stop-Process -Id $counter.Id}
            & "$env:JAVA_HOME/bin/jcmd.exe" $tomcatProc.Id JFR.stop name=load "filename=$profileDir/tomcat.jfr"
            & "$MysqlBin/mysql.exe" @client -e "SELECT EVENT_NAME,COUNT_STAR,ROUND(SUM_TIMER_WAIT/1e12,3) seconds FROM performance_schema.events_waits_summary_global_by_event_name WHERE EVENT_NAME LIKE 'wait/io/file/innodb/%' ORDER BY SUM_TIMER_WAIT DESC LIMIT 8" > "$profileDir/mysql-io.txt"
            & "$MysqlBin/mysql.exe" @client -e "SELECT LEFT(DIGEST_TEXT,160), COUNT_STAR, ROUND(SUM_TIMER_WAIT/1e12,3) statement_seconds, ROUND(SUM_LOCK_TIME/1e12,3) lock_seconds FROM performance_schema.events_statements_summary_by_digest WHERE SCHEMA_NAME='$schema' ORDER BY SUM_TIMER_WAIT DESC LIMIT 12" > "$profileDir/mysql-statements.txt"
        }
    }
    if ($testExit) { throw 'Verify7F4 failed' }

    if (!$SkipHttps -and !$OnlyLoad) {
        $tlsDir = Join-Path $root 'target/tls-7f4'
        if (Test-Path $tlsDir) { Remove-Item -Recurse -Force $tlsDir }
        New-Item -ItemType Directory -Force $tlsDir | Out-Null
        $p12 = Join-Path $tlsDir 'local.p12'
        $storePass = 'perf7f4local'
        cmd /c "`"$env:JAVA_HOME\bin\keytool.exe`" -genkeypair -alias local -keyalg RSA -keysize 2048 -storetype PKCS12 -keystore `"$p12`" -storepass $storePass -keypass $storePass -dname `"CN=127.0.0.1,OU=Perf,O=OnlineExam,C=VN`" -ext `"SAN=IP:127.0.0.1,DNS:localhost`" -validity 2 >nul 2>&1"
        if ($LASTEXITCODE) { throw 'keytool cert generation failed' }

        $httpsInfo = Join-Path $root 'target/perf-7f4-https-cookie.json'
        & node "$root/scripts/verify-7f4-https.mjs" "$Port" "$HttpsPort" "$p12" "$storePass" "$httpsInfo"
        if ($LASTEXITCODE) { throw 'HTTPS/WSS reverse proxy validation failed' }
    }
} finally {
    if ($tomcatProc -and !$tomcatProc.HasExited) {
        Stop-Process -Id $tomcatProc.Id -Force -ErrorAction SilentlyContinue
        $tomcatProc.WaitForExit(10000) | Out-Null
    }
    & "$MysqlBin\mysqladmin.exe" --no-defaults '--host=127.0.0.1' "--port=$MysqlPort" --user=root shutdown 2>$null
    if ($ProfileLoad) {
        Get-Process -Name java,mysqld,msedge,node -ErrorAction SilentlyContinue |
            Select-Object Id,ProcessName,StartTime,CPU | Export-Csv "$profileDir/processes-after.csv" -NoTypeInformation
    }
}
