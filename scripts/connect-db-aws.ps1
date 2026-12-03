[CmdletBinding()]
param([ValidateRange(1024,65535)][int]$LocalPort=13306, [string]$AwsProfile)
. "$PSScriptRoot/aws/common.ps1"

if ([System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $LocalPort) {
    throw "Local TCP port $LocalPort is already in use. Pick a different -LocalPort."
}

$client = Get-AwsSessionClient $AwsProfile
$options = $client.Options
Write-Host "Keep this terminal open. Once the session is ready, connect Workbench to 127.0.0.1:$LocalPort (Standard TCP/IP). Ctrl+C closes the tunnel."
& $client.Executable @options ssm start-session --target $AwsConfig.InstanceId `
    --document-name $AwsConfig.MysqlSessionDocument --parameters "localPortNumber=$LocalPort"
if ($LASTEXITCODE -ne 0) {
    throw "SSM DB tunnel failed (exit $LASTEXITCODE). Check the AWS profile session, managed node and MySQL session document."
}
