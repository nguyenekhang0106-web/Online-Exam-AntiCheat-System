[CmdletBinding()]
param([switch]$Apply, [string]$ConfirmProduction, [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile)
. "$PSScriptRoot/aws/common.ps1"
Assert-AwsApproval -Apply:$Apply -Confirmation $ConfirmProduction -Operation BACKUP
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
if ($Apply) { Invoke-AwsScript -Action backup }
else { Invoke-AwsScript -Action backup-plan }
