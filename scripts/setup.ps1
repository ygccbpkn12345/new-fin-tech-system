param([string]$Python='python',[switch]$SkipPython,[switch]$Offline)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
New-Item -ItemType Directory -Path (Join-Path $projectRoot '.runtime') -Force | Out-Null
if(-not $SkipPython){
 $workerRoot=Join-Path $projectRoot 'python-worker'
 & $Python -c "import sys; sys.exit(sys.version_info[:2] != (3,12))"
 if($LASTEXITCODE -ne 0){throw 'Python 3.12 required.'}
 & $Python -m venv (Join-Path $workerRoot '.venv')
 if($LASTEXITCODE -ne 0){throw 'Python environment creation failed.'}
 & (Join-Path $workerRoot '.venv/Scripts/python.exe') -m pip install -r (Join-Path $workerRoot 'requirements.lock')
 if($LASTEXITCODE -ne 0){throw 'Python dependency installation failed.'}
}
Push-Location (Join-Path $projectRoot 'frontend')
try { & npm.cmd ci --cache (Join-Path $projectRoot '.runtime/npm-cache');if($LASTEXITCODE -ne 0){throw 'Frontend install failed.'} }finally{Pop-Location}
Push-Location (Join-Path $projectRoot 'backend')
try { $arguments=@('package');if($Offline){$arguments=@('-o')+$arguments};& mvn.cmd @arguments;if($LASTEXITCODE -ne 0){throw 'Backend build failed.'} }finally{Pop-Location}
