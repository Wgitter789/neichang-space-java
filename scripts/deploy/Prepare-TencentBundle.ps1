param([switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$stage = Join-Path $project '.local/tencent-deploy-20261204/bundle'
New-Item -ItemType Directory -Path $stage -Force | Out-Null
$utf8 = [System.Text.UTF8Encoding]::new($false)
function Write-LinuxFile([string]$Path, [string]$Text) {
    [IO.File]::WriteAllText($Path, ($Text -replace "`r`n", "`n"), $utf8)
}
function Read-Secret([string]$File) {
    $value = Import-Clixml -LiteralPath (Join-Path $project ".local/$File")
    [PSCredential]::new('service', $value).GetNetworkCredential().Password
}
function New-RandomKey {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    [Convert]::ToBase64String($bytes)
}
function Env-Value([string]$Value) {
    if ($Value -match "[`r`n]") { throw 'Multiline environment values are not supported.' }
    '"' + $Value.Replace('\', '\\').Replace('"', '\"') + '"'
}
Push-Location $project
$oldMysqlPassword = $env:MYSQL_PWD
try {
    if (-not $SkipBuild) {
        $env:VITE_ICP_NUMBER = '冀ICP备2026054306号-1'
        & npm --prefix frontend run build
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed' }
        & ./scripts/Invoke-Maven.ps1 -Arguments @('-B', '-ntp', 'package')
        if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
    }
    Copy-Item -LiteralPath (Join-Path $project 'target/space-1.0.0.jar') -Destination (Join-Path $stage 'app.jar')
    New-Item -ItemType Directory -Path (Join-Path $stage 'ai-service') -Force | Out-Null
    foreach ($file in @('app.py','operations.py','retrieval.py','install_model.py','requirements-lock.txt')) {
        Copy-Item -LiteralPath (Join-Path $project "ai-service/$file") -Destination (Join-Path $stage "ai-service/$file")
    }
    Write-LinuxFile (Join-Path $stage 'ubuntu-install.sh') (Get-Content -LiteralPath (Join-Path $PSScriptRoot 'ubuntu-install.sh') -Raw)
    $credential = Import-Clixml -LiteralPath (Join-Path $project '.local/database.credential.xml')
    $env:MYSQL_PWD = $credential.GetNetworkCredential().Password
    $mysqlBin = 'C:/Program Files/MySQL/MySQL Server 8.0/bin'
    $dump = Join-Path $stage 'database.sql'
    & "$mysqlBin/mysqldump.exe" --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$($credential.UserName)" --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob --default-character-set=utf8mb4 "--result-file=$dump" neichang_space_java
    if ($LASTEXITCODE -ne 0) { throw 'Database export failed' }
    $countsSql = "SELECT 'users',COUNT(*) FROM users UNION ALL SELECT 'books',COUNT(*) FROM library_books UNION ALL SELECT 'copies',COUNT(*) FROM library_copies UNION ALL SELECT 'bookings',COUNT(*) FROM bookings UNION ALL SELECT 'loans',COUNT(*) FROM library_loans UNION ALL SELECT 'forum_posts',COUNT(*) FROM forum_posts;"
    $counts = & "$mysqlBin/mysql.exe" --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$($credential.UserName)" -NB neichang_space_java "--execute=$countsSql"
    if ($LASTEXITCODE -ne 0) { throw 'Database verification failed' }
    Write-LinuxFile (Join-Path $stage 'source-counts.tsv') (($counts -join "`n") + "`n")
    $serviceKey = New-RandomKey
    $java = @(
        'DB_URL="jdbc:mysql://127.0.0.1:3306/neichang_space_java?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"',
        'DB_USER=libflow',
        ('APP_JWT_KEY=' + (Env-Value (New-RandomKey))),
        'APP_PORT=8080',
        'PUBLIC_ORIGIN=https://amoksezwork.site',
        'DEMO_MODE=false',
        'AI_SERVICE_URL=http://127.0.0.1:8091',
        ('AI_SERVICE_KEY=' + (Env-Value $serviceKey)),
        'SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5',
        'SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1',
        'SERVER_TOMCAT_THREADS_MAX=30',
        'SERVER_TOMCAT_THREADS_MIN_SPARE=2',
        'SERVER_FORWARD_HEADERS_STRATEGY=framework',
        'TZ=Asia/Shanghai'
    )
    $mailPath = Join-Path $project '.local/email-smtp.credential.xml'
    if (Test-Path -LiteralPath $mailPath) {
        $mail = Import-Clixml -LiteralPath $mailPath
        $java += @('SPRING_MAIL_HOST=smtp.qq.com', ('SPRING_MAIL_USERNAME=' + (Env-Value $mail.UserName)), ('SPRING_MAIL_PASSWORD=' + (Env-Value $mail.GetNetworkCredential().Password)))
    }
    Write-LinuxFile (Join-Path $stage 'java.env') (($java -join "`n") + "`n")
    $modelPath = Join-Path $project '.local/deepseek-model.txt'
    $model = if (Test-Path -LiteralPath $modelPath) { (Get-Content -LiteralPath $modelPath -Raw).Trim() } else { 'deepseek-flash' }
    $ai = @(
        ('AI_SERVICE_KEY=' + (Env-Value $serviceKey)),
        ('DEEPSEEK_API_KEY=' + (Env-Value (Read-Secret 'deepseek-key.xml'))),
        ('DEEPSEEK_MODEL=' + (Env-Value $model)),
        'JAVA_AI_URL=http://127.0.0.1:8080',
        'LANGSMITH_TRACING=false',
        'PYTHONDONTWRITEBYTECODE=1',
        'TZ=Asia/Shanghai'
    )
    Write-LinuxFile (Join-Path $stage 'ai.env') (($ai -join "`n") + "`n")
    $archive = Join-Path (Split-Path $stage -Parent) 'libflow-deploy-20261204.zip'
    Compress-Archive -LiteralPath $stage -DestinationPath $archive -Force
    Write-Output 'Deployment bundle prepared. It contains private database and service configuration; do not publish it.'
    $counts | Write-Output
    Get-Item -LiteralPath $archive | Select-Object FullName,Length
    Get-FileHash -LiteralPath $archive -Algorithm SHA256 | Select-Object Hash
} finally {
    $env:MYSQL_PWD = $oldMysqlPassword
    Pop-Location
}
