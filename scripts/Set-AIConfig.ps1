param([string]$Model='deepseek-flash')
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
New-Item -ItemType Directory -Path (Join-Path $projectRoot '.local') -Force | Out-Null
$secret=Read-Host 'DeepSeek API key (hidden; encrypted with Windows DPAPI)' -AsSecureString
if($secret.Length -lt 12){throw 'API key is missing.'}
$secret | Export-Clixml -LiteralPath (Join-Path $projectRoot '.local/deepseek-key.xml')
$servicePath=Join-Path $projectRoot '.local/ai-service-key.xml'
if(-not(Test-Path -LiteralPath $servicePath)){ConvertTo-SecureString ([Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(48))) -AsPlainText -Force | Export-Clixml -LiteralPath $servicePath}
$Model | Set-Content -LiteralPath (Join-Path $projectRoot '.local/deepseek-model.txt') -Encoding utf8
Write-Output 'AI configuration saved. The key was not printed or written into source.'
