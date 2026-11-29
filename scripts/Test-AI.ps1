param([switch]$Live,[switch]$ValidatorsOnly)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try{
 $python='python';$localPython=Join-Path $projectRoot '.local/ai-venv/Scripts/python.exe'
 if(Test-Path -LiteralPath $localPython){& $localPython -c 'import uvicorn,httpx,langchain_openai,langgraph' 2>$null;if($LASTEXITCODE -eq 0){$python=$localPython}}
 if($ValidatorsOnly){Push-Location ai-service;try{& $python -m unittest test_workflows.ValidationTests -v}finally{Pop-Location}}
 else{& $python -m unittest discover -s ai-service -p test_workflows.py -v}
 if($LASTEXITCODE -ne 0){throw 'Python workflow checks failed.'}
 if($Live){
  $saved=$env:DEEPSEEK_API_KEY;$savedModel=$env:DEEPSEEK_MODEL
  try{
   if(-not $env:DEEPSEEK_API_KEY){$secure=Import-Clixml -LiteralPath (Join-Path $projectRoot '.local/deepseek-key.xml');$env:DEEPSEEK_API_KEY=[PSCredential]::new('ai',$secure).GetNetworkCredential().Password}
   $modelPath=Join-Path $projectRoot '.local/deepseek-model.txt'
   if(-not $env:DEEPSEEK_MODEL -and (Test-Path -LiteralPath $modelPath)){$env:DEEPSEEK_MODEL=(Get-Content -LiteralPath $modelPath -Raw).Trim()}
   & $python ai-service/check_provider.py
   if($LASTEXITCODE -ne 0){throw 'Live provider check failed. No key or provider response body was printed.'}
  }finally{$env:DEEPSEEK_API_KEY=$saved;$env:DEEPSEEK_MODEL=$savedModel}
 }
}finally{Pop-Location}
