param(
    [string]$Out = "shot.png",
    [string]$StartUrl = "",
    [string]$Keys = "",
    [int]$WaitMs = 2600,
    [int]$DelayMs = 0,
    [switch]$NoReverse,
    [switch]$NoLaunch
)

# MuMu 截图 + 启动 helper
# 用法：
#   powershell -File tools\mumu-shot.ps1 -Out shots\a.png
#   powershell -File tools\mumu-shot.ps1 -Out shots\b.png -StartUrl "?nosplash=1&qa=sources" -Keys "down,enter"
# 说明：TraeCode 每次命令结束会回收子进程，adb server 随之退出，
#       所以 connect / reverse / 启动 / 截图必须在同一个进程里完成。

$ErrorActionPreference = 'SilentlyContinue'
$adb = 'C:\Users\siche\AppData\Local\PossiBuild\sdk\platform-tools\adb.exe'
$pkg = 'com.possi.tvbox'
$tmp = Join-Path $env:TEMP 'possi_shot'
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

if ($DelayMs -gt 0) { Start-Sleep -Milliseconds $DelayMs }

& $adb start-server | Out-Null
& $adb connect 127.0.0.1:16384 | Out-Null
Start-Sleep -Milliseconds 900
$devices = (& $adb devices) -join "`n"
$device = $null
if ($devices -match '(127\.0\.0\.1:\d+)\s+device') { $device = $Matches[1] }
elseif ($devices -match '(emulator-5554)\s+device') { $device = 'emulator-5554' }
if (-not $device) { Write-Output "no device"; exit 1 }
& $adb -s $device wait-for-device | Out-Null

if (-not $NoReverse) {
    & $adb -s $device reverse tcp:8899 tcp:8899 | Out-Null
}

# 让指针位置从根节点开始，避免上一次调试停留的焦点干扰
if ($StartUrl -and -not $NoLaunch) {
    & $adb -s $device shell "am force-stop $pkg" | Out-Null
    Start-Sleep -Milliseconds 700
    $url = "file:///android_asset/web/index.html"
    if ($StartUrl.StartsWith("?")) { $url += $StartUrl } else { $url += "?" + $StartUrl }
    & $adb -s $device shell "am start -n $pkg/.MainActivity -e startUrl '$url'" | Out-Null
}

if ($WaitMs -gt 0) { Start-Sleep -Milliseconds $WaitMs }

if ($Keys) {
    $map = @{
        up = 'KEYCODE_DPAD_UP'; down = 'KEYCODE_DPAD_DOWN'; left = 'KEYCODE_DPAD_LEFT'; right = 'KEYCODE_DPAD_RIGHT';
        enter = 'KEYCODE_DPAD_CENTER'; ok = 'KEYCODE_DPAD_CENTER'; back = 'KEYCODE_BACK'; menu = 'KEYCODE_MENU';
        play = 'KEYCODE_MEDIA_PLAY_PAUSE'
    }
    foreach ($k in ($Keys -split ',')) {
        $k = $k.Trim().ToLower()
        if (-not $k) { continue }
        $code = $map[$k]
        if (-not $code) { $code = 'KEYCODE_' + $k.ToUpper() }
        & $adb -s $device shell "input keyevent $code" | Out-Null
        Start-Sleep -Milliseconds 420
    }
    Start-Sleep -Milliseconds 650
}

# MuMu 会把每个应用放进独立的虚拟屏（mumuscreen000 是桌面），同一模拟器里可能还跑着别的
# 应用（如 TVBox）。实测规律：应用图层挂在 LayerStack=N，但真正能截到画面的屏是 N-1
# （N 本身截出来是黑屏 ~10KB）。所以先解析 LayerStack，再按 N-1/N/N-2 顺序找有内容的屏。
$ids = ''
for ($i = 0; $i -lt 6; $i++) {
    $ids = (& $adb -s $device shell "dumpsys SurfaceFlinger --display-id" 2>&1) -join "`n"
    if ($ids -match 'displayName=') { break }
    Start-Sleep -Milliseconds 500
}

