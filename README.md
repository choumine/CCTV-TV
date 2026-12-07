# 央视直播TV (CCTV-TV)

面向 Android TV / 电视盒子（Android 5.0+ / API 21+）设计的央视频直播应用，自动获取央视频官方 **CCTV** 与 **全国卫视** 免费频道列表，开机直达全屏直播，专为电视遥控器操作打造。

## 双版本说明（如何选择安装包）

为了同时兼顾 **Android 5–7 老电视兼容性** 与 **新款电视的轻量流畅体验**，本项目提供两个构建版本（Flavor）：

| 版本 | 内置内核 | 安装包体积 | 适用设备 |
| --- | --- | --- | --- |
| **`lite` 轻量版**（推荐优先尝试） | 系统 `WebView` | 约 **3.6 MB** | Android 7+ 或系统 WebView ≥ Chromium 80 的电视 / 盒子，最省内存、启动最快 |
| **`compat` 兼容版（`armeabi-v7a`）** | 内置 **Mozilla GeckoView 143** | 约 **85–95 MB** | **Android 5.0 / 5.1 / 6 / 7 老电视与低版本盒子**（摆脱老旧系统 WebView 无法加载 WASM/MSE 的问题；兼容全部 32 位与绝大多数 64 位 ARM 电视） |
| **`compat` 兼容版（`arm64-v8a`）** | 内置 **Mozilla GeckoView 143** | 约 **90–100 MB** | 64 位 ARM 电视 / 盒子（若系统 WebView 过旧导致轻量版无法播放时使用） |

> 两个版本使用相同包名（`com.cctv.tv`），共用同一套画质记忆与频道体验，可按需覆盖安装切换。
> 注：`compat` 兼容版内置多进程 GeckoView 内核，建议 **1 GB 及以上内存** 设备使用；若为 **512 MB 超低内存 Android 5 老电视**，建议升级系统 WebView 后安装 `lite` 轻量版。

## 核心特性

- **实时提取免费频道列表**：直接从 `https://www.yangshipin.cn/tv/home` 页面右侧的 **CCTV** 与 **卫视** 分组动态获取频道列表、官方台标与当前节目名，自动过滤所有 `VIP` 与 `限免` 频道。
- **启动无网页闪现，自动全屏播放 CCTV13**：启动及切台阶段由纯黑原生遮罩全程覆盖，彻底隐藏央视频网页界面，待真实直播视频出帧且画质就绪后平滑切换至全屏画面。
- **默认流畅画质 + 菜单键自由切换**：首次启动默认选用 **高清 540P**（兼顾电视盒子流畅度），按遥控器 **菜单键** 可在 **蓝光 1080P / 超清 720P / 高清 540P** 等可用画质间实时切换并自动记忆。
- **低内存电视 HLS 播放优化**：针对电视端自动调整央视频 HLS 缓冲策略与后向缓存上限、切清晰度/切台前主动释放旧解码器避免低内存 GPU OOM、屏蔽网页端高频动画与播放态多余 DOM 扫描，显著降低 CPU 与内存占用。
- **全遥控器 D-Pad 适配**：支持上下切台、分类抽屉选台、数字直达换台与全屏 OSD 节目信息条。

## 遥控器按键说明

| 遥控器按键 | 全屏播放态 | 频道列表 / 画质菜单内 |
| --- | --- | --- |
| **▲ / ▼**（或频道 +/-） | 循环切换上一个 / 下一个频道 | 上下移动高亮选项（循环滚动） |
| **确认键 (OK / Enter)** | 打开左侧频道列表（自动定位到当前频道） | 确认切换到选中的频道或画质 |
| **菜单键 (Menu / Settings)** | 打开右侧 **画质选择** 浮窗 | 关闭画质浮窗 |
| **◄ / ►** | 显示底部 OSD（频道号、台标、画质与当前节目） | 频道列表内切换 **CCTV / 卫视** 分类；画质菜单内关闭浮窗 |
| **数字键 0–9** | 输入频道编号直达换台 | — |
| **返回键 (Back)** | 连续按两次退出应用 | 关闭当前弹窗 |

## 下载与安装

前往本仓库 [Releases](https://github.com/choumine/CCTV-TV/releases) 页面，按设备选择对应的 APK，通过 U 盘或 ADB 安装到电视 / 电视盒子：

```bash
# 轻量版（Android 7+ 推荐）
adb install -r CCTV-TV-v1.1.1-lite.apk

# 兼容版（Android 5 / 6 / 7 老电视推荐）
adb install -r CCTV-TV-v1.1.1-compat-armeabi-v7a.apk
```

## 本地编译

需要 **JDK 17** 与 **Android SDK（API 35）**：

```powershell
# 运行单元测试并构建轻量版 Release APK
.\gradlew.bat testLiteDebugUnitTest assembleLiteRelease

# 构建兼容版 Release APK（默认 armeabi-v7a，面向 Android 5+ 老电视）
.\gradlew.bat assembleCompatRelease

# 指定其他 ABI 构建兼容版（可选 armeabi-v7a / arm64-v8a / x86_64）
.\gradlew.bat assembleCompatRelease -PcompatAbi=arm64-v8a
```

- 轻量版产物路径：`app/build/outputs/apk/lite/release/app-lite-release.apk`
- 兼容版产物路径：`app/build/outputs/apk/compat/release/app-compat-release.apk`
- 如需自定义签名，可配置环境变量 `KEYSTORE_PATH`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；未配置时自动回退至 Debug 签名以便直接安装测试。

## 工程结构

```text
app/src/
├── main/java/com/cctv/tv/
│   ├── MainActivity.kt                        # 主界面、遥控器按键分发、频道抽屉、画质弹窗与 OSD
│   ├── data/YangshipinChannelParser.kt        # 央视频频道与画质列表解析、VIP/限免过滤
│   ├── model/TvChannel.kt                     # 频道与画质数据模型
│   ├── player/
│   │   ├── LivePlayerController.kt            # 双内核通用播放器接口与播放状态
│   │   └── YangshipinBridgeScripts.kt         # 共享全屏隐藏 CSS、频道/画质控制与播放桥接脚本
│   └── ui/
│       ├── ChannelListAdapter.kt              # 左侧频道列表适配器
│       ├── ChannelNavigator.kt                # 循环切台与数字换台索引计算
│       └── QualityListAdapter.kt              # 右侧画质选择列表适配器
├── lite/java/com/cctv/tv/player/
│   ├── PlatformPlayerFactory.kt               # lite 工厂（系统 WebView）
│   └── WebViewLivePlayerController.kt         # 系统 WebView 播放器实现
└── compat/
    ├── assets/ysp_bridge/                     # GeckoView 内置 WebExtension（document_start 隐藏 + NativeMessaging）
    └── java/com/cctv/tv/player/
        ├── PlatformPlayerFactory.kt           # compat 工厂（Mozilla GeckoView 143）
        └── GeckoLivePlayerController.kt       # GeckoView 143 播放器实现（TextureView 渲染）
```
