param(
 [Parameter(Mandatory=$true)][ValidateSet('backend','frontend','worker')][string]$Service,
 [string]$Python=''
)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
New-Item -ItemType Directory -Path (Join-Path $projectRoot '.runtime') -Force | Out-Null
if($Service -eq 'worker') {
 if(-not $Python) {
  $localPython=Join-Path $projectRoot 'python-worker/.venv/Scripts/python.exe'
  if(Test-Path -LiteralPath $localPython){$Python=$localPython}
  elseif($env:ANALYST_PYTHON){$Python=$env:ANALYST_PYTHON}
  else {throw 'Run scripts/setup.ps1 with Python 3.12 first or set ANALYST_PYTHON.'}
 }
 & $Python (Join-Path $PSScriptRoot 'worker.py')
} elseif($Service -eq 'frontend') {
 Push-Location (Join-Path $projectRoot 'frontend')
 try {& npm.cmd run dev} finally {Pop-Location}
} else {
 # A project-local MySQL installation is optional. Never start or stop the system service.
 $localIni=Join-Path $projectRoot '.runtime/mysql-app.ini'
 $localProperties=Join-Path $projectRoot '.runtime/database.properties'
 if((!$env:SPRING_PROFILES_ACTIVE -or $env:SPRING_PROFILES_ACTIVE -eq 'mysql') -and
    (Test-Path -LiteralPath $localIni) -and (Test-Path -LiteralPath $localProperties) -and
    (Select-String -LiteralPath $localProperties -SimpleMatch 'jdbc:mysql://127.0.0.1:19307/new_fin_tech_system?' -Quiet)) {
  function Test-FintechMySqlPort {
   $client=New-Object System.Net.Sockets.TcpClient
   try { $client.Connect('127.0.0.1',19307); return $true }
   catch { return $false }
   finally { $client.Dispose() }
  }
  if(!(Test-FintechMySqlPort)) {
   Start-Process -FilePath 'mysqld.exe' -ArgumentList '--defaults-file=.runtime/mysql-app.ini','--console' -WorkingDirectory $projectRoot -WindowStyle Hidden -RedirectStandardOutput (Join-Path $projectRoot '.runtime/mysql-app.stdout.log') -RedirectStandardError (Join-Path $projectRoot '.runtime/mysql-app.stderr.log')
   for($i=0;$i -lt 60 -and !(Test-FintechMySqlPort);$i++){Start-Sleep -Milliseconds 500}
   if(!(Test-FintechMySqlPort)){throw 'Project MySQL did not start. See .runtime/mysql-app.stderr.log.'}
  }
 }
 Push-Location (Join-Path $projectRoot 'backend')
 try {
  $jar=Join-Path (Get-Location) 'target/analyst-api-1.0.0-SNAPSHOT-exec.jar'
  if(-not(Test-Path -LiteralPath $jar)){& mvn.cmd package -DskipTests;if($LASTEXITCODE -ne 0){throw 'Java build failed.'}}
  & java -jar $jar
 } finally {Pop-Location}
}
if($LASTEXITCODE -ne 0){throw "$Service exited with code $LASTEXITCODE"}
