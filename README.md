# Possi · 无限可能

自建 UI 的 TVBox 套壳播放器：Web UI（纯 HTML/CSS/JS，无构建）+ Android WebView 壳 + **Media3 / IJK 双播放内核**。
支持 TVBox 源仓库（含自带直播仓库）、饭太硬导航页候选提取、WebDAV 云盘 / 音乐（飞牛 NAS）、竖版海报比例自适应、三档可调特效。

> **本目录是最终版主目录。** 桌面上另有 `Possi_V1.3_备份_20261029_0445`（旧分支，已废弃，勿再改）和 `possi_jitest`（更旧的副本，勿用）。所有并行窗口的改动最终都落在**本目录**，改完直接看这里即可。

---

## 0. 一分钟上手（给接手者）

1. **改前端**：直接改 `web/` 下的 `index.html` / `css/*.css` / `js/*.js`。
2. **同步 + 构建**（ARM 版，含 IJK 内核 so，装真机/投影仪）：
   ```bash
   bash tools/build.sh
   ```
   产物 `android/app/build/outputs/apk/debug/app-debug.apk`（约 26 MB，含 6 个 `.so`）。
3. **构建纯 Java 版**（给 MuMu/x86_64 模拟器，因为它装不上 armeabi-v7a 的 so）：
   ```bash
   mv android/app/src/main/jniLibs /tmp/_jniLibs_bak
   bash tools/build.sh        # 得到纯 Java 包（约 26 MB 压缩，0 个 so）
   mv /tmp/_jniLibs_bak android/app/src/main/jniLibs
   bash tools/build.sh        # 恢复 ARM 包，app-debug.apk 回到含 so 状态
   ```
   ⚠️ 第 4 步必须做，否则下次构建的 `app-debug.apk` 是无 so 的纯 Java 版，装真机会黑屏。

---

## 1. 目录结构

```
Possi_V1.3_备份_20261028_1856/
├─ web/                               # 前端 UI（1920×1080 基准，rem 等比缩放，font-size:0.8333vw）
│  ├─ index.html                      # 入口 + possiStageFit 舞台等比缩放脚本
│  ├─ css/
│  │  ├─ base.css                     # 设计变量、顶部胶囊导航、通用按钮
│  │  ├─ screens.css                  # 首页 Hero / 海报行 / 放映厅 / 云盘 / 音乐 / 播放器
│  │  ├─ overlays.css                 # 搜索、设置、源仓库、软键盘、输入弹层
│  │  ├─ fx.css                       # ★ 特效三档 + 完整特效全站玻璃（2.7~2.9 段）
│  │  ├─ theme.css                    # 深浅主题 + 文字清晰开关（第 14 节）
│  │  ├─ boot.css / gap-compat.css    # 开屏 / 兼容兜底
│  │  └─ img/                         # 品牌素材 + 离线海报
│  └─ js/
│     ├─ data.js                      # 离线演示片库
│     ├─ focus.js                     # 遥控焦点引擎（空间导航 + 缩放 + 自动滚动 + 共享焦点环）
│     ├─ api.js                       # 设置持久化 + 苹果CMS / TVBox 配置 / WebDAV
│     ├─ app.js                       # 页面渲染、路由、按键、开屏、搜索、源仓库、云盘、播放、取色
│     ├─ music.js                     # 音乐页（歌词 / 唱臂 / 律动）
│     └─ lx-*.js / compat.js 等       # 老司机源解析 / 兼容层
├─ android/                           # Android 工程（Java，AGP 8.13.2 / Gradle 8.13 / JDK 17）
│  └─ app/src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/possi/tvbox/
│     │  ├─ MainActivity.java         # WebView 壳 + @JavascriptInterface 桥（异步）
│     │  ├─ PlayerActivity.java       # Media3 ExoPlayer 播放器 + 弹窗面板（深玻璃皮）
│     │  ├─ PossiPlayer.java          # 双内核统一入口（EXO / IJK 分流）
│     │  ├─ ExoPlayerCore.java / IjkPlayerCore.java   # 两个内核实现
│     │  ├─ CodecProbe.java           # 输出 files/codec_caps.txt 解码能力探测
│     │  ├─ Net.java                  # 原生 HTTP / WebDAV(PROPFIND) / 自签证书兜底
│     │  └─ Danmaku*.java / Lx*.java / SubSearch.java 等
│     ├─ jniLibs/armeabi-v7a/         # ★ IJK 内核 so（6 个，见「IJK 三约束」）
│     ├─ res/                         # 主题、图标（白底/黑底自适应 + TV banner 两套）
│     └─ assets/web/                  # ← tools/build.sh 从 web/ 同步进来
├─ tools/                             # 构建 + 调试脚本（大量 _*.js 为 CDP 探测脚本，可忽略）
│  ├─ build.sh                        # ★ 同步 web→assets + gradle assembleDebug（离线）
│  ├─ build.ps1 / sync-web.ps1        # 同功能 PowerShell 版
│  ├─ cdp-*.mjs / possi-cdp.sh / possi-shot.sh   # WebView CDP 调试/截图（绕过 MuMu 副屏）
│  ├─ mumu-shot.ps1 / mumu-win-shot.ps1           # MuMu 截图
│  └─ mock-source-server.ps1 / mock-data/        # 本地模拟源仓库
├─ refs/                              # 参考图
├─ apk/                               # 归档的 APK（含 final-arm / final-emu 双包）
├─ 版本说明.txt                       # ★ 三十八节完整变更史 + 关键踩坑结论
├─ shots/                             # 自检截图（可删除）
├─ .gitignore
└─ README.md
```

