param(
    [ValidateRange(1,65535)][int]$Port = 8080,
    [ValidateRange(1,65535)][int]$GatewayPort = 8787,
    [ValidateRange(1,65535)][int]$AIPort = 8091,
    [ValidateRange(1,5)][int]$MaxAttempts = 3,
    [ValidateRange(1,600)][int]$RetryDelaySeconds = 60,
    [switch]$WithAI,
    [switch]$Stop
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'QuickTunnel-Connector.ps1')
. (Join-Path $PSScriptRoot 'QuickTunnel-Orphans.ps1')
$projectRoot = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $projectRoot '.local/quick-tunnel'
$statePath = Join-Path $runtime 'state.json'
$existing = if (Test-Path -LiteralPath $statePath) {
    Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
}
$owner = if ($existing) { Get-Process -Id $existing.processId -ErrorAction SilentlyContinue }
if ($owner -and $owner.StartTime.ToFileTimeUtc().ToString() -eq $existing.startedAt) {
    if (!$Stop) { throw "Quick Tunnel is already running (PID $($owner.Id))." }
    & taskkill.exe /PID $owner.Id /T /F
    if ($LASTEXITCODE -ne 0) { throw 'Could not stop the Quick Tunnel process tree.' }
    Remove-Item -LiteralPath $statePath
    return
}
if ($Stop) {
    $stopped = Stop-QuickTunnelOrphans -ProjectRoot $projectRoot
    Remove-Item -LiteralPath $statePath -ErrorAction SilentlyContinue
    if ($stopped -eq 0) { Write-Output 'No project Quick Tunnel processes are running.' }
    else { Write-Output "Cleaned up $stopped orphaned project tunnel processes." }
    return
}
if ($Port -eq $GatewayPort -or ($WithAI -and $AIPort -in @($Port, $GatewayPort))) {
    throw 'Java, AI and the tunnel gateway require distinct ports.'
}

$cloudflared = Join-Path $projectRoot '.tools/cloudflared.exe'
if (!(Test-Path -LiteralPath $cloudflared)) { $cloudflared = (Get-Command cloudflared.exe).Source }
$node = (Get-Command node.exe).Source
$ports = @($Port, $GatewayPort)
if ($WithAI) { $ports += $AIPort }
foreach ($number in $ports) {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $number)
    try { $listener.Start() } catch { throw "Cannot bind to 127.0.0.1:$number. Stop the process using it or select another port." }
    finally { $listener.Stop() }
}

New-Item -ItemType Directory -Force -Path $runtime | Out-Null
$passwordPath = Join-Path $runtime 'access-password.xml'
$connectorLog = Join-Path $runtime 'cloudflared.log'
$state = [ordered]@{ processId = $PID; startedAt = (Get-Process -Id $PID).StartTime.ToFileTimeUtc().ToString(); url = '' }
$state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8

$gateway = $null
$tunnel = $null
$originalOrigin = $env:PUBLIC_ORIGIN
$originalDemo = $env:DEMO_MODE
try {
    $bytes = New-Object byte[] 24
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    $password = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_')
    ConvertTo-SecureString $password -AsPlainText -Force | Export-Clixml -LiteralPath $passwordPath
    $originalPassword = $env:NEICHANG_TUNNEL_PASSWORD
    try {
        $env:NEICHANG_TUNNEL_PASSWORD = $password
        $gateway = Start-Process -FilePath $node -ArgumentList @(
            ('"' + (Join-Path $PSScriptRoot 'quick-tunnel-gateway.cjs') + '"'), $GatewayPort, $Port
        ) -WindowStyle Hidden -PassThru -RedirectStandardError (Join-Path $runtime 'gateway.log')
    } finally { $env:NEICHANG_TUNNEL_PASSWORD = $originalPassword }

    $connection = Start-QuickTunnelConnector -Executable $cloudflared -ProjectRoot $projectRoot `
        -LogPath $connectorLog -GatewayPort $GatewayPort -GatewayProcess $gateway `
        -MaxAttempts $MaxAttempts -RetryDelaySeconds $RetryDelaySeconds
    $tunnel = $connection.Process
    $state.url = $connection.Url
    $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8
    Write-Output "Quick Tunnel: $($state.url)"
    Write-Output "Access password stored in $passwordPath"

    $env:PUBLIC_ORIGIN = $state.url
    $env:DEMO_MODE = 'false'
    if ($WithAI) { & (Join-Path $PSScriptRoot 'Start-WithAI.ps1') -Port $Port -AIPort $AIPort -Packaged }
    else { & (Join-Path $PSScriptRoot 'Start-Dev.ps1') -Port $Port -Packaged }
} finally {
    foreach ($process in @($tunnel, $gateway)) {
        if ($process -and !$process.HasExited) { Stop-Process -Id $process.Id -ErrorAction SilentlyContinue }
    }
    $env:PUBLIC_ORIGIN = $originalOrigin
    $env:DEMO_MODE = $originalDemo
    Remove-Item -LiteralPath $statePath -ErrorAction SilentlyContinue
}
