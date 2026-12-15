Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$AwsConfig = Import-PowerShellDataFile (Join-Path $PSScriptRoot 'production.psd1')
$AwsRepository = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path

function Get-AwsSessionClient {
    param([string]$Profile)
    if (!$Profile) { $Profile = $AwsConfig.OperatorProfile }
    if ($Profile -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]*$' -or
        $AwsConfig.InstanceId -notmatch '^i-[0-9a-f]{17}$' -or $AwsConfig.Region -notmatch '^[a-z]{2}-[a-z]+-[0-9]+$') {
        throw 'Invalid AWS profile, region or instance ID.'
    }
    $cli = Get-Command aws.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (!$cli) { throw 'Install AWS CLI v2 and open a new terminal. See docs/AWS-DEPLOYMENT.md.' }
    if (!(Get-Command session-manager-plugin.exe -CommandType Application -ErrorAction SilentlyContinue)) {
        throw 'Install the AWS Session Manager plugin and open a new terminal. See docs/AWS-DEPLOYMENT.md.'
    }
    $options = @('--profile',$Profile,'--region',$AwsConfig.Region,'--no-cli-pager','--cli-connect-timeout','8','--cli-read-timeout','15')
    $identity = & $cli.Source @options sts get-caller-identity --query Arn --output text
    if ($LASTEXITCODE -ne 0) {
        throw "AWS profile '$Profile' could not authenticate. Run aws login --profile $Profile or use aws sso login for an IAM Identity Center profile."
    }
    if ("$identity" -notmatch '^arn:aws:(sts|iam)::[0-9]{12}:(assumed-role|user|federated-user)/' -or
        "$identity" -match '/(online-exam-media-service|OnlineExamEC2Role)(/|$)') {
        throw 'Use the operator identity for Session Manager.'
    }
    [pscustomobject]@{ Executable=$cli.Source; Options=$options; Profile=$Profile }
}

