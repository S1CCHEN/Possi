#!/bin/bash
# 搜索页拼音键盘：跑一段 JS → 截 WebView → 再跑一段 JS 打印状态
# 用法: bash tools/pyshot.sh <jsfile> <outName> [extraJs]
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
DEV="${POSSI_DEV:-emulator-5554}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
JS="$1"
NAME="${2:-py}"
EXTRA="$3"
mkdir -p shots

"$ADB" start-server >/dev/null 2>&1
# TCP 设备（127.0.0.1:16384）在 adb server 重启后会掉，必须先 connect 再 wait
case "$DEV" in
  *:*) "$ADB" connect $DEV >/dev/null 2>&1 ;;
esac
"$ADB" -s $DEV wait-for-device
"$ADB" -s $DEV shell "am force-stop com.possi.tvbox" >/dev/null 2>&1
sleep 1
"$ADB" -s $DEV shell "am start -n com.possi.tvbox/.MainActivity -e startUrl 'file:///android_asset/web/index.html?nosplash=1'" >/dev/null 2>&1
sleep 9
PID=$("$ADB" -s $DEV shell "pidof com.possi.tvbox" 2>/dev/null | tr -d '\r\n ')
echo "pid=$PID"
[ -z "$PID" ] && { echo "ERR: app not running"; exit 1; }
"$ADB" -s $DEV forward --remove-all >/dev/null 2>&1
"$ADB" -s $DEV forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
sleep 1
TARGET=$("$NODE" -e "
fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{
  const p=a.find(t=>t.type==='page');
  console.log(p?p.id:'');
}).catch(()=>console.log(''));
")
[ -z "$TARGET" ] && { echo "ERR: no target"; exit 1; }
echo "--- eval ---"
CDP_TIMEOUT_MS=150000 "$NODE" tools/cdp-run.mjs "$JS" "$TARGET" 9333
echo "--- shot ---"
"$NODE" tools/cdp-shot.mjs "shots/$NAME.png" "$TARGET" 9333
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB')
w,h=im.size
im.resize((1280,int(h*1280.0/w)), Image.LANCZOS).save('shots/${NAME}_s.png')
print('shot', w, h)
" 2>/dev/null
if [ -n "$EXTRA" ]; then
  echo "--- extra ---"
  CDP_TIMEOUT_MS=150000 "$NODE" tools/cdp-run.mjs "$EXTRA" "$TARGET" 9333
fi