---

## 2. 环境与构建

已在本机安装并验证（`C:\Users\siche\AppData\Local\PossiBuild`）：

| 组件 | 版本 |
| --- | --- |
| JDK | 17（`JAVA_HOME` 已在 build.sh 里写死） |
| Android SDK Platform | 34（另装 36 供 Media3 AAR 的 `minCompileSdk`） |
| Build-Tools | 36.0.0 |
| Gradle | 8.13 |
| AGP | 8.13.2 |
| Media3 ExoPlayer | 1.11.1（`media3-exoplayer` / `-hls` / `-dash` / `-ui`） |

构建脚本 `tools/build.sh` 会：① 用 python 把 `web/` 全量 copytree 到 `assets/web/`；② `gradle assembleDebug --offline -q`。
构建依赖本机已装好的 `PossiBuild` 环境（JDK17 + gradle-8.13 + Android SDK）。换机器时改 `android/local.properties` 的 `sdk.dir` 即可。

产物（debug）：`android/app/build/outputs/apk/debug/app-debug.apk`。
- **ARM 版**（含 so）：约 26 MB 压缩 / 32 MB 解压，6 个 `.so`，装真机/投影仪。
- **纯 Java 版**（0 so）：约 26 MB 压缩 / 22 MB 解压，装 x86_64 模拟器。

---

## 3. 特效三档（设置 → 界面特效 / 性能优化 / 图形兼容 / 启动页）

设置里四组三档，关键在「界面特效」的 `body[data-fx]`（`high` 完整特效 / `auto` 自动 / `low` 兼容模式）：

- **完整特效**（`data-fx="high"`）：全站玻璃（音乐页透视首页背景、设置页半透明、顶栏液态玻璃、浮层色晕 + 厚玻璃）。
- **兼容模式**（`data-fx="low"`）：按「这一帧是否重绘像素」分级，只保留免费的 opacity / 已提层 transform / 焦点反馈，**明确排除 box-shadow 过渡**；共享焦点环（一个框在卡片间滑过去）。
- **自动**：中间档。

**关键结论（务必先读，否则白做）：**
- 性能判据不是「是不是特效」，而是**这一帧要不要重画像素**。免费 = opacity、已提层元素的 transform；昂贵 = 全屏 filter/backdrop-filter、大半径 box-shadow 过渡、大面积渐变。
- **反直觉**：瞬移不比短动画省（瞬移把新区域压一帧画完）。`scroll-behavior:smooth`（Chrome 61+）会劫持 `scrollLeft=` 赋值，与 rAF 缓动抢方向盘。亚像素 scrollTop 导致整屏重栅格化，必须 `Math.round`。
- **投影仪 Chrome 62 的 `backdrop-filter` 根本不生效**（computed 里没这个属性）。所以「玻璃感」不能靠模糊，要用「半透底 + 内顶高光 + 描边」三层画，模糊只当增强。凡指望 backdrop-filter 的效果，先在真机看一眼 computed。
- 完整特效的取色晕：`app.js` 的 `wallColors`（32×18 采样 + 5bit 分桶 + HSL 归一）取 3 主色，`setTints` 写成 `--tint-1/2/3` 挂在 `:root`，玻璃层直接铺进 background-image。

---

## 4. 播放器（双内核）

- **Media3 ExoPlayer 1.11.1**：默认内核，HLS/DASH 自动识别，硬解优先 + 软解回退。
- **IJK（ijkplayer）**：只在 Media3 解不了的场景分流（见下）。`PossiPlayer.java` 做分流。
- 自定义遥控 UI（程序绘制，不依赖 Leanback）：浮层收起 OK 暂停/±10s；展开后上下切「进度条/按钮行」、左右移焦点；面板内上下选行左右调档；菜单键/INFO 键直开设置。
- 弹窗面板（更多/弹幕/设置）是**深玻璃皮**：近黑半透 + 1dp 白描边 + 焦点行反色实心白胶囊（`PlayerActivity.java` 的 `C_GLASS_*` 令牌 + `glassBg()`）。

