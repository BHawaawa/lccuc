param(
    [string]$GameDirectory = (Join-Path $PSScriptRoot 'run'),
    [switch]$Start,
    [string]$NpmCli = ''
)
$ErrorActionPreference = 'Stop'
$gamePath = [IO.Path]::GetFullPath($GameDirectory)
$configDirectory = Join-Path $gamePath 'config\lccuc-browser'
$serviceDirectory = Join-Path $configDirectory 'service'
$configFile = Join-Path $configDirectory 'config.json'
New-Item -ItemType Directory -Path $serviceDirectory -Force | Out-Null

$nodeCommand = Get-Command node -ErrorAction SilentlyContinue
if (-not $nodeCommand) { throw 'Install Node.js 20+ (including npm), then run this script again.' }
$nodePath = $nodeCommand.Source
foreach ($file in @('server.mjs', 'policy.mjs', 'audio.mjs', 'package.json', 'package-lock.json')) {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot "browser-service\$file") -Destination (Join-Path $serviceDirectory $file) -Force
}

if (-not (Test-Path -LiteralPath $configFile)) {
    $config = [ordered]@{
        endpoint = 'http://127.0.0.1:18765'
        token = ([guid]::NewGuid().ToString() + [guid]::NewGuid().ToString())
        autoStart = $true
        nodeExecutable = $nodePath
        width = 960
        height = 540
        framesPerSecond = 8
        jpegQuality = 65
        maxSessions = 8
        maxTabs = 12
        dataDirectory = 'profiles'
        allowPrivateNetworks = $false
        advanceMediaOnRestart = $true
        chromiumExecutable = ''
        browserProxy = ''
        audioEnabled = $false
        ffmpegExecutable = 'ffmpeg'
    }
    $configJson = $config | ConvertTo-Json
    [IO.File]::WriteAllText($configFile, $configJson, [Text.UTF8Encoding]::new($false))
} else {
    $config = Get-Content -Raw -LiteralPath $configFile | ConvertFrom-Json
}

$previousHttpProxy = $env:HTTP_PROXY
$previousHttpsProxy = $env:HTTPS_PROXY
$proxySettings = Get-ItemProperty -LiteralPath 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -ErrorAction SilentlyContinue
if (-not $env:HTTPS_PROXY -and $proxySettings.ProxyEnable -eq 1 -and $proxySettings.ProxyServer -notmatch '=') {
    $proxyAddress = $proxySettings.ProxyServer
    if ($proxyAddress -notmatch '://') { $proxyAddress = "http://$proxyAddress" }
    $env:HTTP_PROXY = $proxyAddress
    $env:HTTPS_PROXY = $proxyAddress
}
Push-Location $serviceDirectory
try {
    if ($NpmCli) { & $nodePath $NpmCli ci }
    else {
        $npmCommand = Get-Command npm.cmd -ErrorAction SilentlyContinue
        if (-not $npmCommand) { throw 'npm.cmd not found. Install Node.js with npm or pass -NpmCli path/to/npm-cli.js.' }
        & $npmCommand.Source ci
    }
    if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
    & $nodePath (Join-Path $serviceDirectory 'node_modules\playwright\cli.js') install chromium
    if ($LASTEXITCODE -ne 0) { throw 'Chromium installation failed' }
} finally {
    Pop-Location
    $env:HTTP_PROXY = $previousHttpProxy
    $env:HTTPS_PROXY = $previousHttpsProxy
}

Write-Output "Browser service installed: $serviceDirectory"
Write-Output "Persistent profiles: $(Join-Path $configDirectory 'profiles')"
if ($Start) {
    $healthy = $false
    try {
        $health = Invoke-RestMethod -Uri "$($config.endpoint)/health" -Headers @{Authorization="Bearer $($config.token)"} -TimeoutSec 2
        $healthy = $health.ready
    } catch {}
    if ($healthy) { Write-Output 'Browser service is already running.' }
    else {
        Start-Process -FilePath $nodePath -ArgumentList @('"' + (Join-Path $serviceDirectory 'server.mjs') + '"', '--config', '"' + $configFile + '"') `
            -WorkingDirectory $serviceDirectory -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $serviceDirectory 'stdout.log') -RedirectStandardError (Join-Path $serviceDirectory 'stderr.log') | Out-Null
        Write-Output 'Started persistent browser service in the background.'
    }
}
