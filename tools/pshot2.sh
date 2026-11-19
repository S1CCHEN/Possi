#!/bin/bash
# 播放页截图（带诊断版）
# 用法: bash tools/pshot2.sh <name> <panel> <focus> <wait> [keys...]
#   panel: -1 只浮层 / 0 不用 / P 值（1 选集 12 更多 ...）
#   keys : 依次发送的 keycode（如 4 返回、22 右、20 下、23 确认）
export ANDROID_ADB_SERVER_PORT=5038
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
D="${PSHOT_D:-127.0.0.1:16384}"   # 模拟器重启后端口可能变（如 7555），用 PSHOT_D 覆盖
NAME="$1"; PANEL="${2:--1}"; FOCUS="${3:-5}"; WAIT="${4:-8}"; shift 4 2>/dev/null; KEYS="$@"

"$ADB" connect "$D" >/dev/null 2>&1
"$ADB" -s "$D" shell "run-as com.possi.tvbox sh -c 'echo 1 > files/snap.on; rm -f files/snap.png'" >/dev/null 2>&1
"$ADB" -s "$D" shell "am force-stop com.possi.tvbox" >/dev/null 2>&1
sleep 1
"$ADB" -s "$D" shell "am start -n com.possi.tvbox/.MainActivity" >/dev/null 2>&1
sleep 12
PID=$("$ADB" -s "$D" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
[ -z "$PID" ] && { echo "ERR app dead"; exit 1; }
"$ADB" -s "$D" forward --remove-all >/dev/null 2>&1
"$ADB" -s "$D" forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
TGT=""
# MuMu 自带的 adb server 会隔三差五把我们的 5038 daemon 顶掉（forward 随之失效），
# 所以这里重连 + 重新转发 + 重取目标，最多试 5 次
for i in 1 2 3 4 5; do
  "$ADB" connect "$D" >/dev/null 2>&1
  PID=$("$ADB" -s "$D" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
  [ -z "$PID" ] && { sleep 1; continue; }
  "$ADB" -s "$D" forward --remove-all >/dev/null 2>&1
  "$ADB" -s "$D" forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
  TGT=$("$NODE" -e "fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{const p=a.find(t=>t.type==='page');console.log(p?p.id:'')}).catch(()=>console.log(''))")
  [ -n "$TGT" ] && break
  sleep 1.5
done
[ -z "$TGT" ] && { echo "ERR no target"; exit 1; }

cat > .tmp/_play3.js <<EOF
(function(){
  if (!window.PossiNative || typeof window.PossiNative.play2 !== 'function') return 'ERR no bridge';
  var extra = {
    desc: '一只孤独的龙与一位少女的约定。多年后少女踏上寻找巨龙的旅途，风雪、荒原与废墟之间，她终于明白有些告别注定要独自走完。',
    siteName: '测试站',
    eps: ['第1集','第2集','第3集','第4集','第5集','第6集','第7集','第8集','第9集','第10集','第11集','第12集'],
    epIndex: 2, dbgPanel: $PANEL, dbgFocus: $FOCUS, dbgInfo: ${INFO:-false}
  };
  window.PossiNative.play2('https://test-videos.co.uk/vids/bigbuckbunny/mp4/h264/720/Big_Buck_Bunny_720_10s_1MB.mp4#r'+Date.now(), '海洋奇缘 · 测试片', '', JSON.stringify(extra));
  return 'play2 sent';
})()
EOF
echo -n "js: "; "$NODE" tools/cdp-run.mjs .tmp/_play3.js "$TGT" 9333 | tail -1
sleep "$WAIT"
TOP=$("$ADB" -s "$D" shell 'dumpsys activity activities | grep topResumedActivity | head -1' 2>/dev/null | tr -d '\r')
echo "top: $TOP"
for k in $KEYS; do "$ADB" -s "$D" shell "input keyevent $k" >/dev/null 2>&1; sleep 0.45; done
[ -n "$KEYS" ] && sleep 0.5
# 先让播放器把当前帧复制一份再取：snap.png 每 1.2 秒被重写一次，直接 cat 会拿到半张图
"$ADB" -s "$D" shell "run-as com.possi.tvbox sh -c 'cp files/snap.png files/snap_c.png'" >/dev/null 2>&1
"$ADB" -s "$D" exec-out run-as com.possi.tvbox cat files/snap_c.png > "shots/$NAME.png" 2>/dev/null
SZ=$(stat -c %s "shots/$NAME.png" 2>/dev/null || echo 0)
echo "snap: $SZ bytes"
[ "$SZ" -lt 5000 ] && exit 1
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB')
w,h=im.size
im.resize((1280,int(h*1280.0/w)),Image.LANCZOS).save('shots/${NAME}_s.png')
print('ok',w,h)"
