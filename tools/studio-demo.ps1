param([int]$Port = 18769)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $gson = Get-ChildItem "$env:USERPROFILE/.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10*/*/gson-2.10*.jar" | Select-Object -First 1
    if (!$gson) { throw 'Run dev.ps1 compileJava first.' }
    $src='src/main/java/cn/lccuc/builder'
    javac -encoding UTF-8 --release 17 -cp $gson.FullName -d build/studio-demo "$src/Blueprint.java" "$src/Studio.java" "$src/StudioWeb.java" tools/StudioDemo.java
    if ($LASTEXITCODE) { throw 'Compilation failed' }
    java -cp "build/studio-demo;src/main/resources;$($gson.FullName)" StudioDemo $Port
} finally { Pop-Location }
