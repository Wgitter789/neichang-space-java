$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$files = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.ps1' -Recurse -File)
$failures = @()
foreach ($file in $files) {
    $parseTokens = $null
    $parseErrors = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($file.FullName, [ref]$parseTokens, [ref]$parseErrors)
    foreach ($errorItem in $parseErrors) {
        $failures += ($file.Name + ':' + $errorItem.Extent.StartLineNumber + ': ' + $errorItem.Message)
    }
    if ($file.Name -eq 'Start-QuickTunnel.ps1') {
        if (!$ast.ParamBlock) { $failures += 'Start-QuickTunnel.ps1 must have a root parameter block.' }
        else {
            $names = @($ast.ParamBlock.Parameters | ForEach-Object { $_.Name.VariablePath.UserPath })
            foreach ($name in @('Port','GatewayPort','AIPort','WithAI','Stop')) {
                if ($names -notcontains $name) { $failures += "Missing tunnel parameter: $name" }
            }
            $portParameter = @($ast.ParamBlock.Parameters | Where-Object { $_.Name.VariablePath.UserPath -eq 'Port' })
            $ranges = @($portParameter.Attributes | Where-Object { $_.TypeName.Name -eq 'ValidateRange' })
            if ($ranges.Count -ne 1 -or $ranges[0].PositionalArguments.Count -ne 2 -or
                $ranges[0].PositionalArguments[0].Value -ne 1 -or $ranges[0].PositionalArguments[1].Value -ne 65535) {
                $failures += 'Port validation must reject zero before the entry-point smoke check can run.'
            }
        }
    }
}
if ($failures.Count) { throw ($failures -join [Environment]::NewLine) }
Write-Output "PASS parsed $($files.Count) PowerShell files on PowerShell $($PSVersionTable.PSVersion)."

# Exercise the real -File entry point without starting services or a public tunnel.
# ValidateRange must reject port zero before any script body can run.
. (Join-Path $PSScriptRoot 'PowerShell-Host.ps1')
$hostExecutable = Get-PowerShellExecutable
$info = New-Object System.Diagnostics.ProcessStartInfo
$info.FileName = $hostExecutable
$entry = Join-Path $PSScriptRoot 'Start-QuickTunnel.ps1'
$info.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $entry + '" -Port 0'
$info.UseShellExecute = $false
$info.CreateNoWindow = $true
$info.RedirectStandardError = $true
$info.RedirectStandardOutput = $true
$child = [System.Diagnostics.Process]::Start($info)
try {
    $stderr = $child.StandardError.ReadToEnd()
    $stdout = $child.StandardOutput.ReadToEnd()
    $child.WaitForExit()
    if ($child.ExitCode -eq 0 -or $stderr -notmatch 'ParameterArgumentValidation|ParameterBindingValidationException' -or $stderr -match 'InvalidLeftHandSide') {
        throw 'Tunnel -File entry point did not reach normal parameter validation.'
    }
    Write-Output 'PASS tunnel -File entry point reaches parameter validation without launching services.'
} finally { $child.Dispose() }
