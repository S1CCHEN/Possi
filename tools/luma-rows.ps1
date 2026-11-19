param([string]$path, [string]$out="")
Add-Type -AssemblyName System.Drawing
$bmp = [System.Drawing.Bitmap]::FromFile((Resolve-Path $path))
$w = $bmp.Width; $h = $bmp.Height
$rows = New-Object 'double[]' $h
for ($y=0; $y -lt $h; $y++) {
  $sum = 0.0; $n = 0
  for ($x=0; $x -lt $w; $x += 8) {
    $c = $bmp.GetPixel($x,$y)
    $sum += (0.299*$c.R + 0.587*$c.G + 0.114*$c.B); $n++
  }
  $rows[$y] = $sum / $n
}
$bmp.Dispose()
$lines = @()
for ($y=2; $y -lt $h-2; $y++) {
  $d = [math]::Abs(($rows[$y+2]+$rows[$y+1])/2 - ($rows[$y-1]+$rows[$y-2])/2)
  $lines += [pscustomobject]@{ y=$y; pct=[math]::Round(100.0*$y/$h,1); jump=[math]::Round($d,2); luma=[math]::Round($rows[$y],1) }
}
$res = $lines | Sort-Object jump -Descending | Select-Object -First 12
"FILE $path ${w}x${h}"
$res | ForEach-Object { "  y={0,4}  {1,5}%  dLuma={2,6}  luma={3,5}" -f $_.y, $_.pct, $_.jump, $_.luma }
if ($out) {
  $all = $lines | ForEach-Object { "{0},{1}" -f $_.y, $_.luma }
  $all | Set-Content -Encoding utf8 $out
  "  curve -> $out"
}
