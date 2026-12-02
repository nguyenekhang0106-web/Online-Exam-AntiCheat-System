# Run against a stopped, already migrated fixture. The source directory is never opened by mysqld.
param(
    [Parameter(Mandatory)][string]$ScratchSource,
    [string]$ArtifactDirectory='target/evidence-s3-war',
    [string]$MysqlBin='C:\Program Files\MySQL\MySQL Server 9.6\bin'
)
$ErrorActionPreference='Stop'
$target=(Resolve-Path -LiteralPath 'target').Path
$source=Get-Item -LiteralPath $ScratchSource
if(!$source.PSIsContainer -or $source.Parent.FullName -ne $target -or
   $source.Name -notmatch '^scratch-[0-9a-f]{32}$' -or ($source.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw 'Use a stopped target/scratch-<uuid> fixture.'
}
if(netstat -ano -p tcp | Select-String ':(13367|13371)\s+\S+\s+LISTENING'){throw 'Scratch port in use'}
$schemas=@(Get-ChildItem -LiteralPath $source.FullName -Directory | Where-Object {$_.Name -match '^role_test_[a-f0-9]{32}$'})
if($schemas.Count -ne 1){throw 'Expected exactly one role_test schema.'}
$id=[guid]::NewGuid().ToString('N')
$data=Join-Path $target "evidence-s3-mysql-$id"
$files=Join-Path $target "evidence-s3-files-$id"
$classes=Join-Path $target "evidence-s3-classes-$id"
Copy-Item -LiteralPath $source.FullName -Destination $data -Recurse
New-Item -ItemType Directory $files,$classes | Out-Null
$sourceImages=$source.FullName+'-evidence'
if (Test-Path -LiteralPath $sourceImages) {
    Get-ChildItem -LiteralPath $sourceImages -File -Filter '*.jpg' | Copy-Item -Destination $files
}
$artifact=(Resolve-Path -LiteralPath $ArtifactDirectory).Path
$cp="$artifact/online-exam/WEB-INF/classes;$artifact/online-exam/WEB-INF/lib/*"
& "$env:JAVA_HOME/bin/javac.exe" --release 21 -cp $cp -d $classes scripts/VerifyEvidenceStorage.java
if($LASTEXITCODE){throw 'Evidence test compile failed'}
$server=Start-Process "$MysqlBin/mysqld.exe" -ArgumentList @('--no-defaults',"--datadir=$data",'--port=13371','--bind-address=127.0.0.1','--mysqlx=OFF','--skip-log-bin') -WindowStyle Hidden -PassThru
$client=@('--no-defaults','--host=127.0.0.1','--port=13371','--protocol=tcp','--user=root','--batch','--raw','--skip-column-names')
try{
    $ready=$false
    for($i=0;$i -lt 60;$i++){
        if(netstat -ano -p tcp | Select-String '127\.0\.0\.1:13371\s+\S+\s+LISTENING'){
            $actual=& "$MysqlBin/mysql.exe" @client -e 'SELECT @@datadir'
            if($LASTEXITCODE -ne 0 -or [IO.Path]::GetFullPath($actual).TrimEnd('\') -ne $data){throw 'Unexpected MySQL datadir on test port'}
            $ready=$true
            break
        }
        Start-Sleep -Milliseconds 500
    }
    if(!$ready){throw 'Cloned MySQL did not bind the test port.'}
    & "$env:JAVA_HOME/bin/java.exe" -cp "$classes;$cp" vn.edu.onlineexam.service.VerifyEvidenceStorage 13371 $schemas[0].Name $files
    if($LASTEXITCODE){throw 'Evidence storage test failed'}
}finally{
    if($ready){
        & "$MysqlBin/mysqladmin.exe" --no-defaults --host=127.0.0.1 --port=13371 --protocol=tcp --user=root shutdown
    }elseif(!$server.HasExited){
        Stop-Process -Id $server.Id
    }
}
