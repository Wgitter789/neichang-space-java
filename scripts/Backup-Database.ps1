param([string]$Label = 'manual')
$ErrorActionPreference = 'Stop'
if ($Label -notmatch '^[a-zA-Z0-9-]+$') { throw 'Backup label must contain letters, numbers or hyphens.' }
$projectRoot = Split-Path -Parent $PSScriptRoot
$folder = Join-Path $projectRoot ('.local/backups/' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '-' + $Label)
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$credential = Import-Clixml -LiteralPath (Join-Path $projectRoot '.local/database.credential.xml')
$previous = $env:MYSQL_PWD
try {
    $env:MYSQL_PWD = $credential.GetNetworkCredential().Password
    $dump = Join-Path $folder 'database.sql'
    & 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysqldump.exe' --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$($credential.UserName)" --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob --default-character-set=utf8mb4 "--result-file=$dump" neichang_space_java
    if ($LASTEXITCODE -ne 0 -or (Get-Item -LiteralPath $dump).Length -eq 0) { throw 'Database backup failed; do not proceed with changes.' }
    Write-Output $folder
} finally { $env:MYSQL_PWD = $previous; $credential = $null }
