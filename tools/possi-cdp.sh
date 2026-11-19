#!/bin/bash
# 只连 Possi 应用自己的 WebView（模拟器上 9333 常被别的调试端口占着，
# 而且 /json 里可能同时挂着 Edge 的其他页面）
# 用法: bash tools/possi-cdp.sh <jsfile> [等待毫秒]
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
DEV="${POSSI_DEV:-emulator-5554}"
PORT="${POSSI_PORT:-9444}"
JS="$1"
WAIT="${2:-0}"
PID=$("$ADB" -s "$DEV" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
if [ -z "$PID" ]; then
  "$ADB" -s "$DEV" shell "monkey -p com.possi.tvbox -c android.intent.category.LAUNCHER 1" >/dev/null 2>&1
  sleep 7
  PID=$("$ADB" -s "$DEV" shell pidof com.possi.tvbox | tr -d '\r\n ')
fi
echo "pid=$PID"
"$ADB" -s "$DEV" forward --remove tcp:$PORT >/dev/null 2>&1
"$ADB" -s "$DEV" forward tcp:$PORT localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
[ "$WAIT" != "0" ] && sleep $(awk "BEGIN{print $WAIT/1000}")
TGT=$("$NODE" -e "
fetch('http://127.0.0.1:$PORT/json').then(r=>r.json()).then(a=>{
  var p=a.filter(x=>x.type==='page' && /android_asset/.test(x.url))[0] || a.filter(x=>x.type==='page')[0];
  console.log(p?p.id:'');
}).catch(()=>console.log(''));")
echo "target=$TGT"
[ -z "$TGT" ] && { echo "ERR: no target"; exit 1; }
CDP_TIMEOUT_MS=120000 "$NODE" tools/cdp-run.mjs "$JS" "$TGT" "$PORT"
