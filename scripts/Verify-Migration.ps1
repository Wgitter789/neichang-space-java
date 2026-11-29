param([string]$Snapshot)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$credential = Import-Clixml -LiteralPath (Join-Path $projectRoot '.local/database.credential.xml')
$savedPassword = $env:MYSQL_PWD
$savedUser = $env:DB_USER
Push-Location $projectRoot
try {
    $env:MYSQL_PWD = $credential.GetNetworkCredential().Password
    $env:DB_USER = $credential.UserName
    if ($Snapshot) { & node scripts/verify-migration.mjs $Snapshot }
    else { & node scripts/verify-migration.mjs }
    if ($LASTEXITCODE -ne 0) { throw 'Migration comparison failed. See .local/migration-verification.json (no secrets).' }
} finally {
    $env:MYSQL_PWD = $savedPassword
    $env:DB_USER = $savedUser
    $credential = $null
    Pop-Location
}
