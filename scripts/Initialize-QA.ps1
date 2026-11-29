param([int]$DatabasePort=3307)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$qaRoot=Join-Path $projectRoot '.local/qa'
$manifest=Join-Path $qaRoot 'environment.xml'
if(Test-Path -LiteralPath $manifest){throw 'QA environment already exists; reuse scripts/Start-QA.ps1.'}
& (Join-Path $PSScriptRoot 'Backup-Database.ps1') -Label before-floating-agent-qa
New-Item -ItemType Directory -Path $qaRoot -Force | Out-Null
# MySQL on Windows can misread non-ASCII datadir/init-file paths. Keep its
# private instance under an ASCII temp path; retain encrypted metadata in .local.
$instanceRoot=Join-Path ([IO.Path]::GetTempPath()) ('neichang-space-qa-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $instanceRoot | Out-Null
$dataPath=Join-Path $instanceRoot 'data'
$mysqlRoot='C:/Program Files/MySQL/MySQL Server 8.0'
$server=Join-Path $mysqlRoot 'bin/mysqld.exe'
& $server --no-defaults --initialize-insecure "--basedir=$mysqlRoot" "--datadir=$dataPath" --console *> (Join-Path $qaRoot 'initialize.log')
if($LASTEXITCODE -ne 0){throw 'QA MySQL initialization failed; see .local/qa/initialize.log.'}
$dbSecret=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$rootSecret=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$initPath=Join-Path $instanceRoot 'bootstrap.sql'
$savedPwd=$env:MYSQL_PWD
try {
    @"
ALTER USER 'root'@'localhost' IDENTIFIED BY '$rootSecret';
CREATE DATABASE neichang_space_qa CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
CREATE USER 'qa_local'@'localhost' IDENTIFIED BY '$dbSecret';
GRANT ALL PRIVILEGES ON neichang_space_qa.* TO 'qa_local'@'localhost';
"@ | Set-Content -LiteralPath $initPath -Encoding utf8NoBOM
    $child=Start-Process -FilePath $server -ArgumentList @('--no-defaults',('--basedir="'+$mysqlRoot+'"'),('--datadir="'+$dataPath+'"'),('--init-file="'+$initPath+'"'),('--log-error="'+(Join-Path $instanceRoot 'server.err')+'"'),"--port=$DatabasePort",'--bind-address=127.0.0.1','--mysqlx=0','--innodb-buffer-pool-size=64M','--console') -WorkingDirectory $instanceRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $qaRoot 'mysql-stdout.log') -RedirectStandardError (Join-Path $qaRoot 'mysql-stderr.log')
    $env:MYSQL_PWD=$dbSecret
    $ready=$false
    for($attempt=0;$attempt -lt 30;$attempt++){
        & (Join-Path $mysqlRoot 'bin/mysql.exe') --protocol=TCP --host=127.0.0.1 "--port=$DatabasePort" --user=qa_local --connect-timeout=1 --database=neichang_space_qa --execute='SELECT 1' *> $null
        if($LASTEXITCODE -eq 0){$ready=$true;break}
        if($child.HasExited){throw 'QA MySQL stopped; inspect .local/qa/mysql-stderr.log.'}
        Start-Sleep -Milliseconds 500
    }
    if(-not $ready){throw 'QA MySQL did not become ready.'}
    [pscustomobject]@{
        DatabasePort=$DatabasePort;Database='neichang_space_qa';DatabaseUser='qa_local';DatabasePid=$child.Id;InstanceRoot=$instanceRoot
        DatabasePassword=(ConvertTo-SecureString $dbSecret -AsPlainText -Force)
        RootPassword=(ConvertTo-SecureString $rootSecret -AsPlainText -Force)
        JwtKey=(ConvertTo-SecureString ([Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))) -AsPlainText -Force)
        ServiceKey=(ConvertTo-SecureString ([Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))) -AsPlainText -Force)
    } | Export-Clixml -LiteralPath $manifest
    Write-Output "Isolated QA MySQL ready on 127.0.0.1:$DatabasePort; credentials encrypted with DPAPI."
} finally {
    if(Test-Path -LiteralPath $initPath){Remove-Item -LiteralPath $initPath}
    $env:MYSQL_PWD=$savedPwd;$dbSecret=$null;$rootSecret=$null
}
