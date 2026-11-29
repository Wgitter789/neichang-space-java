$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$credential=Import-Clixml -LiteralPath (Join-Path $projectRoot '.local/database.credential.xml')
$saved=$env:MYSQL_PWD
try{
 $env:MYSQL_PWD=$credential.GetNetworkCredential().Password
 $client='C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe'
 $existing=& $client --protocol=TCP --host=127.0.0.1 --port=3306 --user=neichang_java --database=neichang_space_java --batch --skip-column-names --execute='SELECT COUNT(*) FROM users;'
 if($LASTEXITCODE -ne 0){throw 'Run Java once to apply Flyway migrations before importing.'}
 if([int]$existing -ne 0){throw 'The destination already contains users. Import refused to avoid overwriting data.'}
 $sqlPath=(Join-Path $projectRoot '.local/legacy-import.sql').Replace('\','/')
 Get-Content -LiteralPath $sqlPath -Raw -Encoding utf8 | & $client --protocol=TCP --host=127.0.0.1 --port=3306 --user=neichang_java --database=neichang_space_java --default-character-set=utf8mb4
 if($LASTEXITCODE -ne 0){throw 'Import failed. Check MySQL output; the transaction was not committed.'}
 Write-Output 'Legacy snapshot imported. Existing target data was not overwritten.'
}finally{$env:MYSQL_PWD=$saved;$credential=$null}
