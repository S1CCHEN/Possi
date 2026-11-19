#!/bin/bash
# 播放页调试一条龙：连 adb → 取 pid → 转发 devtools → 跑 JS → 截图
# 必须全在一个进程里（MuMu 会抢 5037，daemon 一重启 forward 就没了）
# 用法: bash tools/pw.sh js   <jsfile>
#       bash tools/pw.sh shot <name>
#       bash tools/pw.sh open <jsfile> <name>
export ANDROID_ADB_SERVER_PORT=5038
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
D="127.0.0.1:16384"

"$ADB" connect "$D" >/dev/null 2>&1
PID=$("$ADB" -s "$D" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
if [ -z "$PID" ]; then "$ADB" -s "$D" shell "am start -n com.possi.tvbox/.MainActivity" >/dev/null 2>&1; sleep 7; PID=$("$ADB" -s "$D" shell pidof com.possi.tvbox | tr -d '\r\n '); fi
if [ -z "$PID" ]; then echo "ERR: app not running"; exit 1; fi
"$ADB" -s "$D" forward --remove-all >/dev/null 2>&1
"$ADB" -s "$D" forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
# 宿主本地起的静态服务（8123 web/、8124 测试视频）映射进设备，供 WebView / 播放器取用
"$ADB" -s "$D" reverse tcp:8123 tcp:8123 >/dev/null 2>&1
"$ADB" -s "$D" reverse tcp:8124 tcp:8124 >/dev/null 2>&1
TGT=$("$NODE" -e "fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{const p=a.find(t=>t.type==='page');console.log(p?p.id:'')}).catch(()=>console.log(''))")
if [ -z "$TGT" ]; then echo "ERR: no devtools target"; exit 1; fi

shot() {
  "$NODE" tools/cdp-shot.mjs "shots/$1.png" "$TGT" 9333 | tail -1
  "$PY" -c "
from PIL import Image
im=Image.open('shots/$1.png').convert('RGB')
w,h=im.size
im.resize((1280,int(h*1280.0/w)),Image.LANCZOS).save('shots/${1}_s.png')
print('ok',w,h)"
}

case "$1" in
  js)   "$NODE" tools/cdp-run.mjs "$2" "$TGT" 9333 ;;
  shot) shot "$2" ;;
  open) "$NODE" tools/cdp-run.mjs "$2" "$TGT" 9333; sleep 1.2; shot "$3" ;;
  *) echo "usage: pw.sh {js|shot|open} ..." ;;
esac
