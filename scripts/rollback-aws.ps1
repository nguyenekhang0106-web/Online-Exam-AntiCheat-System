[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$')][string]$BackupId,
    [switch]$Apply, [string]$ConfirmProduction, [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile
)
. "$PSScriptRoot/aws/common.ps1"
Assert-AwsApproval -Apply:$Apply -Confirmation $ConfirmProduction -Operation ROLLBACK
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
$mode = if ($Apply) { 'rollback' } else { 'rollback-plan' }
Invoke-AwsScript -Action $mode -RemoteArguments @($BackupId)
