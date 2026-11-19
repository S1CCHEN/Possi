#!/bin/bash
# 稳定版：反复 connect + pidof，成功后 forward 并跑 node
# 用法: bash tools/rcdp.sh <node脚本> <参数...>
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
NODE="C:/Users/siche/.workbuddy-ai/binaries/node/versions/22.22.2-6/node.exe"
DEV="${POSSI_DEV:-192.168.1.34:5555}"
PORT="${POSSI_PORT:-9455}"
export ANDROID_ADB_SERVER_PORT=5038
"$ADB" start-server >/dev/null 2>&1
PID=""
for i in 1 2 3 4 5 6; do
  "$ADB" connect "$DEV" >/dev/null 2>&1
  PID=$("$ADB" -s "$DEV" shell pidof com.possi.tvbox 2>/dev/null | tr -d '\r\n ')
  if [ -n "$PID" ]; then break; fi
  echo "retry $i (no pid)" >&2
done
echo "pid=$PID"
if [ -z "$PID" ]; then echo "ERR: no pid (device asleep?)"; exit 1; fi
"$ADB" -s "$DEV" forward --remove tcp:$PORT >/dev/null 2>&1
"$ADB" -s "$DEV" forward tcp:$PORT localabstract:webview_devtools_remote_$PID >/dev/null 2>&1
echo "forward=ok pid=$PID"
"$NODE" "$@"
