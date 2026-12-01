param(
    [Parameter(Mandatory = $true)][string]$TomcatHome,
    [int]$Port = 18080,
    [string]$ArtifactDirectory,
    [switch]$AuthMysql,
    [switch]$RoleMysql,
    [switch]$SubjectMysql,
    [switch]$OfferingMysql,
    [switch]$EnrollmentMysql,
    [switch]$ClassMysql,
    [switch]$CatalogMysql,
    [switch]$ExamMysql,
    [switch]$AttemptMysql,
    [switch]$VerifyRestart,
    [switch]$InteractivePasswords
)
$ErrorActionPreference = 'Stop'

if ($ExamMysql) { $CatalogMysql = $true }
$root = Split-Path $PSScriptRoot -Parent
$base = Join-Path $root 'target/tomcat-smoke'
if (!$ArtifactDirectory) { $ArtifactDirectory = Join-Path $root 'target' }
$artifact = (Resolve-Path -LiteralPath $ArtifactDirectory).Path
$war = Join-Path $artifact 'online-exam.war'
$warClasses = Join-Path $artifact 'online-exam/WEB-INF/classes'
$warLib = Join-Path $artifact 'online-exam/WEB-INF/lib'
if (!(Test-Path $war)) { throw 'Build WAR first: .\mvnw.cmd clean verify' }
if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME to a JDK 21+ directory first.' }
if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
    throw "Port $Port is in use. Choose another -Port."
}
foreach ($dir in @('conf', 'logs', 'temp', 'webapps', 'work')) {
    New-Item -ItemType Directory -Force (Join-Path $base $dir) | Out-Null
}
# Copy only standard runtime config; do not copy users, realms or deployed apps.
foreach ($file in @('web.xml', 'catalina.properties')) {
    Copy-Item (Join-Path $TomcatHome "conf/$file") (Join-Path $base "conf/$file")
}
$liveTls=''
if ($env:LIVE_CAMERA_TEST -eq '1' -and $AttemptMysql -and $Port -eq 18085) {
    $cert=Join-Path $base 'conf/live-fixture.p12'
    if (!(Test-Path $cert)) {
        & "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -alias local -keyalg RSA -storetype PKCS12 -keystore $cert -storepass localfixture -dname 'CN=127.0.0.1' -ext 'SAN=IP:127.0.0.1' -validity 10
        if ($LASTEXITCODE) {throw 'Scratch TLS fixture failed'}
    }
    $liveTls='<Connector address="127.0.0.1" port="18445" SSLEnabled="true" scheme="https" secure="true"><SSLHostConfig><Certificate certificateKeystoreFile="conf/live-fixture.p12" certificateKeystorePassword="localfixture" type="RSA"/></SSLHostConfig></Connector>'
}
@"
<Server port="-1">
  <Service name="Catalina">
    <Connector address="127.0.0.1" port="$Port" protocol="HTTP/1.1" />
    $liveTls
    <Engine name="Catalina" defaultHost="localhost">
      <Host name="localhost" appBase="webapps" unpackWARs="false" autoDeploy="false">
        <Valve className="org.apache.catalina.valves.AccessLogValve" pattern="%t %m %U %s %D" />
      </Host>
    </Engine>
  </Service>
