[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$')][string]$Owner,
    [Parameter(Mandatory)][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$Sha256,
    [switch]$RestoreBackup, [switch]$Apply, [string]$ConfirmProduction,
    [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile
)
. "$PSScriptRoot/aws/common.ps1"
Assert-AwsApproval -Apply:$Apply -Confirmation $ConfirmProduction -Operation RECOVER
if (!$Apply) {
    Write-Host 'Plan only. Check status-aws.ps1 for the actual gate owner and current WAR checksum.'
    return
}
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
$mode = if ($RestoreBackup) { 'restore-backup' } else { 'reopen' }
Invoke-AwsScript -Action 'gate-recover' -RemoteArguments @($Owner,$Sha256.ToLowerInvariant(),$mode)
