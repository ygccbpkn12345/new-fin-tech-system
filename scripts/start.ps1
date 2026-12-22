param(
 [Parameter(Mandatory=$true)][ValidateSet('backend','frontend','worker')][string]$Service,
 [string]$Python='',
 [switch]$Qwen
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
 if($Qwen) {
  $env:ANALYST_MYSQL_PROPERTIES=Join-Path $projectRoot '.runtime/database.properties'
  if(!(Test-Path $env:ANALYST_MYSQL_PROPERTIES)){throw 'Missing MySQL configuration'}
  $env:RUNTIME_CONFIG_PATH=Join-Path $projectRoot '.runtime/qwen-settings.json'
  $env:BACKEND_USE_REAL_MODEL='true'
  $env:ANALYST_LOCAL_EVIDENCE='true'
  $env:DEEPSEEK_API_KEY='local'
  $modelPort=if($env:QWEN_PORT){[int]$env:QWEN_PORT}else{18909}
  $env:DEEPSEEK_BASE_URL="http://127.0.0.1:$modelPort/v1"
  $env:QUICK_THINK_LLM='Qwen2.5-0.5B-Instruct'
  $env:DEEP_THINK_LLM=$env:QUICK_THINK_LLM
  $env:LLM_TIMEOUT='900'
  $env:LLM_MAX_RETRIES='0'
  $env:NO_PROXY='127.0.0.1,localhost'
  $env:ANONYMIZED_TELEMETRY='False'
  $env:DATA_SOURCE='mysql'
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
