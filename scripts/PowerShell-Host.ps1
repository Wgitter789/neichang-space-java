function Get-PowerShellExecutable {
    # PowerShell 7 and Windows PowerShell 5.1 use different executable names.
    # Keep the child in the same installed host as the calling terminal.
    foreach ($name in @('pwsh.exe', 'powershell.exe')) {
        $candidate = Join-Path $PSHOME $name
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    throw 'Cannot find a PowerShell executable beside the current host.'
}
