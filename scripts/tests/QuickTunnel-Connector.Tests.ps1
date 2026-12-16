$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
. (Join-Path $projectRoot 'scripts/QuickTunnel-Connector.ps1')
$testRoot = Join-Path $projectRoot '.local/quick-tunnel-tests'
New-Item -ItemType Directory -Force -Path $testRoot | Out-Null

function Assert-Condition($Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Test-Scenario([string]$Name, [string[]]$Results, [int]$Attempts, [string]$ErrorPattern = '', [switch]$GatewayDead) {
    $case = @{ Count=0; Results=$Results; Delays=@(); Stopped=@() }
    $path = Join-Path $testRoot ($Name + '.log')
    function Start-Process {
        [CmdletBinding()]
        param($FilePath, $ArgumentList, $WorkingDirectory, $WindowStyle, [switch]$PassThru, $RedirectStandardError)
        $kind = $case.Results[$case.Count]
        $case.Count++
        $lines = switch ($kind) {
            '429' { 'quick tunnel provisioning failed with status 429: [10000] Tunnelstore request failed' }
            'success' { "https://fixture-only.trycloudflare.com`nRegistered tunnel connection" }
            'exited_after_url' { "https://fixture-only.trycloudflare.com`nRegistered tunnel connection" }
            'error' { 'ERR connection could not be established' }
            default { '' }
        }
        $lines | Set-Content -LiteralPath $RedirectStandardError
        return [pscustomobject]@{ Id=99001; HasExited=($kind -notin @('success','timeout')); ExitCode=1 }
    }
    function Start-Sleep {
        param([int]$Seconds, [int]$Milliseconds)
        if ($Seconds) { $case.Delays += $Seconds }
        else { [Threading.Thread]::Sleep(10) }
    }
    function Stop-Process {
        [CmdletBinding()]
        param($Id)
        $case.Stopped += $Id
    }
    $failed = $null
    try {
        $result = Start-QuickTunnelConnector -Executable fixture.exe -ProjectRoot $projectRoot -LogPath $path `
            -MaxAttempts $Attempts -RetryDelaySeconds 60 -TimeoutSeconds 1 -GatewayProcess ([pscustomobject]@{ HasExited=[bool]$GatewayDead })
    } catch { $failed = $_.Exception.Message }
    if ($ErrorPattern) { Assert-Condition ($failed -match $ErrorPattern) "$Name returned the wrong error: $failed" }
    else {
        Assert-Condition (!$failed) "$Name failed: $failed"
        Assert-Condition ($result.Url -eq 'https://fixture-only.trycloudflare.com') "$Name returned an invalid URL"
        Assert-Condition ($result.Attempts -eq $case.Count) "$Name returned the wrong attempt count"
    }
    if ($Name -eq 'rate-limit-then-success') {
        Assert-Condition ($case.Count -eq 2 -and $case.Delays.Count -eq 1 -and $case.Delays[0] -eq 60) '429 must back off before retrying'
    }
    if ($Name -eq 'rate-limit-exhausted') {
        Assert-Condition ($case.Count -eq 3 -and $case.Delays[0] -eq 60 -and $case.Delays[1] -eq 120) 'Retries must be bounded and exponential'
    }
    if ($Name -eq 'non-rate-error') { Assert-Condition ($case.Count -eq 1 -and $case.Delays.Count -eq 0) 'Other errors must not enter the 429 retry loop' }
    if ($Name -eq 'timeout') { Assert-Condition ($case.Stopped.Count -eq 1) 'Timed-out child must be stopped' }
    if ($GatewayDead) { Assert-Condition ($case.Count -eq 0) 'Do not request a tunnel when its gateway is dead' }
    Write-Output "PASS $Name"
}

Test-Scenario 'immediate-success' @('success') 3
Test-Scenario 'rate-limit-then-success' @('429','success') 3
Test-Scenario 'rate-limit-exhausted' @('429','429','429') 3 'HTTP 429'
Test-Scenario 'non-rate-error' @('error') 3 'exit code 1'
Test-Scenario 'exited-after-url' @('exited_after_url') 3 'exit code 1'
Test-Scenario 'timeout' @('timeout') 1 'did not register'
Test-Scenario 'gateway-dead' @('success') 3 'gateway exited' -GatewayDead
