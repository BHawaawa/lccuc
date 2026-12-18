param(
    [Parameter(Mandatory=$true)][string]$GameDirectory,
    [string]$ConnectionDirectory = $PSScriptRoot
)
$ErrorActionPreference = 'Stop'
$destination = Join-Path ([IO.Path]::GetFullPath($GameDirectory)) 'config\lccuc-browser'
$source = Join-Path ([IO.Path]::GetFullPath($ConnectionDirectory)) 'config\lccuc-browser'
New-Item -ItemType Directory -Path $destination -Force | Out-Null
foreach ($name in @('config.json', 'hk_ed25519', 'known_hosts')) {
    $sourceFile = Join-Path $source $name
    $targetFile = Join-Path $destination $name
    if (-not (Test-Path -LiteralPath $sourceFile)) { throw "Missing private connection file: $name" }
    if ([IO.Path]::GetFullPath($sourceFile) -ne [IO.Path]::GetFullPath($targetFile)) {
        Copy-Item -LiteralPath $sourceFile -Destination $targetFile -Force
    }
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent().User
    & icacls.exe $targetFile /inheritance:r /grant:r ("*" + $identity.Value + ":(F)") | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Cannot secure connection file: $name" }
    $allowed = @($identity.Value, 'S-1-5-18', 'S-1-5-32-544')
    foreach ($access in (Get-Acl -LiteralPath $targetFile).Access) {
        $sid = $access.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value
        if ($sid -notin $allowed) {
            & icacls.exe $targetFile /remove:g ("*" + $sid) | Out-Null
            if ($LASTEXITCODE -ne 0) { throw "Cannot remove broad connection file access: $name" }
        }
    }
}
if (-not (Get-Command ssh -ErrorAction SilentlyContinue)) { throw 'Install the Windows OpenSSH Client before starting Minecraft.' }
Write-Output "Private HK connection installed: $destination"
Write-Output 'Start Minecraft with lccuc 0.3.0. The mod creates the SSH tunnel automatically.'
