param([int]$Port=8082,[int]$AIPort=8092,[switch]$NoAI,[switch]$Packaged)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$qaRoot=Join-Path $projectRoot '.local/qa'
. (Join-Path $PSScriptRoot 'PowerShell-Host.ps1')
$hostExecutable=Get-PowerShellExecutable
$child=$null
$config=Import-Clixml -LiteralPath (Join-Path $qaRoot 'environment.xml')
if($config.Database -ne 'neichang_space_qa' -or $config.DatabasePort -ne 3307){throw 'Invalid isolated QA database configuration.'}
$names=@('DB_URL','DB_USER','DB_PASSWORD','APP_JWT_KEY','AI_SERVICE_KEY','AI_SERVICE_URL','PUBLIC_ORIGIN','DEMO_MODE')
$saved=@{};foreach($name in $names){$saved[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
try {
    $env:DB_URL="jdbc:mysql://127.0.0.1:$($config.DatabasePort)/$($config.Database)?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
    $env:DB_USER=$config.DatabaseUser
    $env:DB_PASSWORD=[PSCredential]::new('qa',$config.DatabasePassword).GetNetworkCredential().Password
    $mysqlRoot='C:/Program Files/MySQL/MySQL Server 8.0'
    $savedMysqlPwd=$env:MYSQL_PWD
    try {
        $env:MYSQL_PWD=$env:DB_PASSWORD
        & (Join-Path $mysqlRoot 'bin/mysql.exe') --protocol=TCP --host=127.0.0.1 --port=3307 --user=qa_local --connect-timeout=1 --database=neichang_space_qa --execute='SELECT 1' *> $null
        if($LASTEXITCODE -ne 0){
            if(Get-NetTCPConnection -State Listen -LocalPort 3307 -ErrorAction SilentlyContinue){throw 'Port 3307 is occupied by a different or unavailable instance.'}
            $instanceRoot=[IO.Path]::GetFullPath($config.InstanceRoot)
            $expectedPrefix=Join-Path ([IO.Path]::GetTempPath()) 'neichang-space-qa-'
            if(-not $instanceRoot.StartsWith($expectedPrefix,[StringComparison]::OrdinalIgnoreCase)){throw 'QA data directory is outside its expected temporary root.'}
            $dataPath=Join-Path $instanceRoot 'data'
            $databaseChild=Start-Process -FilePath (Join-Path $mysqlRoot 'bin/mysqld.exe') -ArgumentList @('--no-defaults',('--basedir="'+$mysqlRoot+'"'),('--datadir="'+$dataPath+'"'),('--log-error="'+(Join-Path $instanceRoot 'server.err')+'"'),'--port=3307','--bind-address=127.0.0.1','--mysqlx=0','--innodb-buffer-pool-size=64M','--console') -WorkingDirectory $instanceRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $qaRoot 'mysql-stdout.log') -RedirectStandardError (Join-Path $qaRoot 'mysql-stderr.log')
            $ready=$false
            for($attempt=0;$attempt -lt 30;$attempt++){
                & (Join-Path $mysqlRoot 'bin/mysql.exe') --protocol=TCP --host=127.0.0.1 --port=3307 --user=qa_local --connect-timeout=1 --database=neichang_space_qa --execute='SELECT 1' *> $null
                if($LASTEXITCODE -eq 0){$ready=$true;break};Start-Sleep -Milliseconds 500
            }
            if(-not $ready){throw 'QA database did not become ready.'}
        }
    } finally {$env:MYSQL_PWD=$savedMysqlPwd}
    $env:APP_JWT_KEY=[PSCredential]::new('qa',$config.JwtKey).GetNetworkCredential().Password
    $env:AI_SERVICE_KEY=[PSCredential]::new('qa',$config.ServiceKey).GetNetworkCredential().Password
    $env:AI_SERVICE_URL="http://127.0.0.1:$AIPort";$env:PUBLIC_ORIGIN="http://127.0.0.1:$Port";$env:DEMO_MODE='true'
    if(-not $NoAI){
        $child=Start-Process -FilePath $hostExecutable -ArgumentList @('-NoProfile','-File',('"'+(Join-Path $PSScriptRoot 'Start-AI.ps1')+'"'),'-Port',$AIPort,'-JavaUrl',"http://127.0.0.1:$Port") -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $qaRoot 'ai-stdout.log') -RedirectStandardError (Join-Path $qaRoot 'ai-stderr.log')
    }
    & (Join-Path $PSScriptRoot 'Start-Dev.ps1') -Port $Port -Packaged:$Packaged
} finally {
    if($child -and -not $child.HasExited){& taskkill.exe /PID $child.Id /T /F *> $null}
    foreach($name in $names){[Environment]::SetEnvironmentVariable($name,$saved[$name],'Process')}
}
