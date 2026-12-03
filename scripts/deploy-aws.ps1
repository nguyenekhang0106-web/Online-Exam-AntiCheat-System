[CmdletBinding()]
param(
    [switch]$Mobile, [string]$War, [string]$Sha256, [switch]$Build, [string]$MavenPath,
    [switch]$LocalOnly, [switch]$Apply, [string]$ConfirmProduction,
    [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile
)
. "$PSScriptRoot/aws/common.ps1"
Assert-AwsApproval -Apply:$Apply -Confirmation $ConfirmProduction -Operation DEPLOY
if ($Apply -and $LocalOnly) { throw '-LocalOnly cannot be combined with -Apply.' }
$artifact = Get-AwsWar -Path $War -ExpectedSha $Sha256 -Mobile:$Mobile -Build:$Build -MavenPath $MavenPath
Write-Host "WAR verified locally (V15 compatibility required) $($artifact.Sha) [$($artifact.Length) bytes]"
if ($LocalOnly) { return }
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
$mode = if ($Apply) { 'deploy-check' } else { 'deploy-plan' }
Invoke-AwsScript -Action $mode -RemoteArguments @($artifact.Length.ToString())
if (!$Apply) { return }

$id = [guid]::NewGuid().ToString('N')
$stage = "/tmp/online-exam-upload-$id"
$scp = (Get-Command scp.exe -CommandType Application).Source
try {
    Invoke-AwsSsh "umask 077; mkdir -m 700 -- $stage"
    & $scp @script:AwsOptions $artifact.Path "${script:AwsTarget}:$stage/release.war"
    Assert-AwsSshExit $LASTEXITCODE 'WAR upload'
    Invoke-AwsScript -Action deploy -RemoteArguments @($id,$artifact.Sha,$artifact.Length.ToString())
} finally {
    try { Invoke-AwsSsh "if test -d $stage; then rm -f -- $stage/release.war && rmdir -- $stage; fi" }
    catch { Write-Warning "Staging cleanup needs verification on EC2 for $id." }
}
