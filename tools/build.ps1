param(
    [switch]$Install,
    [switch]$Clean
)

# Possi build helper: sync web -> assets, build debug APK, optionally install to MuMu
# usage: powershell -File tools\build.ps1 -Install
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = 'C:\Users\siche\AppData\Local\PossiBuild\jdk17'
$gradle = 'C:\Users\siche\AppData\Local\PossiBuild\gradle-8.13\bin\gradle.bat'
$adb = 'C:\Users\siche\AppData\Local\PossiBuild\sdk\platform-tools\adb.exe'
$sdkDir = 'C:\Users\siche\AppData\Local\PossiBuild\sdk'

if (-not (Test-Path $env:JAVA_HOME)) { throw "JDK17 missing: $env:JAVA_HOME" }
if (-not (Test-Path $sdkDir)) { throw "Android SDK missing: $sdkDir" }

$src = Join-Path $root 'web'
$dst = Join-Path $root 'android\app\src\main\assets\web'
if (Test-Path $dst) { Remove-Item $dst -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst) | Out-Null

# 重新生成 flex-gap 兼容 CSS（旧内核 Chrome < 84 用，如极米投影仪）
$py = $null
foreach ($c in @('C:\Users\siche\.workbuddy-ai\binaries\python\versions\3.13.12\python.exe', 'python', 'py')) {
    if ($c -like '*\*') { if (Test-Path $c) { $py = $c; break } }
    else { $cmd = Get-Command $c -ErrorAction SilentlyContinue; if ($cmd) { $py = $cmd.Source; break } }
}
if ($py) {
    & $py (Join-Path $root 'tools\gen-gap-compat.py') | Out-Null
    Write-Output "gap-compat.css regenerated"
} else {
    Write-Output "WARN: python not found, css\gap-compat.css not regenerated"
}

Copy-Item $src $dst -Recurse
$count = (Get-ChildItem $dst -Recurse -File | Measure-Object).Count
Write-Output "web -> assets: $count files"

$gradleArgs = @('-p', (Join-Path $root 'android'), 'assembleDebug', '--console=plain')
if ($Clean) { $gradleArgs += 'clean' }
& $gradle $gradleArgs
if ($LASTEXITCODE -ne 0) { throw "gradle build failed (exit $LASTEXITCODE)" }

$apk = Join-Path $root 'android\app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk)) { throw "APK not found: $apk" }
$mb = [math]::Round((Get-Item $apk).Length / 1MB, 2)
Write-Output "APK: $apk ($mb MB)"

if ($Install) {
    & $adb start-server | Out-Null
    & $adb connect 127.0.0.1:16384 | Out-Null
    Start-Sleep -Milliseconds 900
    $device = '127.0.0.1:16384'
    & $adb -s $device install -r $apk
    if ($LASTEXITCODE -ne 0) { throw "install failed" }
    Write-Output "installed on $device"
}
