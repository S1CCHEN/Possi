#!/bin/bash
# 取回播放器自绘快照 → shots/<name>.png + <name>_s.png
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
DEV="${POSSI_DEV:-emulator-5554}"
NAME="${1:-snap}"
"$ADB" start-server >/dev/null 2>&1
"$ADB" -s $DEV pull //sdcard/Android/data/com.possi.tvbox/files/snap.png "shots/$NAME.png" 2>&1 | tail -1
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB')
w,h=im.size
im.resize((960, int(h*960.0/w)), Image.LANCZOS).save('shots/${NAME}_s.png')
print('$NAME', w, h)
"
