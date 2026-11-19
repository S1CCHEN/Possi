param(
    [string]$Out = "shots\web.png",
    [string]$Query = "?nosplash=1",
    [int]$Wait = 5000,
    [string]$ExtraCss = ""
)

# 用无头 Edge 渲染 web/index.html（和 WebView 同为 Chromium，布局一致），比装 APK 快得多
# 窗口 1944x1172 -> 视口正好 1920x1080（无头窗口有 24/92px 的边框占位）
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$index = Join-Path $root 'web\index.html'
$tmpHtml = Join-Path $root 'web\_shot.html'
$tmpProfile = Join-Path $env:TEMP ('possi_edge_' + [guid]::NewGuid().ToString('N').Substring(0, 8))

$html = Get-Content $index -Raw -Encoding UTF8
if ($ExtraCss) {
    $html = $html.Replace('</head>', '<link rel="stylesheet" href="' + $ExtraCss + '"></head>')
}
[System.IO.File]::WriteAllText($tmpHtml, $html, (New-Object System.Text.UTF8Encoding($false)))

$outPath = Join-Path $root $Out
$url = 'file:///' + $tmpHtml.Replace('\', '/') + $Query
$ErrorActionPreference = 'SilentlyContinue'
& $edge --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
    --log-level=3 --user-data-dir=$tmpProfile --virtual-time-budget=$Wait `
    --window-size="1944,1172" --screenshot="$outPath" $url 2>$null | Out-Null
$ErrorActionPreference = 'Stop'
Start-Sleep -Milliseconds 300
Remove-Item $tmpHtml -Force -ErrorAction SilentlyContinue
Remove-Item $tmpProfile -Recurse -Force -ErrorAction SilentlyContinue
if (Test-Path $outPath) { Write-Output "saved $Out" } else { Write-Output "FAILED" }
