param(
  [string]$Root = (Split-Path -Parent $PSScriptRoot)
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$res = Join-Path $Root 'android\app\src\main\res'
$src = Join-Path $Root 'assets-src\render'

function Resize-Png([string]$inFile, [string]$outFile, [int]$w, [int]$h) {
  $img = [System.Drawing.Image]::FromFile($inFile)
  try {
    $bmp = New-Object System.Drawing.Bitmap($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    try {
      $g.CompositingMode = [System.Drawing.Drawing2D.CompositingMode]::SourceOver
      $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
      $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
      $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
      $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
      $g.Clear([System.Drawing.Color]::Transparent)
      $g.DrawImage($img, 0, 0, $w, $h)
    } finally { $g.Dispose() }
    $dir = Split-Path -Parent $outFile
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
    $bmp.Save($outFile, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
  } finally { $img.Dispose() }
}

$densities = @{
  'mdpi'    = 1
  'hdpi'    = 1.5
  'xhdpi'   = 2
  'xxhdpi'  = 3
  'xxxhdpi' = 4
}

foreach ($d in $densities.Keys) {
  $scale = $densities[$d]
  $icon = [int](48 * $scale)
  Resize-Png (Join-Path $src 'icon-light.png') (Join-Path $res "mipmap-$d\ic_launcher.png") $icon $icon
  Resize-Png (Join-Path $src 'icon-dark.png')  (Join-Path $res "mipmap-$d\ic_launcher_dark.png") $icon $icon
  $fg = [int](108 * $scale)
  Resize-Png (Join-Path $src 'icon-foreground.png') (Join-Path $res "mipmap-$d\ic_launcher_foreground.png") $fg $fg
}

New-Item -ItemType Directory -Force -Path (Join-Path $res 'drawable-nodpi') | Out-Null
Copy-Item (Join-Path $src 'banner-light.png') (Join-Path $res 'drawable-nodpi\tv_banner_light.png') -Force
Copy-Item (Join-Path $src 'banner-dark.png')  (Join-Path $res 'drawable-nodpi\tv_banner_dark.png') -Force

Write-Host ('icons generated -> ' + $res)
