$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$previous=$env:MYSQL_PWD
Push-Location $projectRoot
try {
    & ./scripts/Backup-Database.ps1 -Label before-ai-demo-tags
    & node scripts/ai-tags-sql.mjs
    if($LASTEXITCODE -ne 0){throw 'Tag preparation failed.'}
    $credential=Import-Clixml -LiteralPath .local/database.credential.xml
    $env:MYSQL_PWD=$credential.GetNetworkCredential().Password
    Get-Content -LiteralPath .local/ai-demo-tags.sql -Raw -Encoding utf8 | & 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe' --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$($credential.UserName)" --database=neichang_space_java --default-character-set=utf8mb4
    if($LASTEXITCODE -ne 0){throw 'Demo tag import failed; Flyway V9 is required.'}
} finally {$env:MYSQL_PWD=$previous;$credential=$null;Pop-Location}
