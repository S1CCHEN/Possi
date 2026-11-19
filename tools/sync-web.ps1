# 把 web/ 同步到 Android 工程的 assets 目录
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root "web"
$dst = Join-Path $root "android\app\src\main\assets\web"

if (-not (Test-Path $src)) { throw "找不到 web 目录: $src" }
if (Test-Path $dst) { Remove-Item $dst -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst) | Out-Null
Copy-Item $src $dst -Recurse

$count = (Get-ChildItem $dst -Recurse -File | Measure-Object).Count
Write-Output "已同步 $count 个文件 -> $dst"
