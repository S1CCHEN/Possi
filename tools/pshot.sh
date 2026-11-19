#!/bin/bash
# 播放页截图：重启应用 → 起播放器（可带 dbgPanel / dbgFocus / INFO=1）→ 等它把浮层
# 画进 files/snap.png → 拉回来。
# 必须 force-stop：PlayerActivity 是 singleTop，实例活着时再开片只走 onNewIntent，
# 而 debugSnap 只在 onCreate 读一次，snap.png 会一直停在上一次的旧图。
# 用法: bash tools/pshot.sh <name> [panel] [focus] [waitSec]
export ANDROID_ADB_SERVER_PORT=5038
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
D="127.0.0.1:16384"
NAME="${1:-pl}"
PANEL="${2:--1}"
FOCUS="${3:-5}"
WAIT="${4:-8}"

"$ADB" connect "$D" >/dev/null 2>&1
"$ADB" -s "$D" shell "run-as com.possi.tvbox sh -c 'echo 1 > files/snap.on'" >/dev/null 2>&1
"$ADB" -s "$D" shell "am force-stop com.possi.tvbox" >/dev/null 2>&1
sleep 1
"$ADB" -s "$D" shell "am start -n com.possi.tvbox/.MainActivity" >/dev/null 2>&1
sleep 13
PID=$("$ADB" -s "$D" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
if [ -z "$PID" ]; then echo "ERR: app not running"; exit 1; fi
"$ADB" -s "$D" forward --remove-all >/dev/null 2>&1
"$ADB" -s "$D" forward tcp:9333 localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
TGT=$("$NODE" -e "fetch('http://127.0.0.1:9333/json').then(r=>r.json()).then(a=>{const p=a.find(t=>t.type==='page');console.log(p?p.id:'')}).catch(()=>console.log(''))")
if [ -z "$TGT" ]; then echo "ERR: no devtools target"; exit 1; fi

cat > .tmp/_play2.js <<EOF
(function(){
  var extra = {
    poster: '',
    desc: '一只孤独的龙与一位少女的约定。多年后少女踏上寻找巨龙的旅途，风雪、荒原与废墟之间，她终于明白有些告别注定要独自走完。',
    siteName: '测试站',
    eps: ['第1集','第2集','第3集','第4集','第5集','第6集','第7集','第8集','第9集','第10集','第11集','第12集'],
    epIndex: 2,
    dbgPanel: $PANEL,
    dbgFocus: $FOCUS,
    dbgInfo: ${INFO:-false}
  };
  var tries = 0;
  function fire(){
    tries++;
    if (window.PossiNative && typeof window.PossiNative.play2 === 'function') {
      window.PossiNative.play2('https://vjs.zencdn.net/v/oceans.mp4', '海洋奇缘 · 测试片', '', JSON.stringify(extra));
      return 'play2 sent';
    }
    if (tries < 6) { try { window.PossiNative.play2; } catch(e){} }
  }
  var r = fire();
  return r || ('ERR no bridge, PossiNative=' + typeof window.PossiNative);
})()
EOF

"$NODE" tools/cdp-run.mjs .tmp/_play2.js "$TGT" 9333 | tail -1
sleep "$WAIT"
"$ADB" -s "$D" exec-out run-as com.possi.tvbox cat files/snap.png > "shots/$NAME.png" 2>/dev/null
SZ=$(stat -c %s "shots/$NAME.png" 2>/dev/null || echo 0)
if [ "$SZ" -lt 5000 ]; then echo "ERR: snap too small ($SZ)"; exit 1; fi
"$PY" -c "
from PIL import Image
im=Image.open('shots/$NAME.png').convert('RGB')
w,h=im.size
im.resize((1280,int(h*1280.0/w)),Image.LANCZOS).save('shots/${NAME}_s.png')
print('ok',w,h)"
