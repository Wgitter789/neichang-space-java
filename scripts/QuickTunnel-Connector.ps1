function Start-QuickTunnelConnector {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory=$true)][string]$Executable,
        [Parameter(Mandatory=$true)][string]$ProjectRoot,
        [Parameter(Mandatory=$true)][string]$LogPath,
        [ValidateRange(1,65535)][int]$GatewayPort = 8787,
        [ValidateRange(1,5)][int]$MaxAttempts = 3,
        [ValidateRange(1,600)][int]$RetryDelaySeconds = 60,
        [ValidateRange(1,180)][int]$TimeoutSeconds = 55,
        $GatewayProcess
    )

    for ($attempt = 1; $attempt -le $MaxAttempts; $attempt++) {
        if ($attempt -gt 1) {
            $delay = [int][Math]::Min(600, $RetryDelaySeconds * [Math]::Pow(2, $attempt - 2))
            Write-Host "Cloudflare HTTP 429: waiting $delay seconds before attempt $attempt/$MaxAttempts. Keep this terminal open."
            Start-Sleep -Seconds $delay
        }
        if ($GatewayProcess -and $GatewayProcess.HasExited) {
            throw 'The local tunnel gateway exited. See .local/quick-tunnel/gateway.log.'
        }

        $process = $null
        $connected = $false
        try {
            $process = Start-Process -FilePath $Executable -ArgumentList @(
                'tunnel', '--no-autoupdate', '--protocol', 'http2', '--url', "http://127.0.0.1:$GatewayPort"
            ) -WorkingDirectory $ProjectRoot -WindowStyle Hidden -PassThru -RedirectStandardError $LogPath
            $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
            $log = ''
            while ([DateTime]::UtcNow -lt $deadline) {
                if ($GatewayProcess -and $GatewayProcess.HasExited) {
                    throw 'The local tunnel gateway exited. See .local/quick-tunnel/gateway.log.'
                }
                if (Test-Path -LiteralPath $LogPath) {
                    $log = [string](Get-Content -Raw -LiteralPath $LogPath)
                }
                if ($process.HasExited) { break }
                if ($log -match 'https://[a-z0-9-]+\.trycloudflare\.com' -and $log.Contains('Registered tunnel connection')) {
                    $connected = $true
                    return [pscustomobject]@{
                        Process = $process
                        Url = [regex]::Match($log, 'https://[a-z0-9-]+\.trycloudflare\.com').Value
                        Attempts = $attempt
                    }
                }
                Start-Sleep -Milliseconds 500
            }
            if (Test-Path -LiteralPath $LogPath) {
                $log = [string](Get-Content -Raw -LiteralPath $LogPath)
                $historyPath = $LogPath + '.' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.attempt-' + $attempt
                Copy-Item -LiteralPath $LogPath -Destination $historyPath
            }
            if ($log -match '(?i)(status(?:_code)?[ :=]+429|429 Too Many Requests)') {
                if ($attempt -lt $MaxAttempts) { continue }
                throw "Cloudflare refused NEW Quick Tunnel creation with HTTP 429 (rate limit). No public URL was created. Stopped after $MaxAttempts attempts; avoid repeated restarts and try again later. The service did not provide a recovery time. Log: $LogPath"
            }
            if ($process.HasExited) {
                throw "Cloudflared exited (exit code $($process.ExitCode)). See $LogPath"
            }
            throw "Cloudflare did not register the tunnel within $TimeoutSeconds seconds. See $LogPath"
        } finally {
            if (!$connected -and $process -and !$process.HasExited) {
                Stop-Process -Id $process.Id -ErrorAction SilentlyContinue
            }
        }
    }
}
