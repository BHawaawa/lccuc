# Windows helper for the Fabric 1.20.1 development environment.
# Packaging tasks build with the next patch version and persist that version only
# after Gradle succeeds. Runtime and inspection tasks keep the current version.
$ErrorActionPreference = 'Stop'
$taskArguments = @($args)
if ($taskArguments.Count -eq 0) {
    $taskArguments = @('build')
}

$packagingTasks = @('build', 'remapJar', 'jar', 'slimJar', 'releaseZip', 'publish', 'publishToMavenLocal')
$shouldBumpVersion = $false
foreach ($argument in $taskArguments) {
    $taskName = ($argument -split '=')[0]
    if ($packagingTasks -contains $taskName) {
        $shouldBumpVersion = $true
        break
    }
}

$propertiesPath = Join-Path $PSScriptRoot 'gradle.properties'
$propertiesText = Get-Content -LiteralPath $propertiesPath -Raw
$versionMatch = [regex]::Match($propertiesText, '(?m)^mod_version=(\d+)\.(\d+)\.(\d+)\s*$')
if (-not $versionMatch.Success) {
    throw 'gradle.properties must contain mod_version=x.y.z.'
}
$currentVersion = [version]::new(
    [int]$versionMatch.Groups[1].Value,
    [int]$versionMatch.Groups[2].Value,
    [int]$versionMatch.Groups[3].Value)
$nextVersion = [version]::new($currentVersion.Major, $currentVersion.Minor, $currentVersion.Build + 1)

$jdkCandidates = @()
if ($env:JAVA_HOME) {
    $jdkCandidates += $env:JAVA_HOME
}
$jdkCandidates += @(Get-ChildItem -Path "$env:USERPROFILE\.jdks", "$env:ProgramFiles\Microsoft", "$env:ProgramFiles\Java" -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
$jdk17 = $jdkCandidates | Where-Object {
    $releaseFile = Join-Path $_ 'release'
    (Test-Path -LiteralPath $releaseFile) -and
        (Test-Path -LiteralPath (Join-Path $_ 'bin\javac.exe')) -and
        (Select-String -LiteralPath $releaseFile -Pattern '^JAVA_VERSION="17\.' -Quiet)
} | Select-Object -First 1
if (-not $jdk17) {
    throw 'Java 17 JDK not found. Install it under ~/.jdks or set JAVA_HOME.'
}

$proxyArguments = @()
$proxySettings = Get-ItemProperty -LiteralPath 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -ErrorAction SilentlyContinue
if ($proxySettings.ProxyEnable -eq 1 -and $proxySettings.ProxyServer) {
    foreach ($protocol in @('http', 'https')) {
        $proxyAddress = $proxySettings.ProxyServer
        if ($proxyAddress -match '=') {
            $entry = $proxyAddress -split ';' | Where-Object { $_ -like "$protocol=*" } | Select-Object -First 1
            if (-not $entry) { continue }
            $proxyAddress = $entry.Substring($entry.IndexOf('=') + 1)
        }
        if ($proxyAddress -notmatch '://') { $proxyAddress = "http://$proxyAddress" }
        $proxyUri = [Uri]$proxyAddress
        $proxyArguments += "-D$protocol.proxyHost=$($proxyUri.Host)"
        $proxyArguments += "-D$protocol.proxyPort=$($proxyUri.Port)"
    }
}

$previousJavaHome = $env:JAVA_HOME
Push-Location $PSScriptRoot
try {
    $env:JAVA_HOME = $jdk17
    $versionArguments = @()
    if ($shouldBumpVersion) {
        $versionArguments = @("-Pmod_version=$nextVersion")
        Write-Host "Building version $nextVersion (current version $currentVersion will be updated after a successful build)."
    }
    $offlineArguments = @()
    if ($taskArguments -contains 'build' -or $taskArguments -contains 'remapJar' -or $taskArguments -contains 'jar' -or $taskArguments -contains 'slimJar') {
        $offlineArguments = @('-PskipOfflineBrowserPackaging')
        Write-Host 'Development build: offline browser bundle is omitted because no verified runtime input is present.'
    }
    & .\gradlew.bat @proxyArguments @versionArguments @offlineArguments @taskArguments
    $buildExitCode = $LASTEXITCODE
    if ($buildExitCode -eq 0 -and $shouldBumpVersion) {
        $updatedProperties = [regex]::Replace(
            $propertiesText,
            '(?m)^mod_version=\d+\.\d+\.\d+\s*$',
            "mod_version=$nextVersion")
        Set-Content -LiteralPath $propertiesPath -Value $updatedProperties -Encoding UTF8
        Write-Host "Version updated to $nextVersion."
    }
} finally {
    $env:JAVA_HOME = $previousJavaHome
    Pop-Location
}
exit $buildExitCode
