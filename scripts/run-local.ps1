param([int]$Port = 18080, [switch]$Offline)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$root = $PWD.Path
if (!$env:JAVA_HOME) {
    $props = & cmd.exe /d /c 'java -XshowSettings:properties -version 2>&1'
    $env:JAVA_HOME = ($props | Select-String '^\s*java\.home = (.+)$').Matches.Groups[1].Value
}
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
$tomcat = $env:CATALINA_HOME
if (!$tomcat) { $tomcat = Join-Path $env:ProgramFiles 'Apache Software Foundation/Tomcat 10.1' }
if (!(Test-Path "$tomcat/bin/bootstrap.jar")) { throw 'Set CATALINA_HOME to a readable Tomcat 10.1 installation.' }
if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) { throw "Port $Port is already in use." }
$env:ONLINE_EXAM_ENV_FILE = (Resolve-Path '.env').Path
foreach ($line in [IO.File]::ReadAllLines($env:ONLINE_EXAM_ENV_FILE)) {
    if ($line -match '^\s*(ACCOUNT_(?:LIFECYCLE_ENABLED|OTP_HMAC_SECRET|SMTP_(?:HOST|PORT|SECURITY|FROM|USER|PASSWORD|HELO_NAME))|QUESTION_MEDIA_STORAGE|AVATAR_(?:STORAGE|STORAGE_ENV)|EVIDENCE_(?:STORAGE|S3_ENV)|ONLINE_EXAM_EVIDENCE_DIR|AWS_(?:REGION|S3_BUCKET|ACCESS_KEY_ID|SECRET_ACCESS_KEY|SESSION_TOKEN)|DB_CLEANUP_(?:ENABLED|INTERVAL_MINUTES|INITIAL_DELAY_SECONDS|BATCH_SIZE|MAX_BATCHES_PER_RUN)|DB_RETENTION_(?:AUDIT_DAYS|AUDIT_CRITICAL_DAYS|LOGIN_SESSION_HOURS|ATTEMPT_SESSION_DAYS|NOTIFICATION_READ_DAYS|NOTIFICATION_UNREAD_DAYS|AUTH_TOKEN_HOURS))\s*=(.*)$') {
        $key = $Matches[1]
        $value = $Matches[2]
        if (!(Test-Path "Env:$key") -and $value.Length -ne 0) { Set-Item -LiteralPath "Env:$key" -Value $value }
    }
}
if (!$env:ONLINE_EXAM_WS_ORIGINS) {
    $env:ONLINE_EXAM_WS_ORIGINS = "http://127.0.0.1:$Port,http://localhost:$Port"
}
$base = Join-Path $root '.local/tomcat-vscode'
$build = Join-Path $base 'build'
foreach ($dir in @((Join-Path $root '.local'), $base, $build)) {
    $item = Get-Item -LiteralPath $dir -ErrorAction SilentlyContinue
    if ($item -and ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Local build directory must not be a junction or symlink.'
    }
}
if (![IO.Path]::GetFullPath($build).StartsWith($root.TrimEnd('\') + '\.local\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Local build directory must stay under the workspace.'
}
$mavenArgs = @("-Donlineexam.buildDirectory=$build", 'clean', 'package')
if ($Offline) { $mavenArgs = @('-o') + $mavenArgs }
& .\mvnw.cmd @mavenArgs
if ($LASTEXITCODE) { exit $LASTEXITCODE }
foreach ($dir in 'conf','logs','temp','work','webapps') {
    New-Item -ItemType Directory -Force (Join-Path $base $dir) | Out-Null
}
foreach ($file in 'web.xml','catalina.properties') { Copy-Item "$tomcat/conf/$file" "$base/conf/$file" -Force }
@"
<Server port="-1"><Service name="Catalina">
  <Connector address="127.0.0.1" port="$Port" protocol="HTTP/1.1"/>
  <Engine name="Catalina" defaultHost="localhost">
    <Host name="localhost" appBase="webapps" unpackWARs="false" autoDeploy="false"/>
  </Engine>
</Service></Server>
"@ | Set-Content -Encoding UTF8 "$base/conf/server.xml"
Copy-Item (Join-Path $build 'online-exam.war') "$base/webapps/online-exam.war" -Force
Write-Host "After Tomcat startup: http://127.0.0.1:$Port/online-exam/home (Ctrl+C to stop)"
& $java "-Dcatalina.home=$tomcat" "-Dcatalina.base=$base" "-Djava.io.tmpdir=$base/temp" -cp "$tomcat/bin/bootstrap.jar;$tomcat/bin/tomcat-juli.jar" org.apache.catalina.startup.Bootstrap start
exit $LASTEXITCODE
