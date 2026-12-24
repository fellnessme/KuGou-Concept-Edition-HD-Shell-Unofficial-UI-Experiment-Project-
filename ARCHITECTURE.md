# 模块说明

## QqHdShell

约 6000 行的主界面与交互层：

- 主题系统：`readTheme` / `themeColor` / `applyTheme`（重建 Activity 应用新主题）
- 主界面：左侧导航、推荐/搜索/我的三个页面、玻璃滑动指示器
- 播放页：封面、歌词列表、进度条、控制按钮、队列弹窗、音质/音效入口
- 歌词交互：居中虚线游标、双击选句、自动回滚动画、全屏歌词
- 设置/弹窗：桌面歌词设置、一起听、歌单、收藏、主题色、音质等
- 自定义 View：玻璃背景、圆角/描边/渐变、歌词滚动容器、弹幕样式残留代码（旧实验，可忽略）

## QqHdPlayerService

前台媒体播放服务：

- 播放器生命周期、准备/播放/暂停/切歌/seek、队列与播放模式
- `MediaSession` 与通知栏控制
- 歌词同步、状态行通知、流体云/状态栏控制
- **桌面歌词悬浮窗**：
  - `syncDesktopLyric()` / `ensureDesktopLyricView()` / `removeDesktopLyricView()`
  - 拖动移动、右下角拖柄调整大小
  - `applyDesktopLyricStyle()`：颜色、锁定后全透明背景
  - `updateDesktopLyricLock()`：锁定后 `FLAG_NOT_TOUCHABLE`
  - `showDesktopPanel()`：双击悬浮窗打开控制面板
  - 所有位置/尺寸保存至 `kg_hd_prefs`

## ParallelManager

工具与协议层：

- 颜色混合、圆角/胶囊背景、主题色定义
- 歌词解析 `Lyrics.Lrc`、时间轴二分查找
- 与播放/账号/搜索相关的协议参数与请求辅助

## 关于旧实验代码

`QqHdShell.java` 中保留了少量早期实验代码（如评论弹幕相关类/方法），当前默认流程未使用，不影响桌面歌词功能。如果准备长期维护，建议在确认无引用后自行清理以减小体积。