function Initialize-AwsSsh {
    param([string]$HostName, [string]$KeyFile, [string]$KnownHostAlias,
          [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile)
    if ($Transport -eq 'Ssm') {
        if ($HostName) { throw '-SshHost applies only to direct SSH.' }
        $HostName = $AwsConfig.InstanceId
        if (!$KnownHostAlias) { $KnownHostAlias = $AwsConfig.SshHostKeyAlias }
    } elseif ($AwsProfile) {
        throw '-AwsProfile requires -Transport Ssm.'
    }
    if (!$HostName) { $HostName = $AwsConfig.SshHost }
    if (!$KnownHostAlias -and $HostName -eq $AwsConfig.SshHost) { $KnownHostAlias = $AwsConfig.SshHostKeyAlias }
    if (!$KeyFile) { $KeyFile = Join-Path $env:USERPROFILE $AwsConfig.KeyFromUserProfile }
    if ($HostName -notmatch '^[a-z0-9][a-z0-9.-]+$' -or $AwsConfig.SshUser -notmatch '^[a-z][a-z0-9_-]*$' -or
        ($KnownHostAlias -and $KnownHostAlias -notmatch '^[a-z0-9][a-z0-9.-]+$')) { throw 'Invalid SSH destination or host key alias.' }
    $script:AwsTarget = "$($AwsConfig.SshUser)@$HostName"
    $script:AwsOptions = @('-o','BatchMode=yes','-o','StrictHostKeyChecking=yes','-o','IdentitiesOnly=yes',
        '-o','ForwardAgent=no','-o','ClearAllForwardings=yes','-o','ConnectTimeout=8',
        '-o','ServerAliveInterval=15','-o','ServerAliveCountMax=3','-i',(Get-Item -LiteralPath $KeyFile -ErrorAction Stop).FullName)
    if ($KnownHostAlias) { $script:AwsOptions += @('-o',"HostKeyAlias=$KnownHostAlias") }
    $script:AwsSsh = (Get-Command ssh.exe -CommandType Application).Source
    $script:AwsTransport = $Transport
    if ($Transport -eq 'Ssm') {
        $client = Get-AwsSessionClient $AwsProfile
        $proxy = "aws.exe $($client.Options -join ' ') ssm start-session --target %h --document-name AWS-StartSSHSession --parameters portNumber=%p"
        # An explicit config and proxy keep this transport independent of local Host rules.
        $script:AwsOptions += @('-F','NUL','-o','Port=22','-o',"ProxyCommand=$proxy")
    }
}

function Get-AwsWar {
    param([string]$Path, [string]$ExpectedSha, [switch]$Mobile, [switch]$Build, [string]$MavenPath)
    if (([int]$Mobile.IsPresent + [int]$Build.IsPresent + [int][bool]$Path) -ne 1) {
        throw 'Choose exactly one of -Mobile, -War, or -Build.'
    }
    if (!$Path -and $ExpectedSha) { throw '-Sha256 is only used with -War.' }
    if ($MavenPath -and !$Build) { throw '-MavenPath is only used with -Build.' }
    if ($Mobile) {
        $Path = Join-Path $AwsRepository $AwsConfig.MobileWar
        $ExpectedSha = $AwsConfig.MobileSha256
    }
    if ($Build) {
        $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/javac.exe' } else { (Get-Command javac.exe -CommandType Application).Source }
        $version = & $java -version
        if ($LASTEXITCODE -ne 0 -or "$version" -notmatch 'javac (\d+)' -or [int]$Matches[1] -lt 21) { throw 'Build requires JDK 21+.' }
        $migrations = Get-ChildItem (Join-Path $AwsRepository 'database/migrations') -Filter 'V*__*.sql'
        $latest = $migrations | ForEach-Object { if ($_.Name -match '^V(\d+)__') {[int]$Matches[1]} } | Measure-Object -Maximum
        if ($latest.Maximum -notin @(15,16,17)) { throw 'Source migration baseline differs from the V15/V16/V17 contract.' }
        $buildDirectory = "target/aws-build/$([guid]::NewGuid().ToString('N'))"
        $maven = if ($MavenPath) { (Get-Item -LiteralPath $MavenPath).FullName } else { Join-Path $AwsRepository 'mvnw.cmd' }
        Push-Location $AwsRepository
        try {
            & $maven "-Donlineexam.buildDirectory=$buildDirectory" clean package | Out-Host
            if ($LASTEXITCODE -ne 0) { throw 'Maven build failed.' }
        } finally { Pop-Location }
        $Path = Join-Path $AwsRepository "$buildDirectory/online-exam.war"
    } elseif ($ExpectedSha -notmatch '^[0-9a-fA-F]{64}$') {
        throw 'A prebuilt WAR requires a 64-digit SHA-256.'
    }
    $file = Get-Item -LiteralPath $Path
    if ($file.PSIsContainer -or !$file.Length -or $file.Extension -ne '.war') { throw 'Expected a nonempty .war file.' }
    $actual = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($ExpectedSha -and $actual -ne $ExpectedSha) { throw 'Artifact SHA-256 mismatch. No SSH connection was started.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($file.FullName)
    try {
        foreach ($entry in @('WEB-INF/web.xml','assets/css/app.css','assets/js/webcam.js')) {
            if (!$zip.GetEntry($entry)) { throw "WAR is missing $entry." }
        }
    } finally { $zip.Dispose() }
    [pscustomobject]@{ Path=$file.FullName; Sha=$actual; Length=$file.Length }
}

function Invoke-AwsSsh {
    param([string]$Command)
    & $script:AwsSsh @script:AwsOptions $script:AwsTarget $Command
    Assert-AwsSshExit $LASTEXITCODE 'SSH or remote operation'
}

function Assert-AwsSshExit {
    param([int]$ExitCode, [string]$Action)
    if ($ExitCode -eq 0) { return }
    if ($ExitCode -eq 255 -and $script:AwsTransport -eq 'Ssm') {
        throw "$Action failed over SSM (exit 255). Check the AWS profile session, managed node Online state, session permissions and pinned SSH host key."
    }
    throw "$Action failed (exit $ExitCode)."
}
function Invoke-AwsScript {
    param([string]$Action, [string[]]$RemoteArguments = @())
    foreach ($word in @($Action, $AwsConfig.PublicHost) + $RemoteArguments) {
        if ($word -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]*$') { throw 'Unsafe remote argument.' }
    }
    # Base64 transports the repo script as LF bytes through Windows PowerShell's native text pipe.
    $body = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'production.sh')).Replace("`r`n", "`n")
    $payload = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($body))
    $command = 'base64 -di | sudo -n /bin/bash -s -- ' + (@($Action,$AwsConfig.PublicHost) + $RemoteArguments -join ' ')
    # pipefail ensures decoding failures also fail the call.
    $payload | & $script:AwsSsh @script:AwsOptions $script:AwsTarget "bash -o pipefail -c '$command'"
    Assert-AwsSshExit $LASTEXITCODE "AWS $Action"
}

function Assert-AwsApproval {
    param([switch]$Apply, [string]$Confirmation, [string]$Operation)
    if ($Apply -and $Confirmation -cne $Operation) { throw "Use -Apply -ConfirmProduction $Operation to authorize this Production operation." }
}
