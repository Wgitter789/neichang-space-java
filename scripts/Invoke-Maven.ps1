param([string[]]$Arguments = @('-B', '-ntp', 'test'))
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$credentialPath = Join-Path $projectRoot '.local/database.credential.xml'
$savedUser = $env:DB_USER
$savedPassword = $env:DB_PASSWORD
Push-Location $projectRoot
try {
    if (-not $env:DB_PASSWORD -and (Test-Path -LiteralPath $credentialPath)) {
        $credential = Import-Clixml -LiteralPath $credentialPath
        $env:DB_USER = $credential.UserName
        $env:DB_PASSWORD = $credential.GetNetworkCredential().Password
    }
    & ./mvnw.cmd @Arguments
    if ($LASTEXITCODE -ne 0) { throw 'Maven failed. See output above.' }
} finally {
    $env:DB_USER = $savedUser
    $env:DB_PASSWORD = $savedPassword
    $credential = $null
    Pop-Location
}
