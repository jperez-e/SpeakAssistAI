# Compila y prueba SpeakAssist AI. Uso: .\scripts\build.ps1 [-Emulator] [-SkipTests]
param([switch]$Emulator, [switch]$SkipTests)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (-not $env:JAVA_HOME) {
    $jbr = 'C:\Program Files\Android\Android Studio\jbr'
    if (Test-Path $jbr) { $env:JAVA_HOME = $jbr } else { throw 'Define JAVA_HOME con un JDK 21 o posterior.' }
}
Push-Location $root
try {
    if (-not $SkipTests) {
        & .\gradlew.bat --console=plain :core:test :app:testDebugUnitTest
        if ($LASTEXITCODE -ne 0) { throw 'Fallaron las pruebas.' }
    }
    $extra = @(); $name = 'SpeakAssist-AI-0.1.0-preview.apk'
    if ($Emulator) { $extra = @('-PemulatorAbi=1'); $name = 'SpeakAssist-AI-0.1.0-emulador.apk' }
    & .\gradlew.bat --console=plain :app:assemblePreview @extra
    if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación.' }
    New-Item -ItemType Directory -Force dist | Out-Null
    Copy-Item app\build\outputs\apk\preview\app-preview.apk "dist\$name" -Force
    $hash = (Get-FileHash "dist\$name" -Algorithm SHA256).Hash.ToLower()
    Set-Content "dist\$name.sha256" "$hash  $name" -Encoding ascii
    Write-Output "dist\$name  $hash"
} finally { Pop-Location }
