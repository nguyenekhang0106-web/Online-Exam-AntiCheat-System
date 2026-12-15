[CmdletBinding()]
param(
    [switch]$Mobile, [string]$War, [string]$Sha256, [switch]$Build, [string]$MavenPath,
    [switch]$LocalOnly, [switch]$Apply, [string]$ConfirmProduction,
    [switch]$MigrateV16, [switch]$MigrateV17, [string]$BaselineSha256,
    [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile
)
. "$PSScriptRoot/aws/common.ps1"
if ($MigrateV16 -and $MigrateV17) { throw 'Select exactly one migration.' }
$migrating = $MigrateV16 -or $MigrateV17
$approval = if ($MigrateV17) { 'MIGRATE-V17' } elseif ($MigrateV16) { 'MIGRATE-V16' } else { 'DEPLOY' }
Assert-AwsApproval -Apply:$Apply -Confirmation $ConfirmProduction -Operation $approval
if ($Apply -and $LocalOnly) { throw '-LocalOnly cannot be combined with -Apply.' }
if ($migrating -and (!$War -or $BaselineSha256 -notmatch '^[0-9a-fA-F]{64}$')) {
    throw 'Migration requires -War, -Sha256 and the verified -BaselineSha256 for the current WAR.'
}
if ($BaselineSha256 -and !$migrating) { throw '-BaselineSha256 requires a migration.' }
$artifact = Get-AwsWar -Path $War -ExpectedSha $Sha256 -Mobile:$Mobile -Build:$Build -MavenPath $MavenPath
Write-Host "WAR verified locally $($artifact.Sha) [$($artifact.Length) bytes]"
if ($MigrateV17) {
    $migration = Get-Item -LiteralPath (Join-Path $AwsRepository 'database/migrations/V17__sequential_and_review.sql')
    $migrationSha = (Get-FileHash -LiteralPath $migration.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($migrationSha -ne 'edd83ce2348f435d32bc6f3b89d4c3e7895d255442f6a27182184a8913d227f5') {
        throw 'Migration bytes differ from the reviewed V17 SQL.'
    }
} elseif ($MigrateV16) {
    $migration = Get-Item -LiteralPath (Join-Path $AwsRepository 'database/migrations/V16__add_attempt_audio_plays.sql')
    $migrationSha = (Get-FileHash -LiteralPath $migration.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($migrationSha -ne 'b9597583a7ebc882380787926bf603497b14d67dfeef81b130248ceec1554590') {
        throw 'Migration bytes differ from the reviewed V16 SQL.'
    }
    Write-Host "V16 migration verified locally $migrationSha"
}
if ($LocalOnly) { return }
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
$operation = if ($MigrateV17) { 'deploy-v17' } elseif ($MigrateV16) { 'deploy-v16' } else { 'deploy' }
$mode = if ($Apply) { "$operation-check" } else { "$operation-plan" }
$preflight = @($artifact.Length.ToString())
if ($migrating) { $preflight += $BaselineSha256.ToLowerInvariant() }
Invoke-AwsScript -Action $mode -RemoteArguments $preflight
if (!$Apply) { return }

$id = [guid]::NewGuid().ToString('N')
$stage = "/tmp/online-exam-upload-$id"
$scp = (Get-Command scp.exe -CommandType Application).Source
try {
    Invoke-AwsSsh "umask 077; mkdir -m 700 -- $stage"
    & $scp @script:AwsOptions $artifact.Path "${script:AwsTarget}:$stage/release.war"
    Assert-AwsSshExit $LASTEXITCODE 'WAR upload'
    $staged = @($id,$artifact.Sha,$artifact.Length.ToString())
    if ($migrating) {
        & $scp @script:AwsOptions $migration.FullName "${script:AwsTarget}:$stage/migration.sql"
        Assert-AwsSshExit $LASTEXITCODE 'migration upload'
        $staged += $migrationSha,$BaselineSha256.ToLowerInvariant()
    }
    Invoke-AwsScript -Action $operation -RemoteArguments $staged
} finally {
    try { Invoke-AwsSsh "if test -d $stage; then rm -f -- $stage/release.war $stage/migration.sql && rmdir -- $stage; fi" }
    catch { Write-Warning "Staging cleanup needs verification on EC2 for $id." }
}
