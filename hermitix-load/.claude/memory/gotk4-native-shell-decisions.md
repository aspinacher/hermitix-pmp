---
name: gotk4-native-shell-decisions
description: GTK4 原生桌面应用的构建标签选型、glib 主循环跨线程边界与 vendor 行尾坑
metadata:
  type: project
---

hermitix-load 的原生桌面应用(`gui --native`,docs/15 §5.5 + docs/20)落在
`internal/desktop`,三个决定都是踩过坑才定的:

1. **显式 `gtk` 构建标签,不用 `cgo` 标签。** Windows 上 CGO_ENABLED
   默认就是 1,挂 `cgo` 标签 = 什么都不配的 `go vet ./...` 也去编 gotk4,
   没设 GTK 环境变量(pkg-config 找不到 gtk4.pc)就全仓红。
   显式标签把 GTK 编译圈死在 `build.py gtk` 唯一路径里,
   标签后的代码会烂的风险由该命令每次跑 `go vet -tags gtk` 兜住。

2. **GTK4 没有 gtk_main。** gotk4 v4 的主循环是
   `glib.NewMainLoop(glib.MainContextDefault(), false)`(import 路径
   `pkg/glib/v2`,注意 glib 在 v2 子目录、gtk 在 v4 子目录,不是同一套版本号)。
   `g_main_loop_quit` 线程安全,所以 `desktop.Quit()` 可以从
   Serve goroutine 跨线程投递"服务死了退窗";GTK 控件则绝不跨线程碰,
   后台数据一律 glib.IdleAdd 投回主循环。

3. **能力先问再 bind。** `desktop.Supported()` 镜像 `tray.Supported()`:
   非 GTK 构建上 `gui --native` 必须在 bind 端口之前报错给指引,
   否则默认 exe 先占住 7788 再报错,提示混着端口日志。

4. **gotk4 的命名怪癖**(凭 gtk3 记忆必错):常量去类型后缀
   (`gtk.PolicyNever/Automatic`、`gtk.WrapNone`,不是 PolicyTypeNever)、
   getter 用属性名(`textView.Buffer()`、`spinButton.Value()`、
   `row.Index()`、`list.RemoveAll()`)、枚举类型 `WrapMode` 在 gtk 包不在 pango。

**Why:** 用户点名要"真正的桌面应用"并选了 GTK4,而且**不要任何浏览器**;
项目的 CGO_ENABLED=0 主线(绿色版/无网可编/linux agent)不能被破坏。

**How to apply:**
- 改 GTK 壳后必跑 `python tools/build/build.py gtk`(内含 vet -tags gtk)
- 默认构建验证主线:`python tools/build/build.py`
- gotk4 API 以模块缓存为准(pkg@v0.4.1),别凭 gtk3 经验写构造函数
- 相关:[[go-mod-vendor-prunes-subsets]]、[[win32-main-thread-message-loop]]、[[native-app-means-native-widgets]]
