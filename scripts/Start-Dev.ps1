param([int]$Port = 8080, [switch]$Packaged)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$credentialPath=Join-Path $projectRoot '.local/database.credential.xml'
$mailCredentialPath=Join-Path $projectRoot '.local/email-smtp.credential.xml'
if(-not $env:DB_PASSWORD -and -not (Test-Path -LiteralPath $credentialPath)){throw 'First run scripts/Initialize-Database.ps1 locally, or configure DB_USER and DB_PASSWORD in your own launch environment.'}
$saved=@{}
foreach($name in @('DB_USER','DB_PASSWORD','APP_PORT','APP_JWT_KEY','PUBLIC_ORIGIN','AI_SERVICE_KEY','SPRING_MAIL_HOST','SPRING_MAIL_USERNAME','SPRING_MAIL_PASSWORD')){$saved[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
Push-Location $projectRoot
try{
 if(-not $env:DB_PASSWORD){
  $credential=Import-Clixml -LiteralPath $credentialPath
  $env:DB_USER=$credential.UserName
  $env:DB_PASSWORD=$credential.GetNetworkCredential().Password
 }
 if(-not ($env:SPRING_MAIL_HOST -or $env:SPRING_MAIL_USERNAME -or $env:SPRING_MAIL_PASSWORD) -and
    (Test-Path -LiteralPath $mailCredentialPath)){
  $mailCredential=Import-Clixml -LiteralPath $mailCredentialPath
  $env:SPRING_MAIL_HOST='smtp.qq.com'
  $env:SPRING_MAIL_USERNAME=$mailCredential.UserName
  $env:SPRING_MAIL_PASSWORD=$mailCredential.GetNetworkCredential().Password
 }
 $env:APP_PORT=[string]$Port
 if(-not $env:AI_SERVICE_KEY){$aiKeyPath=Join-Path $projectRoot '.local/ai-service-key.xml';if(Test-Path -LiteralPath $aiKeyPath){$aiSecure=Import-Clixml -LiteralPath $aiKeyPath;$env:AI_SERVICE_KEY=[PSCredential]::new('ai',$aiSecure).GetNetworkCredential().Password}}
 if(-not $env:PUBLIC_ORIGIN){$env:PUBLIC_ORIGIN="http://localhost:$Port"}
 if(-not $env:APP_JWT_KEY){
  $keyPath=Join-Path $projectRoot '.local/jwt-key.xml'
  if(-not(Test-Path -LiteralPath $keyPath)){
   $keyBytes=New-Object byte[] 48
   $random=[System.Security.Cryptography.RandomNumberGenerator]::Create()
   try{$random.GetBytes($keyBytes)}finally{$random.Dispose()}
   ConvertTo-SecureString ([Convert]::ToBase64String($keyBytes)) -AsPlainText -Force | Export-Clixml -LiteralPath $keyPath
  }
  $secureKey=Import-Clixml -LiteralPath $keyPath
  $env:APP_JWT_KEY=[PSCredential]::new('jwt',$secureKey).GetNetworkCredential().Password
 }
 if($Packaged){
  $jarPath=Join-Path $projectRoot 'target/space-1.0.0.jar'
  if(-not(Test-Path -LiteralPath $jarPath)){throw 'First run scripts/Build.ps1 to create the executable JAR.'}
  & 'D:/DevTools/java/jdk-21.0.13.1+2/bin/java.exe' -jar $jarPath
 }else{& .\mvnw.cmd '-B' '-ntp' 'spring-boot:run'}
 if($LASTEXITCODE -ne 0){throw 'Application exited with an error.'}
}finally{
 foreach($name in $saved.Keys){[Environment]::SetEnvironmentVariable($name,$saved[$name],'Process')}
 Pop-Location
}