### IJK 三条硬约束（缺一即黑屏/崩溃，踩坑记录）

1. **so 必须用影视仓那套 10.2MB `libijkffmpeg`**（`jniLibs/armeabi-v7a/` 里已是这套）。Maven `blankyn` 的 4.8MB 精简版在极米上 `prepareAsync` 后 native 崩溃。
2. **画面必须走独立 SurfaceView**（media3 PlayerView 的 TextureView 下能解出帧但全黑）。
3. **不要设 `probesize` / `analyzemaxduration` / `max-buffer-size`**（会导致 prepare 永不返回）。

### 解码能力（极米真机实测，2026-10-29）

- `OMX.MS.AVC.Decoder` 尺寸上限 **4096×2160**、blocks/s ≤ 1,036,800 → **4K@30 能硬解**，但 profile/level 只登记到 **AVC Level 5.1**。
- `OMX.MS.HEVC.Decoder` 支持 4096×2176 / 60fps。
- 「夸父原」线 = H.265 4K：EXO 能解但**画面花屏**，**IJK + SurfaceView 完全正常**。
- 「夸父智」线 = H.264 `avc1.640034`（High Level 5.2）4K：EXO 报 `NO_EXCEEDS_CAPABILITIES`（level 超档，不是尺寸/帧率不够）。
- 排查工具：`CodecProbe.java` 输出 `files/codec_caps.txt`（`adb shell run-as com.possi.tvbox` 可读）。

---

## 5. 目标设备与显示（极米 XGIMI 投影仪）

| 项 | 值 |
| --- | --- |
| 系统 / WebView | Android 8.0 / Chrome 62（**无 backdrop-filter**） |
| GPU / 内存 | Mali-G51 / 1.7GB RAM |
| 物理分辨率 | 1920×1080（`wm size` 实测） |
| WebView 视口 | 1280×720，`devicePixelRatio` 1.5（→ 栅格 1920×1080，与物理屏 **1:1，无重采样**） |
| rem 基准 | `font-size: 0.8333vw`（按视口 1280 宽算） |

**字体清晰度结论（勿再纠结）：**
- 投影仪上字「糊」来自：抖动 1080p 硬件（0.33″ DMD）+ 小字号 + 半透明白字 + 首页小字的 `text-shadow` 光晕。**不是重采样**。
- 字重实验：`font-weight` 400 最糊（细笔画抗锯齿），**700/800/900 都锐利，800/900 不比 700 糊**——别为了「清晰」去降字重。
- 软件侧已做「设置 → 外观 → 文字清晰」开关（`body.crisp-text`）：去首页小字 text-shadow + 半透明白提实。

---

## 6. 源仓库（片源）

- 饭太硬这种「导航页」：原生层 TVBox UA 请求 → 返回 HTML 时从 `href` / `data-clipboard-text` / `data-url` 提取候选配置（json/txt/m3u/`api.php`/`/tv`），弹「源仓库」候选列表一键切换。
- TVBox 配置 `sites`：`type 0/1`（CMS/苹果CMS）标「可用」，`type 3`（spider/Jar）标「需内核」（WebView 壳跑不了 Java spider）。
- `lives`：m3u / txt 直播源，解析 `#EXTINF` 名称 + URL。
- 首页：`?ac=videolist&limit=24&page=1` 渲染海报行，点卡片进 `?ac=detail&ids=` 选集播放。

---

## 7. 海报比例自适应

首页保持竖版海报，高度由源真实海报决定：每张卡读 `naturalHeight/naturalWidth`，取中位数写 `--poster-pad`（钳制 56%~200%）。竖版 2:3 ≈ 150%，横版 16:9 ≈ 56%。`?qa=1` 角标能看到 `POSTER` 值。

---

## 8. 云盘 / 音乐（WebDAV，飞牛 NAS）

- WebDAV：`Net.java` 用原始 socket 手写 HTTP 发 `PROPFIND`（`HttpURLConnection` 不支持 PROPFIND），解析 `<d:multistatus>`；自签证书 trust-all 兜底。
- 音乐页走 WebDAV 音乐目录（默认 `/音乐`），列音频文件交 Media3 播放；另有酷我等在线音源（`app.js` / `music.js`）。

---

## 9. 调试参数

Web 侧（`file:///android_asset/web/index.html?...`）：`?nosplash=1`、`?boot=9000`、`?qa=1`、`?qa=sources|search|drive|music|settings`、`?tvbox=<url>`、`?dav=<url>&davuser=&davpass=`、`?play=<url>`、`?route=hall|drive|music`、`?hero=300`、`?keys=down,right,enter`。

Android 侧：`adb shell am start -n com.possi.tvbox/.MainActivity -e startUrl "'file:///android_asset/web/index.html?nosplash=1'"`（URL 含 `&` 必须用单引号包住）。

