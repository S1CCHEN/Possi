#!/bin/bash
# 系统级截屏（真实屏幕，含 SurfaceView 视频帧）。
# MuMu 的 screencap 会在 PNG 前打一行「Multiple displays」警告，剥掉才能用。
# 用法: bash tools/scr.sh <name>
export ANDROID_ADB_SERVER_PORT=5038
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
D="127.0.0.1:16384"
NAME="${1:-scr}"

"$ADB" connect "$D" >/dev/null 2>&1
"$ADB" -s "$D" exec-out screencap -p > "shots/_${NAME}_raw.bin" 2>/dev/null
"$PY" - "$NAME" <<'EOF'
import sys
from PIL import Image
name = sys.argv[1]
data = open(f'shots/_{name}_raw.bin', 'rb').read()
i = data.find(b'\x89PNG')
if i < 0:
    print('ERR no png'); sys.exit(1)
im = Image.open(f'shots/_{name}_raw.bin') if False else None
open(f'shots/{name}.png', 'wb').write(data[i:])
im = Image.open(f'shots/{name}.png').convert('RGB')
w, h = im.size
im.resize((1280, int(h * 1280.0 / w)), Image.LANCZOS).save(f'shots/{name}_s.png')
print('ok', w, h)
EOF
rm -f "shots/_${NAME}_raw.bin"
