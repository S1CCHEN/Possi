#!/bin/bash
# 同步 web/ 到 android assets 并编译 debug APK
# 路径按脚本位置推算：整个工程目录随时可能被改名/搬家（之前写死过一次，搬完就编不了）
set -e
set -o pipefail   # 关键：gradle 的输出接了 pipe，没有这句它的失败会被 tail 吞掉，
                  # 结果 BUILD_DONE 照打、APK 还是旧的 —— 白折腾半小时
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PY="C:/Users/siche/.workbuddy-ai/binaries/python/versions/3.13.12/python.exe"
cd "$ROOT"

"$PY" - "$ROOT" <<'EOF'
import shutil, sys, os
root = sys.argv[1]
src = os.path.join(root, "web")
dst = os.path.join(root, "android", "app", "src", "main", "assets", "web")
shutil.copytree(src, dst, dirs_exist_ok=True)
print("assets synced ->", dst)
EOF

export JAVA_HOME="C:/Users/siche/AppData/Local/PossiBuild/jdk17"
cd "$ROOT/android"
"C:/Users/siche/AppData/Local/PossiBuild/gradle-8.13/bin/gradle.bat" assembleDebug --offline -q 2>&1 | tail -25
APK="$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || { echo "BUILD_FAILED: no apk"; exit 1; }
echo "BUILD_DONE $(date -r "$APK" '+%H:%M:%S') $(stat -c %s "$APK") bytes"