</Server>
"@ | Set-Content -Encoding UTF8 (Join-Path $base 'conf/server.xml')
Copy-Item $war (Join-Path $base 'webapps/online-exam.war')
if ($AttemptMysql -and $env:DB_URL -match '^jdbc:mysql://127\.0\.0\.1:13367/role_test_[a-f0-9]{32}$') {
    $env:ONLINE_EXAM_WS_ORIGINS="http://127.0.0.1:$Port"
    if ($liveTls) {$env:ONLINE_EXAM_WS_ORIGINS+=',https://127.0.0.1:18445'}
    $env:WS_FIXTURE_MARKER=Join-Path $base ("signal-"+[guid]::NewGuid())
    $fixture=Join-Path $base 'fixture'
    $classes=Join-Path $fixture 'WEB-INF/classes'
    New-Item -ItemType Directory -Force $classes | Out-Null
    & "$env:JAVA_HOME/bin/javac.exe" -cp "$TomcatHome/lib/*;$warClasses" -d $classes "$root/scripts/SocketPublisherFixture.java"
    if($LASTEXITCODE){throw 'Cannot compile socket fixture'}
    & "$env:JAVA_HOME/bin/jar.exe" uf "$base/webapps/online-exam.war" -C $fixture WEB-INF
    if($LASTEXITCODE){throw 'Cannot package scratch socket fixture'}
}
$classpath = (Join-Path $TomcatHome 'bin/bootstrap.jar') + ';' + (Join-Path $TomcatHome 'bin/tomcat-juli.jar')
$classpath += ";$warLib/*"
$javaArgs = @('-Djdbc.drivers=com.mysql.cj.jdbc.Driver', "-Dcatalina.home=`"$TomcatHome`"", "-Dcatalina.base=`"$base`"",
    "-Djava.io.tmpdir=`"$base/temp`"", '-cp', "`"$classpath`"", 'org.apache.catalina.startup.Bootstrap', 'start')
$process = Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin/java.exe') -ArgumentList $javaArgs `
    -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $base 'logs/stdout.log') `
    -RedirectStandardError (Join-Path $base 'logs/stderr.log')
try {
    $url = "http://127.0.0.1:$Port/online-exam"
    $ready = $false
    for ($i = 0; $i -lt 40; $i++) {
        if ($process.HasExited) { throw "Tomcat exited. See $base/logs/stderr.log" }
        try {
            $response = Invoke-WebRequest "$url/home" -UseBasicParsing -TimeoutSec 2
            if ($response.StatusCode -eq 200) { $ready = $true; break }
        } catch { Start-Sleep -Milliseconds 500 }
    }
    if (!$ready) { throw "Tomcat did not become ready. See $base/logs/stderr.log" }
    if ($response.Content -notmatch 'Hệ thống Thi Trắc Nghiệm' -or
        $response.Content -notmatch 'Nền tảng tổ chức kiểm tra') { throw 'JSP output/UTF-8 mismatch' }
    Write-Output 'PASS /home: HTTP 200, landing page rendered, UTF-8 intact'
    $welcome = Invoke-WebRequest "$url/" -UseBasicParsing
    if ($welcome.StatusCode -ne 200 -or $welcome.Content -notmatch 'Nền tảng tổ chức kiểm tra') { throw 'Welcome mapping failed' }
    Write-Output 'PASS /: welcome mapping'
    $css = Invoke-WebRequest "$url/assets/css/app.css" -UseBasicParsing
    if ($css.StatusCode -ne 200 -or $css.Content -notmatch 'font-family') { throw 'CSS failed' }
    Write-Output 'PASS /assets/css/app.css: HTTP 200'
    $status = 0
    try { $null = Invoke-WebRequest "$url/WEB-INF/views/home.jsp" -UseBasicParsing }
    catch { if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode } else { throw } }
    if ($status -ne 404) { throw "Expected protected JSP HTTP 404; got $status" }
    Write-Output 'PASS /WEB-INF/views/home.jsp: HTTP 404'
    $login = Invoke-WebRequest "$url/login" -UseBasicParsing -SessionVariable browser
    if ($login.Content -notmatch 'name="csrf" value="[0-9a-f-]{36}"') { throw 'Login CSRF missing' }
    foreach ($path in 'admin/account','teacher/account','student/account','admin/users','admin/users/new','admin/users/edit?id=1','admin/users/lock','admin/users/unlock','admin/users/roles') {
        $guest = Invoke-WebRequest "$url/$path" -WebSession $browser -UseBasicParsing
        if ($guest.BaseResponse.ResponseUri.AbsolutePath -ne '/online-exam/login') { throw "Guest reached $path" }
    }
    foreach ($case in @(@('GET','logout',405),@('POST','logout',403),@('POST','login',403))) {
        $status = 0
        try { $null = Invoke-WebRequest "$url/$($case[1])" -Method $case[0] -UseBasicParsing -WebSession $browser }
        catch { if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode } else { throw } }
        if ($status -ne $case[2]) { throw "Unexpected status $status for $case" }
    }
    Write-Output 'PASS login JSP, guest redirects, logout method and missing CSRF'
    foreach ($path in 'admin/users/new','admin/users/edit','admin/users/lock','admin/users/unlock','admin/users/roles') {
        foreach ($body in @{},@{csrf='invalid'}) {
            $status = 0
            try { $null = Invoke-WebRequest "$url/$path" -Method Post -Body $body -WebSession $browser -UseBasicParsing }
            catch { if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode } else { throw } }
            if ($status -ne 403) { throw "Expected CSRF denial for $path" }
        }
    }
    Write-Output 'PASS create/edit guest redirects and POST missing/invalid CSRF'
    if ($AttemptMysql -or $RoleMysql -or $SubjectMysql -or $OfferingMysql -or $EnrollmentMysql -or $ClassMysql -or $CatalogMysql) {
        $classes = Join-Path $root 'target/role-check'
        New-Item -ItemType Directory -Force $classes | Out-Null
        $cp = "$warClasses;$warLib/*;$classes"
        & "$env:JAVA_HOME/bin/javac.exe" -encoding UTF-8 -cp $cp -d $classes "$root/scripts/VerifyRoles.java" "$root/scripts/AcceptAuth.java" "$root/scripts/VerifySubjects.java" "$root/scripts/VerifyOfferings.java" "$root/scripts/VerifyEnrollments.java" "$root/scripts/VerifyClasses.java" "$root/scripts/VerifyQuestionCatalog.java" "$root/scripts/VerifyExams.java" "$root/scripts/VerifyAttempts.java" "$root/scripts/VerifyDashboardSocket.java" "$root/scripts/VerifyNestedCommit.java"
        if ($LASTEXITCODE) { throw 'Role test compilation failed' }
        $suite = if ($SubjectMysql -or $OfferingMysql -or $EnrollmentMysql -or $ClassMysql -or $CatalogMysql) { 'VerifySubjects' } else { 'VerifyRoles' }
        $options = @("$Port")
        if ($CatalogMysql) { $options += 'catalog' }
        elseif ($ClassMysql) { $options += 'classes' }
        elseif ($EnrollmentMysql) { $options += 'enrollments' }
        elseif ($OfferingMysql) { $options += 'offerings' }
        if ($ExamMysql) { $options += 'exams' }
        if ($AttemptMysql) {
            $suite = 'VerifyAttempts'; $options = @("$Port")
            if ($VerifyRestart) { $options += 'restart' }
        }
        $env:WS_FIXTURE_TOMCAT_PID=$process.Id.ToString()
        # Java's logger writes routine diagnostics to stderr. Windows PowerShell
        # must use the suite's exit code, rather than treating those lines as failures.
        $previousErrorAction = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            & "$env:JAVA_HOME/bin/java.exe" -cp $cp $suite @options 2>&1 | ForEach-Object { $_.ToString() }
            $suiteExit = $LASTEXITCODE
        } finally { $ErrorActionPreference = $previousErrorAction }
        if ($suiteExit) { throw 'Role acceptance failed' }
    }
    if ($AuthMysql) {
        $options = @("$Port")
        if ($InteractivePasswords) { $options += 'interactive' }
        & "$env:JAVA_HOME/bin/java.exe" -cp "$warClasses;$warLib/*" "$root/scripts/AcceptAuth.java" @options
        if ($LASTEXITCODE) { throw 'Auth acceptance failed' }
    }
} finally {
    if (!$process.HasExited) { Stop-Process -Id $process.Id; $process.WaitForExit() }
}