$portToToken = @{}
$tokens = @()
foreach ($m in [regex]::Matches($ids, 'Display (\d+) \(HWC display (\d+)\):[^\r\n]*displayName="([^"]+)"')) {
    $portToToken[[int]$m.Groups[2].Value] = $m.Groups[1].Value
    if ($m.Groups[3].Value -ne 'mumuscreen000') { $tokens += $m.Groups[1].Value }
}
if ($tokens.Count -eq 0) {
    foreach ($m in [regex]::Matches($ids, 'Display (\d+) \(HWC[^\r\n]*')) { $tokens += $m.Groups[1].Value }
}
if ($tokens.Count -eq 0) { $tokens += 'MAIN' }

$stack = -1
for ($try = 0; $try -lt 4 -and $stack -lt 0; $try++) {
    $ls = (& $adb -s $device shell "dumpsys SurfaceFlinger | grep -B15 'com\.possi\.tvbox/com\.possi\.tvbox\.' | grep -o 'LayerStack=[0-9]*' | tail -1" 2>&1) -join ''
    $sm = [regex]::Match($ls, 'LayerStack=(\d+)')
    if ($sm.Success) { $stack = [int]$sm.Groups[1].Value } else { Start-Sleep -Milliseconds 800 }
}

function Grab([string]$t, [string]$name) {
    $local = Join-Path $tmp "$name.png"
    Remove-Item $local -Force
    if ($t -eq 'MAIN') {
        & $adb -s $device shell "screencap -p /sdcard/_ps_$name.png" | Out-Null
    } else {
        & $adb -s $device shell "screencap -p -d $t /sdcard/_ps_$name.png" | Out-Null
    }
    & $adb -s $device pull "/sdcard/_ps_$name.png" $local | Out-Null
    if (Test-Path $local) {
        return @{ token = $t; path = $local; hash = (Get-FileHash $local -Algorithm MD5).Hash; size = (Get-Item $local).Length }
    }
    return $null
}

$order = @()
if ($stack -ge 0) {
    foreach ($off in @(-1, 0, -2, 1, -3)) {
        if ($portToToken.ContainsKey($stack + $off)) {
            $tk = $portToToken[$stack + $off]
            if ($order -notcontains $tk) { $order += $tk }
        }
    }
}
foreach ($t in $tokens) { if ($order -notcontains $t) { $order += $t } }

$live = $null
for ($i = 0; $i -lt 5 -and -not $live; $i++) {
    foreach ($t in $order) {
        $r = Grab $t "try${i}_$t"
        if ($r -and $r.size -gt 30000) { $live = $t; break }
    }
    if (-not $live) { Start-Sleep -Milliseconds 700 }
}

if (-not $live) {
    # 兜底：逐屏截图，按下方向键看哪块屏画面变了
    $first = @{}
    foreach ($t in $tokens) {
        $r = Grab $t "a_$t"
        if ($r) { $first[$t] = $r }
    }
    & $adb -s $device shell "input keyevent KEYCODE_DPAD_DOWN" | Out-Null
    Start-Sleep -Milliseconds 600
    foreach ($t in $tokens) {
        $r = Grab $t "b_$t"
        if ($r -and $first[$t] -and $r.hash -ne $first[$t].hash) { $live = $t; break }
    }
    & $adb -s $device shell "input keyevent KEYCODE_DPAD_UP" | Out-Null
    Start-Sleep -Milliseconds 600
    if (-not $live) {
        $best = 0
        foreach ($t in $tokens) { if ($first[$t] -and $first[$t].size -gt $best) { $best = $first[$t].size; $live = $t } }
    }
}

if ($live) {
    $r = Grab $live "final_$live"
    if ($r -and $r.size -ge 5000) {
        Copy-Item $r.path $Out -Force
        Write-Output "saved $Out (device=$device stack=$stack display=$live $($r.size) bytes)"
    } else {
        Write-Output "capture failed (display=$live)"
    }
} else {
    Write-Output "capture failed (no display) tokens=$($tokens -join ',')"
}
