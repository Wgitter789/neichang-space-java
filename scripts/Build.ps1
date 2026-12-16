$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    & (Join-Path $PSScriptRoot 'Test-PowerShell.ps1')
    $jarPath = Join-Path $projectRoot 'target/space-1.0.0.jar'
    if (Test-Path -LiteralPath $jarPath) {
        try {
            $check = [System.IO.File]::Open($jarPath, 'Open', 'ReadWrite', 'None')
            $check.Dispose()
        } catch { throw 'The JAR is in use. Stop the packaged application with Ctrl+C before building.' }
    }
    & npm --prefix frontend test
    if ($LASTEXITCODE -ne 0) { throw 'Frontend tests failed.' }
    & npm --prefix frontend run build
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
    & ./scripts/Invoke-Maven.ps1 -Arguments @('-B', '-ntp', 'package')
} finally { Pop-Location }
