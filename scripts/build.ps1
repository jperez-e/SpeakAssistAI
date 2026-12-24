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
    $extra = @(); $name = 'SpeakAssist-AI-0.2.0-preview.apk'
    if ($Emulator) { $extra = @('-PemulatorAbi=1'); $name = 'SpeakAssist-AI-0.2.0-emulador.apk' }
    & .\gradlew.bat --console=plain :app:assemblePreview @extra
    if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación.' }
    New-Item -ItemType Directory -Force dist | Out-Null
    Copy-Item app\build\outputs\apk\preview\app-preview.apk "dist\$name" -Force
    # Auditoría: contenido nativo, alineación de 16 KB y firma.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path "dist\$name"))
    $libs = $zip.Entries | Where-Object FullName -like 'lib/*'; $zip.Dispose()
    if ($libs.Name -like '*armv9*') { throw 'El APK contiene variantes SVE/SME no validadas.' }
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
    $bt = Get-ChildItem "$sdk\build-tools" | Sort-Object { [version]($_.Name -replace '-.*') } | Select-Object -Last 1
    & "$($bt.FullName)\zipalign.exe" -c -P 16 4 "dist\$name"; if ($LASTEXITCODE -ne 0) { throw 'Alineación incorrecta.' }
    & "$($bt.FullName)\apksigner.bat" verify "dist\$name"; if ($LASTEXITCODE -ne 0) { throw 'Firma incorrecta.' }
    $hash = (Get-FileHash "dist\$name" -Algorithm SHA256).Hash.ToLower()
    Set-Content "dist\$name.sha256" "$hash  $name" -Encoding ascii
    Write-Output "dist\$name  $hash"
} finally { Pop-Location }
