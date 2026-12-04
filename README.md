# 央视直播TV (CCTV-TV)

面向 Android TV / 电视盒子（Android 5.0+ / API 21+）设计的央视频直播应用，自动获取央视频官方 **CCTV** 与 **全国卫视** 免费频道列表，开机直达全屏直播，专为电视遥控器操作打造。

## 核心特性

- **实时提取免费频道列表**：直接从 `https://www.yangshipin.cn/tv/home` 页面右侧的 **CCTV** 与 **卫视** 分组动态获取频道列表、官方台标与当前节目名，自动过滤所有 `VIP` 与 `限免` 频道。
- **启动无网页闪现，自动全屏播放 CCTV13**：启动及切台阶段由纯黑原生遮罩全程覆盖，彻底隐藏央视频网页界面，待真实直播视频出帧且画质就绪后平滑切换至全屏画面。
- **默认流畅画质 + 菜单键自由切换**：首次启动默认选用 **高清 540P**（兼顾电视盒子流畅度），按遥控器 **菜单键** 可在 **蓝光 1080P / 超清 720P / 高清 540P** 等可用画质间实时切换并自动记忆。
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

前往本仓库 [Releases](https://github.com/choumine/CCTV-TV/releases) 页面下载最新 APK，通过 U 盘或 ADB 安装到电视 / 电视盒子：

```bash
adb install -r CCTV-TV-v1.0.0.apk
```

## 本地编译

需要 **JDK 17** 与 **Android SDK（API 35）**：

```powershell
# 运行单元测试并构建 Release APK
.\gradlew.bat testDebugUnitTest assembleRelease

# 构建 Debug APK
.\gradlew.bat assembleDebug
```

- Release 产物路径：`app/build/outputs/apk/release/app-release.apk`
- Debug 产物路径：`app/build/outputs/apk/debug/app-debug.apk`
- 如需自定义签名，可配置环境变量 `KEYSTORE_PATH`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；未配置时自动回退至 Debug 签名以便直接安装测试。

## 工程结构

```text
app/src/main/java/com/cctv/tv/
├── MainActivity.kt                        # 主界面、遥控器按键分发、频道抽屉、画质弹窗与 OSD
├── data/YangshipinChannelParser.kt        # 央视频频道与画质列表解析、VIP/限免过滤
├── model/TvChannel.kt                     # 频道与画质数据模型
├── player/LivePlayerWebViewController.kt  # WebView 全屏播放控制、画质桥接与网页隐藏
└── ui/
    ├── ChannelListAdapter.kt              # 左侧频道列表适配器
    ├── ChannelNavigator.kt                # 循环切台与数字换台索引计算
    └── QualityListAdapter.kt              # 右侧画质选择列表适配器
```
