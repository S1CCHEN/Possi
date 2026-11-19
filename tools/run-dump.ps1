param(
    [Parameter(Mandatory = $true)][string]$Url,
    [Parameter(Mandatory = $true)][string]$Out,
    [int]$Wait = 9000
)
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$profile = Join-Path $env:TEMP ('possi_dump_' + [guid]::NewGuid().ToString('N').Substring(0, 8))
$ErrorActionPreference = 'SilentlyContinue'
$dom = & $edge --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
    --log-level=3 --user-data-dir=$profile --virtual-time-budget=$Wait `
    --window-size="1944,1172" --dump-dom $Url 2>$null | Out-String
$ErrorActionPreference = 'Stop'
Remove-Item $profile -Recurse -Force -ErrorAction SilentlyContinue
[System.IO.File]::WriteAllText($Out, $dom, (New-Object System.Text.UTF8Encoding($false)))
Write-Output ("dom length: " + $dom.Length)
