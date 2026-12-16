param([int]$Port=8091,[string]$JavaUrl='http://127.0.0.1:8080')
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$names=@('DEEPSEEK_API_KEY','AI_SERVICE_KEY','DEEPSEEK_MODEL','JAVA_AI_URL','LANGSMITH_TRACING')
$saved=@{};foreach($name in $names){$saved[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
Push-Location $projectRoot
try{
 foreach($pair in @(@('DEEPSEEK_API_KEY','deepseek-key.xml'),@('AI_SERVICE_KEY','ai-service-key.xml'))){
  if(-not [Environment]::GetEnvironmentVariable($pair[0],'Process')){
   $path=Join-Path $projectRoot ('.local/'+$pair[1]);if(-not(Test-Path -LiteralPath $path)){throw 'Run scripts/Set-AIConfig.ps1 first.'}
   $secure=Import-Clixml -LiteralPath $path
   [Environment]::SetEnvironmentVariable($pair[0],[PSCredential]::new('ai',$secure).GetNetworkCredential().Password,'Process')
  }
 }
 if(-not $env:DEEPSEEK_MODEL){$modelPath=Join-Path $projectRoot '.local/deepseek-model.txt';$env:DEEPSEEK_MODEL=if(Test-Path -LiteralPath $modelPath){(Get-Content -LiteralPath $modelPath -Raw).Trim()}else{'deepseek-flash'}}
 $env:JAVA_AI_URL=$JavaUrl;$env:LANGSMITH_TRACING='false'
 $python='python';$localPython=Join-Path $projectRoot '.local/ai-venv/Scripts/python.exe'
 if(Test-Path -LiteralPath $localPython){
  $probePreference=$ErrorActionPreference
  try{
   # In Windows PowerShell, stderr from an incomplete venv can be a terminating
   # NativeCommandError under Stop, before the fallback Python is considered.
   $ErrorActionPreference='Continue'
   & $localPython -c 'import uvicorn,langchain_openai,langgraph,numpy,onnxruntime,tokenizers' 2>$null
   $runtimeAvailable=$LASTEXITCODE -eq 0
  }finally{$ErrorActionPreference=$probePreference}
  if($runtimeAvailable){$python=$localPython}
 }
 & $python -m uvicorn app:app --app-dir ai-service --host 127.0.0.1 --port $Port --no-access-log
 if($LASTEXITCODE -ne 0){throw 'AI service exited with an error.'}
}finally{foreach($name in $names){[Environment]::SetEnvironmentVariable($name,$saved[$name],'Process')};Pop-Location}
