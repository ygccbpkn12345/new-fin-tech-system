param([string]$ConfigPath = '')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $ConfigPath) { $ConfigPath = Join-Path $projectRoot '.runtime/database.properties' }
if (-not (Test-Path -LiteralPath $ConfigPath)) { throw 'Private MySQL configuration is missing.' }
$sourceFile = Join-Path $projectRoot '.runtime/analyst.mv.db'
if (-not (Test-Path -LiteralPath $sourceFile)) { throw 'Existing H2 database not found.' }
$jar = Join-Path $projectRoot 'backend/target/analyst-api-1.0.0-SNAPSHOT-exec.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Run mvn package before migration.' }
# The backend must be stopped. An exclusive file lock prevents a live copy.
$probe = [System.IO.File]::Open($sourceFile, 'Open', 'Read', 'None')
$probe.Dispose()
$backup = Join-Path $projectRoot ('.runtime/analyst-before-mysql-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.mv.db')
Copy-Item -LiteralPath $sourceFile -Destination $backup
$env:MIGRATION_SOURCE_URL = 'jdbc:h2:file:' + (Join-Path $projectRoot '.runtime/analyst').Replace('\','/') + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE;ACCESS_MODE_DATA=r'
try {
  & java '-Dloader.main=cn.analyst.tools.DatabaseMigration' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher $ConfigPath
  if ($LASTEXITCODE -ne 0) { throw 'Migration failed. The existing H2 source and its backup are retained.' }
} finally { Remove-Item Env:\MIGRATION_SOURCE_URL -ErrorAction SilentlyContinue }
