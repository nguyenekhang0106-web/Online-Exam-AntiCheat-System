[CmdletBinding()]
param([ValidateRange(1,1440)][int]$Minutes=60, [string]$SshHost, [string]$KeyPath, [string]$HostKeyAlias,
    [ValidateSet('Direct','Ssm')][string]$Transport='Ssm', [string]$AwsProfile)
. "$PSScriptRoot/aws/common.ps1"
Initialize-AwsSsh $SshHost $KeyPath $HostKeyAlias -Transport $Transport -AwsProfile $AwsProfile
Invoke-AwsScript -Action logs -RemoteArguments @($Minutes.ToString())
