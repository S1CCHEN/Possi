#!/bin/bash
# 统一入口：MuMu 自带的 adb server 会和我们的抢 5037，导致每次新 shell 都
# 报 "daemon not running"。这里每次先确认设备在线，不在就 connect 一次。
ADB="C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe"
D="${POSSI_DEV:-127.0.0.1:16384}"
if ! "$ADB" devices 2>/dev/null | grep -q "^$D[[:space:]]*device"; then
  "$ADB" connect "$D" >/dev/null 2>&1
fi
exec "$ADB" -s "$D" "$@"
