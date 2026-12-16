function Get-QuickTunnelOrphans {
    param([Parameter(Mandatory=$true)][string]$ProjectRoot, [object[]]$Processes)
    $gatewayPath = Join-Path ([IO.Path]::GetFullPath($ProjectRoot)) 'scripts/quick-tunnel-gateway.cjs'
    $gatewayPattern = [regex]::Escape($gatewayPath) + '"?\s+(?<gateway>[0-9]+)\s+[0-9]+(?:\s|$)'
    $gateways = @()
    $ports = @()
    $parents = @()
    foreach ($item in $Processes) {
        if ($item.Name -eq 'node.exe' -and $item.CommandLine -match $gatewayPattern) {
            $gateways += $item
            $ports += [int]$Matches.gateway
            $parents += $item.ParentProcessId
        }
    }
    $connectors = @()
    foreach ($item in $Processes) {
        if ($item.Name -eq 'cloudflared.exe' -and $parents -contains $item.ParentProcessId -and
            $item.CommandLine -match '(?:^|\s)--url\s+"?http://127\.0\.0\.1:(?<port>[0-9]+)/?"?(?:\s|$)' -and
            $ports -contains [int]$Matches.port) {
            $connectors += $item
        }
    }
    return @($connectors) + @($gateways)
}

function Stop-QuickTunnelOrphans {
    param([Parameter(Mandatory=$true)][string]$ProjectRoot)
    $snapshot = @(Get-CimInstance Win32_Process)
    $owned = @(Get-QuickTunnelOrphans -ProjectRoot $ProjectRoot -Processes $snapshot)
    $stopped = 0
    foreach ($item in $owned) {
        $current = Get-CimInstance Win32_Process -Filter "ProcessId=$($item.ProcessId)"
        if (!$current) { continue }
        if ($current.CreationDate -ne $item.CreationDate -or $current.CommandLine -ne $item.CommandLine) {
            throw "Process $($item.ProcessId) changed identity; refusing to stop it."
        }
        Stop-Process -Id $item.ProcessId -ErrorAction Stop
        Write-Host "Stopped project $($item.Name) (PID $($item.ProcessId))."
        $stopped++
    }
    return $stopped
}
