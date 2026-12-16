$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
. (Join-Path $projectRoot 'scripts/QuickTunnel-Orphans.ps1')
$gateway = Join-Path $projectRoot 'scripts/quick-tunnel-gateway.cjs'
$other = Join-Path (Split-Path -Parent $projectRoot) 'another-project/scripts/quick-tunnel-gateway.cjs'
$fixtures = @(
    [pscustomobject]@{ ProcessId=101; ParentProcessId=99; Name='node.exe'; CommandLine=('node "'+$gateway+'" 8787 8080') },
    [pscustomobject]@{ ProcessId=102; ParentProcessId=99; Name='cloudflared.exe'; CommandLine='cloudflared tunnel --url http://127.0.0.1:8787' },
    [pscustomobject]@{ ProcessId=103; ParentProcessId=88; Name='node.exe'; CommandLine=('node "'+$other+'" 8787 8080') },
    [pscustomobject]@{ ProcessId=104; ParentProcessId=88; Name='cloudflared.exe'; CommandLine='cloudflared tunnel --url http://127.0.0.1:8787' },
    [pscustomobject]@{ ProcessId=105; ParentProcessId=99; Name='cloudflared.exe'; CommandLine='cloudflared tunnel --url http://127.0.0.1:87870' },
    [pscustomobject]@{ ProcessId=106; ParentProcessId=99; Name='node.exe'; CommandLine='node unrelated-app.cjs 8787 8080' },
    [pscustomobject]@{ ProcessId=107; ParentProcessId=99; Name='python.exe'; CommandLine='python unrelated.py' }
)
$selected = @(Get-QuickTunnelOrphans -ProjectRoot $projectRoot -Processes $fixtures)
$ids = @($selected | ForEach-Object { $_.ProcessId } | Sort-Object)
if ($ids.Count -ne 2 -or $ids[0] -ne 101 -or $ids[1] -ne 102) { throw 'Project identity/parent/port isolation failed.' }
Write-Output 'PASS selects only this project gateway and its matching sibling connector'
$empty = @(Get-QuickTunnelOrphans -ProjectRoot $projectRoot -Processes @($fixtures[3]))
if ($empty.Count -ne 0) { throw 'A connector without a verified project gateway must not be stopped.' }
Write-Output 'PASS connector alone is not selected'
$gone = @(Get-QuickTunnelOrphans -ProjectRoot $projectRoot -Processes @())
if ($gone.Count -ne 0) { throw 'Empty inventory should be safe.' }
Write-Output 'PASS empty inventory is safe'
