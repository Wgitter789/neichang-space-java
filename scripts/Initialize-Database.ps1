param(
    [string]$MySql = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe',
    [string]$Administrator = 'root',
    [string]$HostName = '127.0.0.1',
    [int]$Port = 3306
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$credentialPath = Join-Path $projectRoot '.local/database.credential.xml'
if (Test-Path -LiteralPath $credentialPath) { throw 'Application credentials already exist. Reuse them rather than resetting a database user.' }
if (-not (Test-Path -LiteralPath $MySql)) { throw 'MySQL client not found. Pass -MySql with its full path.' }
$administratorSecret = Read-Host 'Enter the existing MySQL administrator password (not saved)' -AsSecureString
$administratorCredential = [PSCredential]::new($Administrator, $administratorSecret)
$appPassword = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$previousPassword = $env:MYSQL_PWD
try {
    $env:MYSQL_PWD = $administratorCredential.GetNetworkCredential().Password
    $sql = @"
CREATE DATABASE IF NOT EXISTS neichang_space_java CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
CREATE USER 'neichang_java'@'localhost' IDENTIFIED BY '$appPassword';
GRANT ALL PRIVILEGES ON neichang_space_java.* TO 'neichang_java'@'localhost';
"@
    $sql | & $MySql '--protocol=TCP' "--host=$HostName" "--port=$Port" "--user=$Administrator" '--default-character-set=utf8mb4'
    if ($LASTEXITCODE -ne 0) { throw 'Database initialization failed; no application credential file was saved. Check MySQL output.' }
    New-Item -ItemType Directory -Path (Split-Path -Parent $credentialPath) -Force | Out-Null
    [PSCredential]::new('neichang_java', (ConvertTo-SecureString $appPassword -AsPlainText -Force)) | Export-Clixml -LiteralPath $credentialPath
    Write-Output 'Created neichang_space_java and a database-scoped application account. Credentials are encrypted for this Windows user.'
} finally {
    $env:MYSQL_PWD = $previousPassword
    $appPassword = $null
    $sql = $null
    $administratorCredential = $null
}
