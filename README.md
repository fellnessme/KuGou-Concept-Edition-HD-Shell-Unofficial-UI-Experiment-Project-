# 酷狗概念版 HD 外壳（非官方 UI 实验项目）

一个基于 Android 自定义 View 与 `MediaSession` 的 **QQ 音乐 HD 风格界面外壳**，内核使用酷狗概念版的播放能力。项目仅包含自研 Java 源码和脱敏构建脚本，**不包含**原版/成品 APK、官方资源、反编译 smali、签名证书、账号 token 或设备标识。

> ⚠️ **非官方项目**：与酷狗音乐、腾讯、QQ 音乐均无任何关联。仅供 Android 自定义 View、悬浮窗、通知媒体控制和界面交互的学习与研究使用。请支持正版音乐服务，不要将修改版用于商业分发或付费绕过。

## 功能概览

- **QQ 音乐 HD 风格界面**：横屏左侧导航 + 主内容区，平板横屏平行视窗（分屏）布局
- **液态玻璃控件**：自定义渐变/描边/圆角/滑块，按钮、播放控制栏、面板统一视觉
- **全屏播放页**：封面、歌词、进度条、上一曲/播放暂停/下一曲、随机/顺序/单曲循环
- **歌词系统**：逐行滚动、居中虚线游标、双击从该处播放、5 秒无操作自动回滚动画、全屏歌词
- **桌面歌词悬浮窗**：`TYPE_APPLICATION_OVERLAY` 悬浮于桌面/其他应用之上；支持拖动、右下角拖动缩放、锁定后完全透明且不可触摸、双击打开颜色/开关/锁定面板
- **账号与内容**：账号信息同步、收藏/我喜欢、歌单、一起听入口、音质档位选择
- **队列与状态**：独立播放队列、队列内移除、随机/顺序/单曲循环
- **系统集成**：`MediaSession`、前台播放服务、通知栏控制、状态栏磁贴/流体云控制区
- **主题**：多套主题色 + 跟随系统，播放页、侧栏、底栏、歌词页同步主题

## 目录结构

```text
.
├─ java/com/kugou/parallel/
│  ├─ QqHdShell.java          # 主界面、播放页、设置页、弹窗、自定义 View
│  ├─ QqHdPlayerService.java  # 前台播放服务、MediaSession、桌面歌词悬浮窗
│  └─ ParallelManager.java    # 主题、歌词解析、工具方法、玻璃/旋转辅助
├─ scripts/
│  ├─ regen_smali.py          # javac -> d8 -> baksmali -> 复制到解码工程
│  ├─ rebuild_apk.py          # apktool 回编译 + 压缩优化 + apksigner 签名
│  └─ optimize_zip.py         # APK 重压缩/对齐
├─ docs/
│  ├─ INTEGRATION.md          # 如何接入你自己的解码工程
│  └─ ARCHITECTURE.md         # 模块说明
├─ LICENSE
├─ .gitignore
└─ README.md
```

## 环境要求

- JDK 8 或更高（需包含 `javac`、`java`）
- Android SDK：
  - `platforms/android-34/android.jar`
  - `build-tools/34.0.0/d8`（或 `d8.bat`）
  - `build-tools/34.0.0/apksigner`（或 `apksigner.bat`）
- Python 3.9+
- [apktool](https://apktool.org/) 2.9+ 的 `apktool.jar`
- 你自己的原始 APK（需自行合法获取并解码，仓库不提供）
- 你自己的签名 keystore（仓库不提供）

## 构建步骤

### 1. 准备解码工程

使用 apktool 解码你自己的原始 APK：

```bash
java -jar tools/apktool.jar d original.apk -o decoded
```

> 解码得到的官方资源、smali 和原始 APK **不要提交到 Git**，`.gitignore` 已默认忽略 `decoded/`、`*.apk`、`*.keystore` 等。

### 2. 编译并注入 smali

设置环境变量后运行：

```powershell
# PowerShell 示例
$env:ANDROID_JAR = "D:\Android\Sdk\platforms\android-34\android.jar"
$env:D8 = "D:\Android\Sdk\build-tools\34.0.0\d8.bat"
$env:APKTOOL_JAR = ".\tools\apktool.jar"
$env:DECODED_DIR = ".\decoded"
$env:SMALI_REL = "smali_classes15\com\kugou\parallel"

python scripts\regen_smali.py
```

脚本会把 `java/com/kugou/parallel/*.java` 编译为 dex、反汇编为 smali，并复制到 `decoded/<SMALI_REL>`。

### 3. 回编译并签名

```powershell
$env:APKSIGNER = "D:\Android\Sdk\build-tools\34.0.0\apksigner.bat"
$env:KEYSTORE = "C:\keys\my-release.keystore"
$env:KEY_ALIAS = "myalias"
$env:KEYSTORE_PASS = "你的密钥库密码"
$env:KEY_PASS = "你的 key 密码"   # 可选，不填则沿用 KEYSTORE_PASS

python scripts\rebuild_apk.py --decoded decoded --out build\app-release.apk
```

生成 `build/app-release.apk`，并自动执行 `apksigner verify`。

创建测试 keystore 示例：

```bash
keytool -genkeypair -keystore my-release.keystore -alias myalias \
  -keyalg RSA -keysize 2048 -validity 10000
```

## 接入说明

仓库是**外壳源码**，不是一键改包工具。要让它真正成为启动入口，需要你在自己的解码工程中完成：

1. 将 `QqHdShell` 接入 AndroidManifest 的启动 Activity，或在你原来的入口 Activity 中跳转/启动它；
2. 在 AndroidManifest 中注册 `QqHdPlayerService` 及所需权限（悬浮窗、前台服务、媒体播放、通知、唤醒锁等）；
3. 确保目标 APK 中已有酷狗账号/歌曲接口相关类，且 `SMALI_REL` 所在 smali 目录与 manifest 引用一致；
4. 按你的需要自行处理原应用的广告/更新/跳转相关逻辑（仓库不提供这些补丁脚本）。

更详细说明见 [docs/INTEGRATION.md](docs/INTEGRATION.md)。

## 隐私与仓库安全

本仓库有意**不包含**以下内容：

- ❌ 原版 APK、修改后的成品 APK、AAB
- ❌ apktool 解码后的 `decoded/`、官方 smali、`res/` 资源
- ❌ `.keystore` / `.jks`、签名密码、`tools/*.jar`（apktool / apksigner 等请自行安装）
- ❌ 账号 `token`、手机号、`dfid/mid/guid` 等个人或设备标识
- ❌ 真机截图、日志、测试脚本和本机绝对路径

如果你 fork 后要提交自己的改动，请先确认没有把上述内容误提交；如果曾提交过任何凭证，请立刻撤销/更换对应 token，并清理 Git 历史。

## 使用与合规声明

- 本项目与酷狗音乐、腾讯、QQ 音乐无任何隶属或合作关系，所有商标归其各自所有者。
- 本项目仅用于 Android 客户端 UI/交互技术学习，不鼓励或提供绕过付费、会员、版权保护或规避广告分发的教程与成品。
- 修改第三方客户端可能违反其用户协议，并可能涉及著作权、商标或不正当竞争风险；是否使用、分发或继续开发由使用者自行判断并承担全部责任。
- 如果你是本项目的权利方并认为内容不当，请通过 Issue 联系，我会配合处理。

## License

本仓库中**自研源码**采用 [MIT License](LICENSE)。  
第三方应用、协议、接口、商标及资源的权利归其各自所有者，不在本仓库授权范围内。
