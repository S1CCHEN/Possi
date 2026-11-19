#!/bin/bash
# 截 Possi 页面本身（不含系统输入法浮层）
# 用法: bash tools/possi-shot.sh <名字>
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
DEV="${POSSI_DEV:-emulator-5554}"
PORT="${POSSI_PORT:-9444}"
NAME="${1:-shot}"
PID=$("$ADB" -s "$DEV" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
[ -z "$PID" ] && { echo "ERR: app not running"; exit 1; }
TGT=$("$NODE" -e "
fetch('http://127.0.0.1:$PORT/json').then(r=>r.json()).then(a=>{
  var p=a.filter(x=>x.type==='page' && /android_asset/.test(x.url))[0];
  console.log(p?p.id:'');
}).catch(()=>console.log(''));")
[ -z "$TGT" ] && { echo "ERR: no target"; exit 1; }
"$NODE" tools/cdp-shot.mjs "$TGT" "shots/$NAME.png" "$PORT"
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB'); w,h=im.size
im.resize((1280,int(h*1280.0/w)),Image.LANCZOS).save('shots/${NAME}_s.png'); print('ok',w,h)"
