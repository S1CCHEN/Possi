# Possi 开发说明（手机版 / TV 版）

> ## ⚠️ 开发铁律：手机版是手机版、TV 版是 TV 版，各是各的，禁止混用
> 1. **仓库分开**：手机版只发 `S1CCHEN/Possi-Phone`；TV 版只发 `S1CCHEN/Possi`。两边互不夹带对方的 Release / 安装包 / tag。
> 2. **版本号分开**：手机版走独立版本线，自 **V0.2.1**（versionCode 18）起只增 V0.2.x；TV 版维持自己的版本线（当前 V2.6.0 / versionCode 15）。改版本只改 `android/app/build.gradle` 对应端字段（`phoneVersionName/phoneVersionCode` 或 `tvVersionName/tvVersionCode`），不得互相同步、不得共用一个版本号，tag 也不共用。
> 3. **更新日志分开**：TV 版只写 `版本说明-TV版.txt`；手机版只写 `版本说明-手机版.txt`。一次改动属于哪端就只进哪端的日志，禁止混写。
> 4. **更新检查分开**：`api.js` 的 `githubLatestRelease(product)` 按端选仓库 `/releases/latest`（phone → `S1CCHEN/Possi-Phone`，tv → `S1CCHEN/Possi`）；`native-engine.js` 的 `update` 必须透传 `args.product`；Release 资产只放本端 APK（手机 `Possi-Phone_arm64_V*.apk`，TV `Possi-TV_armv7_V*.apk`）。
> 5. **构建分开**：手机版用 `-PabiV8`（arm64-v8a，仅 `phone.PhoneActivity` 启用）；TV 版用 `-PabiV7`（armeabi-v7a，仅 `ui.NativeHomeActivity` 启用）。发手机版不得顺手构建/发布 TV 包，反之亦然。
> 6. **发版前核对**：本端 Release 资产里不得出现另一端的 APK；另一端仓库的 `/releases/latest` 不得被本端 Release 抢占。