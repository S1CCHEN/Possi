param(
    [string]$Out = "shot.png"
)

# 从 Windows 侧截取 MuMu 播放器窗口（PrintWindow + PW_RENDERFULLCONTENT）。
# adb screencap 在 MuMu 多虚拟屏下经常截到黑屏或别的应用，这里直接抓宿主窗口最稳。
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public class PossiWin32 {
    [StructLayout(LayoutKind.Sequential)]
    public struct RECT { public int Left; public int Top; public int Right; public int Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT r);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr hWnd, IntPtr hdc, uint flags);
}
"@

$win = $null
foreach ($p in (Get-Process -Name 'MuMuNxDevice', 'MuMuNxMain', 'NemuPlayer', 'MuMuPlayer' -ErrorAction SilentlyContinue)) {
    if ($p.MainWindowHandle -ne [IntPtr]::Zero) {
        $rect = New-Object PossiWin32+RECT
        [void][PossiWin32]::GetWindowRect($p.MainWindowHandle, [ref]$rect)
        $w = $rect.Right - $rect.Left
        $h = $rect.Bottom - $rect.Top
        if ($w -gt 300 -and $h -gt 200) { $win = $p; break }
    }
}
if (-not $win) { Write-Output 'no MuMu window'; exit 1 }

$rect = New-Object PossiWin32+RECT
[void][PossiWin32]::GetWindowRect($win.MainWindowHandle, [ref]$rect)
$w = $rect.Right - $rect.Left
$h = $rect.Bottom - $rect.Top
$bmp = New-Object System.Drawing.Bitmap($w, $h)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$hdc = $g.GetHdc()
[void][PossiWin32]::PrintWindow($win.MainWindowHandle, $hdc, 2)
$g.ReleaseHdc($hdc)
$g.Dispose()

$dir = Split-Path -Parent $Out
if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
$bmp.Save($Out, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()

$size = (Get-Item $Out).Length
Write-Output "saved $Out (window=$($win.ProcessName) ${w}x${h} $size bytes)"
