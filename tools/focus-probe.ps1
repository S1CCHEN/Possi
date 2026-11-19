param(
    [string]$Out = "shots\focus-probe.html",
    [string]$Query = "?nosplash=1",
    [int]$Wait = 6000
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$index = Join-Path $root 'web\index.html'
$probeJs = Join-Path $root 'tools\focus-probe.js'
$tmpHtml = Join-Path $root 'web\_fp.html'
$tmpProfile = Join-Path $env:TEMP ('possi_fp_' + [guid]::NewGuid().ToString('N').Substring(0, 8))

$js = Get-Content $probeJs -Raw -Encoding UTF8
$probe = "<script>`n" + $js + "`n</script>"

$html = Get-Content $index -Raw -Encoding UTF8
$html = $html.Replace('</body>', $probe + '</body>')
[System.IO.File]::WriteAllText($tmpHtml, $html, (New-Object System.Text.UTF8Encoding($false)))

$url = 'file:///' + $tmpHtml.Replace('\', '/') + $Query
$ErrorActionPreference = 'SilentlyContinue'
$dom = & $edge --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
    --log-level=3 --user-data-dir=$tmpProfile --virtual-time-budget=$Wait `
    --window-size="1944,1172" --dump-dom $url 2>$null | Out-String
$ErrorActionPreference = 'Stop'
Remove-Item $tmpHtml -Force -ErrorAction SilentlyContinue
Remove-Item $tmpProfile -Recurse -Force -ErrorAction SilentlyContinue
[System.IO.File]::WriteAllText((Join-Path $root $Out), $dom, (New-Object System.Text.UTF8Encoding($false)))
$m = [regex]::Match($dom, 'FPROBE\[(.*?)\]ENDFP', 'Singleline')
if ($m.Success) { Write-Output "OK -> $Out" } else { Write-Output "no probe output" }
