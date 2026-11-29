param([int]$Port=8080,[int]$AIPort=8091,[switch]$Packaged)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$localRoot=Join-Path $projectRoot '.local'
. (Join-Path $PSScriptRoot 'PowerShell-Host.ps1')
$hostExecutable=Get-PowerShellExecutable
if(-not(Test-Path -LiteralPath (Join-Path $localRoot 'deepseek-key.xml'))){throw 'Run scripts/Set-AIConfig.ps1 first.'}
$previous=$env:AI_SERVICE_URL
$child=$null
try{
 $env:AI_SERVICE_URL="http://127.0.0.1:$AIPort"
 $child=Start-Process -FilePath $hostExecutable -ArgumentList @('-NoProfile','-File',('"'+(Join-Path $PSScriptRoot 'Start-AI.ps1')+'"'),'-Port',$AIPort,'-JavaUrl',"http://127.0.0.1:$Port") -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $localRoot 'ai-stdout.log') -RedirectStandardError (Join-Path $localRoot 'ai-stderr.log')
 Write-Output "AI service starting on $AIPort. Logs: .local/ai-stderr.log"
 & (Join-Path $PSScriptRoot 'Start-Dev.ps1') -Port $Port -Packaged:$Packaged
}finally{if($child -and -not $child.HasExited){& taskkill.exe /PID $child.Id /T /F *> $null};$env:AI_SERVICE_URL=$previous}
