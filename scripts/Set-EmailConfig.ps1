param([string]$Address)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$localRoot = Join-Path $projectRoot '.local'
if (!$Address) { $Address = Read-Host 'QQ sender email address' }
$Address = $Address.Trim()
if ($Address -notmatch '^[a-zA-Z0-9._-]+@qq\.com$') { throw 'Enter a full @qq.com email address.' }

$code = Read-Host 'QQ SMTP authorization code (hidden)' -AsSecureString
if ($code.Length -eq 0) { throw 'Enter the SMTP authorization code generated in QQ Mail.' }

New-Item -ItemType Directory -Path $localRoot -Force | Out-Null
[PSCredential]::new($Address, $code) |
    Export-Clixml -LiteralPath (Join-Path $localRoot 'email-smtp.credential.xml')
Write-Output 'QQ SMTP settings saved for this Windows user. Restart the Java application to apply them.'
