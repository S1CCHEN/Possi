#!/bin/bash
# 截图：把除 0 号以外的显示器都截一遍，取文件最大的那张（模拟器多屏镜像，内容最多的就是应用那屏）
# 用法: bash tools/shot.sh <name>
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
DEV="${POSSI_DEV:-emulator-5554}"
NAME="${1:-shot}"
"$ADB" start-server >/dev/null 2>&1

BEST=""; BESTSZ=0
if [ -n "$POSSI_DISP" ]; then
  BEST="$POSSI_DISP"
else
  for d in $("$ADB" -s $DEV shell "dumpsys SurfaceFlinger --display-id" 2>/dev/null | sed -E 's/^Display ([0-9]+).*/\1/' | tr -d '\r'); do
    [ "$d" = "4619827820427265280" ] && continue
    "$ADB" -s $DEV shell screencap -p -d $d //sdcard/_c.png >/dev/null 2>&1 || continue
    SZ=$("$ADB" -s $DEV shell "stat -c %s /sdcard/_c.png" 2>/dev/null | tr -d '\r')
    SZ=${SZ:-0}
    if [ "$SZ" -gt "$BESTSZ" ]; then BESTSZ=$SZ; BEST=$d; fi
  done
fi
[ -z "$BEST" ] && BEST="4619827820427265280"

"$ADB" -s $DEV shell screencap -p -d $BEST //sdcard/_s.png >/dev/null 2>&1
"$ADB" -s $DEV pull //sdcard/_s.png "shots/$NAME.png" >/dev/null 2>&1
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB')
w,h=im.size
im.resize((960, int(h*960.0/w)), Image.LANCZOS).save('shots/${NAME}_s.png')
print('$NAME', w, h, 'disp=$BEST')
"
