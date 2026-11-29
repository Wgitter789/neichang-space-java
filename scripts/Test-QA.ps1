param([switch]$Java,[switch]$Live)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$qaRoot=Join-Path $projectRoot '.local/qa'
$config=Import-Clixml -LiteralPath (Join-Path $qaRoot 'environment.xml')
if($config.Database -ne 'neichang_space_qa' -or $config.DatabasePort -eq 3306){throw 'Refusing to run destructive test fixtures outside the isolated QA instance.'}
$names=@('DB_URL','DB_USER','DB_PASSWORD','MYSQL_PWD','QA_DB_PORT','QA_DB_NAME','QA_DB_USER')
$saved=@{};foreach($name in $names){$saved[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
Push-Location $projectRoot
try {
    $env:DB_URL="jdbc:mysql://127.0.0.1:$($config.DatabasePort)/$($config.Database)?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
    $env:DB_USER=$config.DatabaseUser
    $env:DB_PASSWORD=[PSCredential]::new('qa',$config.DatabasePassword).GetNetworkCredential().Password
    if($Java){& ./scripts/Invoke-Maven.ps1 -Arguments @('-B','-ntp','test');if($LASTEXITCODE -ne 0){throw 'QA Java tests failed.'}}
    else {
        $env:MYSQL_PWD=$env:DB_PASSWORD;$env:QA_DB_PORT=[string]$config.DatabasePort;$env:QA_DB_NAME=$config.Database;$env:QA_DB_USER=$config.DatabaseUser
        $args=@('scripts/qa_workflows.py','--report','.local/qa/workflows-report.json');if($Live){$args+='--live'}
        & python @args
        if($LASTEXITCODE -ne 0){throw 'Multi-account acceptance failed; see .local/qa/workflows-report.json.'}
    }
} finally {foreach($name in $names){[Environment]::SetEnvironmentVariable($name,$saved[$name],'Process')};Pop-Location}
