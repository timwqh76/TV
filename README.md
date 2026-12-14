# 直播（Android 版）

原生播放器（Media3 / ExoPlayer）播放直播，不受网页的跨域限制。

## 功能
- 内置 6 个 CGTN 官方直播流；可一键导入「IPTV-API」「直播中国」订阅，或粘贴 / 输入任意 M3U 列表
- 同名频道自动合并多个源；播放失败或 15 秒没出画面，自动切换备用源；也可点“换源”手动切
- 测活：真实读取播放列表和第一个分片，确认是视频数据；测完自动隐藏失效频道
- 搜索、分组、收藏、最近观看；启动自动继续上次频道；全屏时点画面出现换台按钮；播放时保持亮屏

## 怎么得到 APK（三选一）

### A. Android Studio（最简单）
1. 安装 Android Studio（自带 JDK 和 SDK）。
2. File → Open，选择本文件夹，等待同步完成（第一次需要联网下载 Gradle 和依赖）。
3. 菜单 Build → Build APK(s)。完成后点提示里的 locate，或在
   `app/build/outputs/apk/debug/app-debug.apk` 找到文件。
4. 想直接装到手机：手机开启 USB 调试，连电脑，点绿色 Run 按钮。

### B. 命令行
需要 JDK 17 和 Android SDK（platform 34、build-tools），并设置好 `ANDROID_HOME`：
```
./gradlew assembleDebug        （Windows 用 gradlew.bat assembleDebug）
```

### C. 用 GitHub 自动编译（电脑上什么都不用装）
1. 把本文件夹的全部内容上传到你自己的 GitHub 仓库（私有仓库也可以）。
2. 打开仓库的 Actions → Build APK → Run workflow。
3. 跑完后在该次运行的 Artifacts 里下载 LiveTV-debug-apk。

## 安装
把 `app-debug.apk` 发到安卓手机或平板，按提示允许“安装未知应用”。
这是 debug 签名的安装包，自己用没问题，不能上架应用商店。

## 使用
1. 打开 App，点“导入”，选“IPTV-API”（或“直播中国”）。
2. 导入后点“测活”，等待完成，失效频道会被自动隐藏。
3. 点频道播放。画面上方“源 2/5”表示正在用第 2 个备用源。
4. 点“全屏”或把手机横过来即可全屏；全屏时点一下画面，出现上一台、下一台、换源按钮。

## 说明
- 订阅源是第三方维护的公开列表，来源和合法性无法核实，请自行判断；地区版权限制不会被绕过。
- 如果编译报错，把完整的错误文字发给我，我来改。
