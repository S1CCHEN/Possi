#!/bin/bash
# 一体化：连接 → 启动 → 端口转发 → 跑 JS
# 用法: bash tools/cdp.sh <jsfile> ["?query"] [waitMs]
# 设备: POSSI_DEV=emulator-5554 可切模拟器
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
DEV="${POSSI_DEV:-192.168.28.173:5555}"
JS="$1"
QUERY="${2:-?nosplash=1}"
WAIT="${3:-9000}"
"$ADB" start-server >/dev/null 2>&1
case "$DEV" in
  emulator-*) ;;
  *) "$ADB" connect $DEV >/dev/null 2>&1 ;;
esac
"$ADB" -s $DEV shell "am force-stop com.possi.tvbox" >/dev/null 2>&1
sleep 1
"$ADB" -s $DEV shell "am start -n com.possi.tvbox/.MainActivity -e startUrl 'file:///android_asset/web/index.html$QUERY'" >/dev/null 2>&1
sleep $((WAIT/1000))
PID=$("$ADB" -s $DEV shell "pidof com.possi.tvbox" 2>/dev/null | tr -d '\r\n ')
echo "pid=$PID"
if [ -z "$PID" ]; then echo "ERR: app not running"; exit 1; fi
"$ADB" -s $DEV forward --remove-all >/dev/null 2>&1
"$ADB" -s $DEV forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
sleep 1
TARGET=$("$NODE" -e "
fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{
  const p=a.find(t=>t.type==='page');
  console.log(p?p.id:'');
}).catch(()=>console.log(''));
")
echo "target=$TARGET"
if [ -z "$TARGET" ]; then echo "ERR: no target"; exit 1; fi
CDP_TIMEOUT_MS=150000 "$NODE" tools/cdp-run.mjs "$JS" "$TARGET" 9333
