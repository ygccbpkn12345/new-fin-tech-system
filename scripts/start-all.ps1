param([switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root '.runtime'
$properties = Join-Path $runtime 'database.properties'
if (!(Test-Path -LiteralPath $properties) -or
    !(Select-String -LiteralPath $properties -SimpleMatch 'jdbc:mysql://127.0.0.1:19307/new_fin_tech_system?' -Quiet)) {
    throw '未找到新项目独立数据库配置，请检查 .runtime/database.properties'
}
$env:SPRING_PROFILES_ACTIVE = 'mysql'
$env:ANALYST_MYSQL_PROPERTIES = $properties
$env:WORKER_PORT = '8010'
$env:SERVER_PORT = '8080'
$env:WORKER_BASE_URL = 'http://127.0.0.1:8010'
$env:JAVA_API_URL = 'http://127.0.0.1:8080'

function Test-ProjectService($name, $url) {
    $request = [Net.WebRequest]::Create($url)
    $request.Proxy = $null
    $request.Timeout = 3000
    try {
        $response = $request.GetResponse()
        try {
            $reader = New-Object IO.StreamReader($response.GetResponseStream())
            $body = $reader.ReadToEnd()
            if ($name -eq 'frontend') { return $body.Contains('<title>Analyst') }
            $json = $body | ConvertFrom-Json
            if ($name -eq 'worker') { return [bool]$json.instanceId }
            return ($json.data.service -eq 'analyst-api' -and $json.data.status -eq 'UP')
        } finally { $response.Dispose() }
    } catch { return $false }
}

function Start-ProjectService($name, $port, $path) {
    $url = "http://127.0.0.1:$port$path"
    if (Test-ProjectService $name $url) {
        Write-Host "$name 已运行，跳过。"
        return
    }
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    if ($listeners.Port -contains $port) {
        throw "端口 $port 已占用但健康检查未通过，请检查 $url"
    }
    Write-Host "正在启动 $name ..."
    $log = Join-Path $runtime "start-$name"
    $process = Start-Process powershell.exe -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File','.\scripts\start.ps1','-Service',$name -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput "$log.out" -RedirectStandardError "$log.err"
    $deadline = (Get-Date).AddMinutes(3)
    while (!$process.HasExited -and (Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 1
        if (Test-ProjectService $name $url) {
            Write-Host "$name 已就绪。"
            return
        }
    }
    throw "$name 未就绪，请检查 $log.out 和 $log.err"
}

Start-ProjectService worker 8010 '/internal/health'
Start-ProjectService backend 8080 '/api/v1/health'
Start-ProjectService frontend 5176 '/'
$homeUrl = 'http://127.0.0.1:5176/'
Write-Host "项目已启动 $homeUrl" -ForegroundColor Green
if (!$NoBrowser) { Start-Process $homeUrl }
