param([ValidateSet('Seed','Retire')][string]$Action = 'Seed')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
$previous = $env:MYSQL_PWD
try {
    & ./scripts/Backup-Database.ps1 -Label ('before-examples-' + $Action.ToLowerInvariant())
    & node scripts/examples-sql.mjs $Action.ToLowerInvariant()
    if ($LASTEXITCODE -ne 0) { throw 'Example preparation failed.' }
    $credential = Import-Clixml -LiteralPath '.local/database.credential.xml'
    $env:MYSQL_PWD = $credential.GetNetworkCredential().Password
    Get-Content -LiteralPath ('.local/examples-' + $Action.ToLowerInvariant() + '.sql') -Raw -Encoding utf8 | & 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe' --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$($credential.UserName)" --database=neichang_space_java --default-character-set=utf8mb4
    if ($LASTEXITCODE -ne 0) { throw 'Example update failed; transaction was not committed. Apply current Flyway migrations (including V6 inventory and V9 tags) first.' }
} finally { $env:MYSQL_PWD=$previous; $credential=$null; Pop-Location }
