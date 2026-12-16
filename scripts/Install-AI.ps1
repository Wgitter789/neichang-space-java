$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try{
 & python ai-service/install_model.py
 if($LASTEXITCODE -ne 0){throw 'Embedding model installation failed.'}
 & python -c 'import fastapi,uvicorn,langchain_openai,langgraph,httpx,pydantic,numpy,onnxruntime,tokenizers'
 if($LASTEXITCODE -eq 0){Write-Output 'Existing Python installation includes the AI runtime.';exit 0}
 & python -m venv .local/ai-venv
 if($LASTEXITCODE -ne 0){throw 'Python virtual environment creation failed.'}
 & ./.local/ai-venv/Scripts/python.exe -m pip install -r ai-service/requirements.txt
 if($LASTEXITCODE -ne 0){throw 'AI dependency installation failed.'}
}finally{Pop-Location}