---

## 10. 模拟器（MuMu）与真机的差异 / 截图方法

- **MuMu 是 x86_64**，装不上 armeabi-v7a 的 so → 用纯 Java 版（见第 0 节）。
- **MuMu 把应用投到随机副屏**（`mDisplayId` 每次开都变，见过 88/89/90/92/94/95）：
  - `adb screencap -p -d <id>` 一律 `Status: -2` 失败，不带 `-d` 只能抓到 MuMu 桌面。
  - 宿主机 `PrintWindow`/`CopyFromScreen` 被沙箱拦（禁止 `Add-Type`）。
  - **可行路径：WebView 内部用 CDP `Page.captureScreenshot`**（`tools/cdp-shot.mjs`），`adb forward tcp:<port> localabstract:webview_devtools_remote_<pid>` 后连 `http://127.0.0.1:<port>/json` 取 target id。
- **真机（投影仪）截图**：`adb exec-out screencap -p > x.png` 正常。
- **设备 IP 会漂**：投影仪在 `192.168.28.173` 与 `192.168.1.34` 之间漂移，找不到时扫两个网段的 5555。真机连不上时先报告阻塞、别用模拟器凑数（除非用户显式授权）。

---

## 11. 关键踩坑总览（避免重蹈覆辙）

1. 两个目录并行开发时，**核对装到的是哪个包**：装完 `dumpsys package com.possi.tvbox | grep primaryCpuAbi`（`null` = 装到了无 so 的旧包）。
2. 本机 `adb` 在 `C:/Users/siche/AppData/Local/PossiBuild/sdk/platform-tools/adb.exe`；MuMu 自带 adb 会抢 5037 端口，连真机用 `ANDROID_ADB_SERVER_PORT=5038` 隔离。
3. 沙盒里 adb daemon 每次调用间被回收 → connect+install+screencap 必须串在同一条命令里。
4. 投影仪深度休眠时 ping 通但 5555 无响应，远程唤不醒，只能遥控器唤醒。
5. `build.ps1` 的 `Remove-Item` 会被安全删除拦截 → 用 `tools/build.sh`（python copytree）。
6. 跨网段时投影仪 Java 层（HttpURLConnection）连不上开发机内网地址（仅 ICMP 通），WebView 网络栈和公网正常 → mock 资源用 data URL 内嵌或 adb reverse。
7. 投影仪会空闲把 App 切后台（CDP 断连、screencap 拍到桌面）→ 验证压进一条命令一气呵成。

完整踩坑与三十八节变更史见 `版本说明.txt`。

---

## 12. 已知限制 / 下一步

- spider（Jar）站点需另接内核（WebView 壳跑不了 Java spider），现标「需内核」。
- 飞牛音乐无开放 API，用 WebDAV 音乐目录替代。
- 待办：选集切线路 UI 细化、海报懒加载占位。

---

## 13. 应用内更新与发版规范（V2.3.0 起）

- 更新源：公开仓库 `https://github.com/S1CCHEN/Possi` 的 GitHub Releases（匿名可读，无需 token）。
- 入口：**设置 → 关于 → 软件更新 → 检查更新**。也可自动检查：启动 5 秒后静默拉取 `releases/latest`，24 小时内不重复，发现新版本用 toast 提示。
- 流程：GitHub API 取最新 Release → 比较 tag（`vX.Y.Z`）与本机 `versionName` → 按 `GET /__possi/appInfo` 的 `abi` 选资产 → 原生流式下载到 `cacheDir/update/possi-update.apk`（显示进度、可取消）→ FileProvider 交给系统安装器；Android 8+ 首次需在「安装未知应用」里允许一次，`onResume` 会自动续装。
- **发版约定（以后每次更新必须遵守）**：
  1. `android/app/build.gradle` 的 `versionCode` 加 1，`versionName` 改成新版本号（如 `2.4.0`）。
  2. 打 tag `vX.Y.Z`（与 `versionName` 一致），创建 Release 并上传两个资产：
     - `Possi-TV_armv7_VX.Y.Z.apk`（`assembleDebug -PabiV7`）
     - `Possi-Phone_arm64_VX.Y.Z.apk`（`assembleDebug -PabiV8`）
  3. **必须使用同一签名证书**：`possi-sign.jks`（alias `possi`，store/key 密码 `possi-release-2026`），构建脚本会在仓库上一级目录找到它时自动给 debug/release 签名。keystore 已被 `.gitignore` 忽略，绝不入库；请离线备份 `D:\备份\Possi\possi-sign.jks`。
- 2026-12-18 之前的旧包与第一轮优化测试包均为临时签名，与 V2.3.0 签名不同，**首次安装 V2.3.0 需先卸载旧版**；从 V2.3.0 起可直接在应用内覆盖更新。
