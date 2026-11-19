param(
    [string]$Out = "shots\dom.html",
    [string]$Query = "?nosplash=1",
    [int]$Wait = 5000,
    [string]$Sels = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$index = Join-Path $root 'web\index.html'
$tmpHtml = Join-Path $root 'web\_dom.html'
$tmpProfile = Join-Path $env:TEMP ('possi_edge_' + [guid]::NewGuid().ToString('N').Substring(0, 8))

if (-not $Sels) {
    $Sels = ".topbar,.topbar-right,.hud-pill,.clock-pill,.hud-time,.avatar,#screen-home .hero,#screen-home .hero-bg,#screen-home .hero-vignette,#screen-home .home-wall,#screen-home .rows,#screen-home .home-scrim,#screen-home .rail,#screen-home .rail-title,#screen-home .rail-track,#screen-home .poster-card,#screen-home .poster-item,.page-meter"
}

$probe = @"
<script>
setTimeout(function(){
  function r(sel){
    var e=document.querySelector(sel); if(!e) return null;
    var b=e.getBoundingClientRect();
    var cs=getComputedStyle(e);
    return {sel:sel,x:Math.round(b.x),y:Math.round(b.y),w:Math.round(b.width),h:Math.round(b.height),
      bg:cs.backgroundColor,bgi:cs.backgroundImage.slice(0,80),fs:cs.fontSize,fw:cs.fontWeight,pad:cs.padding,br:cs.borderRadius};
  }
  var out=[];
  '$Sels'.split(',').forEach(function(s){var o=r(s); if(o) out.push(o);});
  var pre=document.createElement('pre');
  pre.id='geo';
  pre.textContent='GEOPAYLOAD['+JSON.stringify(out)+']ENDGEO';
  document.body.appendChild(pre);
}, 2400);
</script>
"@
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
$ms = [regex]::Matches($dom, 'GEOPAYLOAD\[(\[.*?\])\]ENDGEO', 'Singleline')
$m = if ($ms.Count -gt 0) { $ms[$ms.Count - 1] } else { $null }
if ($m.Success) {
    $arr = $m.Groups[1].Value | ConvertFrom-Json
    foreach ($o in $arr) {
        "{0,-30} x={1,-5} y={2,-5} w={3,-5} h={4,-5} fs={5,-9} fw={6,-4} pad={7} br={8}" -f $o.sel,$o.x,$o.y,$o.w,$o.h,$o.fs,$o.fw,$o.pad,$o.br
    }
    ""
    foreach ($o in $arr) { "{0,-30} bg={1} bgi={2}" -f $o.sel,$o.bg,$o.bgi }
} else { Write-Output "no geo" }
