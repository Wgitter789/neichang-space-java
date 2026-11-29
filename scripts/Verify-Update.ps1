param([Parameter(Mandatory=$true)][string]$BackupFolder)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$source = Get-Content -LiteralPath (Join-Path $BackupFolder 'database.sql') -Encoding utf8
$credential = Import-Clixml -LiteralPath (Join-Path $projectRoot '.local/database.credential.xml')
$previous = $env:MYSQL_PWD
$kinds=@{users='user';forum_posts='post';library_books='book'}
$tables=@('users','bookings','closures','seeded_days','seat_tags','booking_checkins','forum_posts','forum_replies','forum_reports','seat_feedback','user_avatars','admin_audit','booking_archives','library_books','library_loans')
$result=@()
try {
    $env:MYSQL_PWD=$credential.GetNetworkCredential().Password
    foreach($table in $tables){
        $temporary=Join-Path $projectRoot '.local/current-verification.sql'
        $arguments=@('--protocol=TCP','--host=127.0.0.1','--port=3306',"--user=$($credential.UserName)",'--single-transaction','--no-tablespaces','--set-gtid-purged=OFF','--hex-blob','--default-character-set=utf8mb4','--no-create-info',"--result-file=$temporary")
        if($kinds.ContainsKey($table)){$arguments += "--where=id NOT IN (SELECT entity_id FROM demo_content WHERE kind='$($kinds[$table])' AND seed_key LIKE 'library-community-v1:%')"}
        & 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysqldump.exe' @arguments neichang_space_java $table
        if($LASTEXITCODE -ne 0){throw "Unable to verify $table"}
        $prefix='INSERT INTO `' + $table + '` VALUES '
        $before=($source | Where-Object { $_.StartsWith($prefix) }) -join "`n"
        if($table -in @('users','bookings','forum_posts') -and -not $before){throw "No baseline rows found for $table; refusing a vacuous comparison."}
        $after=(Get-Content -LiteralPath $temporary -Encoding utf8 | Where-Object { $_.StartsWith($prefix) }) -join "`n"
        $matches=$before -ceq $after
        $result += [pscustomobject]@{table=$table;preserved=$matches;baselineCharacters=$before.Length}
        Write-Output "$table : preserved=$matches"
    }
    $result | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $projectRoot '.local/update-verification.json') -Encoding utf8
    if(@($result | Where-Object {-not $_.preserved}).Count){throw 'Some pre-update rows differ. Inspect the local backups; no data has been restored or overwritten.'}
} finally { $env:MYSQL_PWD=$previous;$credential=$null }
