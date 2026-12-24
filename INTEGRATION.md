# 接入说明

本仓库只包含 `com.kugou.parallel` 包下的自研 Java 源码与通用编译脚本。  
它不包含原始 APK、解码后的官方 smali/资源，也不包含针对具体版本的一键补丁脚本。

## 1. 目录约定

`scripts/regen_smali.py` 默认把 smali 输出到：

```text
decoded/smali_classes15/com/kugou/parallel
```

如果你的解码工程把类放在其他 smali 目录（例如 `smali_classes16`），通过环境变量修改：

```powershell
$env:SMALI_REL = "smali_classes16\com\kugou\parallel"
```

## 2. 入口接入

你的 `QqHdShell` 是一个继承 `Activity` 的外壳，负责：

- 读取/保存 `SharedPreferences`（`kg_hd_prefs`）
- 构建主题、侧栏、推荐/搜索/我的页面
- 构建全屏播放页、歌词页、队列与播放控制
- 通过 `QqHdPlayerService` 控制播放、MediaSession、通知与桌面歌词

接入时需要你自行完成：

1. 在 `AndroidManifest.xml` 中把 `QqHdShell` 或其包装 Activity 设为 `LAUNCHER` 入口，或从原入口启动它；
2. 注册 `QqHdPlayerService` 为前台媒体服务；
3. 声明权限，至少包括：
   ```xml
   <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
   <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
   <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
   <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
   <uses-permission android:name="android.permission.WAKE_LOCK" />
   <uses-permission android:name="android.permission.EXPAND_STATUS_BAR" />
   ```
4. 为桌面歌词申请悬浮窗权限：
   ```bash
   adb shell appops set <你的包名> SYSTEM_ALERT_WINDOW allow
   ```
   或在应用内跳转 `ACTION_MANAGE_OVERLAY_PERMISSION` 授权。

## 3. 类依赖

- `QqHdShell` 负责 UI，依赖 `ParallelManager` 和 `QqHdPlayerService`
- `QqHdPlayerService` 负责音频播放、MediaSession、通知和桌面歌词悬浮窗
- `ParallelManager` 提供主题色、歌词解析/混色/圆角工具、登录与歌曲接口相关常量

如果修改了包名或类位置，请同步修改：

- `java/com/kugou/parallel/` 中的 `package` 声明
- `scripts/regen_smali.py` 的 `SMALI_REL`
- `AndroidManifest.xml` 中的组件类名

## 4. 桌面歌词悬浮窗

桌面歌词使用 `WindowManager` + `TYPE_APPLICATION_OVERLAY`：

- 默认位于屏幕顶部，可拖动；
- 解锁时右下角有缩放拖柄，可调整窗口大小，位置和尺寸保存在 `kg_hd_prefs`；
- 锁定后窗口背景为全透明，且设置 `FLAG_NOT_TOUCHABLE` 不可触摸；
- 双击悬浮歌词打开服务自身的设置面板，可切换开关、锁定状态和 10 种歌词颜色；
- 通知栏/流体云/我的页面的歌词开关、锁定、解锁与悬浮窗共用同一套偏好键。