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
  $workspaceRoot=Split-Path -Parent (Split-Path -Parent $projectRoot)
  $legacyPython=Join-Path $workspaceRoot '服务大赛/.tools/python/python.exe'
  $legacyPackages=Join-Path $workspaceRoot '服务大赛/服务大赛/Analyst/.venv/Lib/site-packages'
  if(Test-Path -LiteralPath $localPython){$Python=$localPython}
  elseif($env:ANALYST_PYTHON){$Python=$env:ANALYST_PYTHON}
  elseif((Test-Path -LiteralPath $legacyPython) -and (Test-Path -LiteralPath $legacyPackages)) {
   $Python=$legacyPython
   $env:WORKER_SITE_PACKAGES=$legacyPackages
  } else {$Python='python'}
 }
 & $Python (Join-Path $PSScriptRoot 'worker.py')
} elseif($Service -eq 'frontend') {
 Push-Location (Join-Path $projectRoot 'frontend')
 try {& npm.cmd run dev} finally {Pop-Location}
} else {
 Push-Location (Join-Path $projectRoot 'backend')
 try {
  $jar=Join-Path (Get-Location) 'target/analyst-api-1.0.0-SNAPSHOT-exec.jar'
  if(-not(Test-Path -LiteralPath $jar)){& mvn.cmd package -DskipTests;if($LASTEXITCODE -ne 0){throw 'Java build failed.'}}
  & java -jar $jar
 } finally {Pop-Location}
}
if($LASTEXITCODE -ne 0){throw "$Service exited with code $LASTEXITCODE"}
