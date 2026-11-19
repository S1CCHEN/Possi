#!/bin/bash
# 一体：确保连接 → 起应用(可选) → 端口转发 → 跑 JS → 可选截图
# 之所以全挤在一个进程里：MuMu 自带的 adb server 会抢 5037，导致每次新 shell
# 里的 adb 都要重开 daemon，而 daemon 一重启，forward 和 connect 全部作废。
#
# 用法:
#   bash tools/dev.sh run  <jsfile>           只跑 JS
#   bash tools/dev.sh shot <name>             只截图
#   bash tools/dev.sh open <jsfile> <name>    跑 JS 再截图
#   bash tools/dev.sh start [query]           冷启动应用
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
D="${POSSI_DEV:-127.0.0.1:16384}"

"$ADB" connect "$D" >/dev/null 2>&1
PID=$("$ADB" -s "$D" shell "pidof com.possi.tvbox" 2>/dev/null | tr -d '\r\n ')

ensure() {
  if [ -z "$PID" ]; then echo "ERR: app not running"; exit 1; fi
  "$ADB" -s "$D" forward --remove-all >/dev/null 2>&1
  "$ADB" -s "$D" forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
  TGT=$("$NODE" -e "fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{const p=a.find(t=>t.type==='page');console.log(p?p.id:'')}).catch(()=>console.log(''))")
  if [ -z "$TGT" ]; then echo "ERR: no devtools target"; exit 1; fi
}

case "$1" in
  start)
    "$ADB" -s "$D" shell am force-stop com.possi.tvbox
    sleep 1
    "$ADB" -s "$D" shell "am start -n com.possi.tvbox/.MainActivity -e startUrl 'file:///android_asset/web/index.html${2:-?nosplash=1}'" >/dev/null 2>&1
    sleep 8
    PID=$("$ADB" -s "$D" shell "pidof com.possi.tvbox" 2>/dev/null | tr -d '\r\n ')
    echo "started pid=$PID"
    ;;
  run)
    ensure
    "$NODE" tools/cdp-run.mjs "$2" "$TGT" 9333
    ;;
  shot)
    ensure
    "$NODE" tools/cdp-shot.mjs "shots/$2.png" "$TGT" 9333
    "$PY" -c "
from PIL import Image
im=Image.open('shots/$2.png').convert('RGB')
w,h=im.size
im.resize((1200,int(h*1200.0/w)),Image.LANCZOS).save('shots/${2}_s.png')
print('size',w,h)"
    ;;
  open)
    ensure
    "$NODE" tools/cdp-run.mjs "$2" "$TGT" 9333
    sleep 1
    "$NODE" tools/cdp-shot.mjs "shots/$3.png" "$TGT" 9333
    "$PY" -c "
from PIL import Image
im=Image.open('shots/$3.png').convert('RGB')
w,h=im.size
im.resize((1200,int(h*1200.0/w)),Image.LANCZOS).save('shots/${3}_s.png')
print('size',w,h)"
    ;;
  *)
    echo "usage: dev.sh {start|run|shot|open} ..."
    ;;
esac
