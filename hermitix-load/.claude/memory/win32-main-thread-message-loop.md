---
name: win32-main-thread-message-loop
description: Win32 窗口/托盘必须让主线程跑消息循环，否则症状是"图标在但点击无反应"而代码看似全对
metadata:
  type: feedback
---

Win32 的窗口类、窗口、消息循环必须全部在**同一个线程**上，
而且实践中要让**主线程**跑消息循环（`runtime.LockOSThread()`）。
后台 goroutine 里创建窗口 = 那个 goroutine 被 Go 调度器挪到别的 OS 线程后，
窗口过程再也收不到消息。

**Why:** hermitix-load 的 `hermitix-load gui --tray`（2026-11-10）一开始是让
`srv.Serve()` 占着主线程、托盘在 goroutine 里跑。这样写编译通过、
端口能连、测试全绿，但托盘图标点了不会有任何反应——而代码看哪都对。
这是 Win32 最常见的静默失败形态。

**How to apply:** 阻塞式的服务/主循环与需要消息循环的 UI **不能共存于主线程**；
UI 拿主线程，服务挪 goroutine。另外三条同源教训：
先 bind 再亮托盘（否则端口冲突被托盘图标掩盖）、
退出必须先停服务再收消息循环（否则端口残留，下次启动报占用）、
跨线程结束消息循环只能用 `PostQuitMessage`（投线程队列）而非 `DestroyWindow`。

**验证方式**：静态检查抓不到这类问题，必须真机跑——
起来后等几秒确认进程活着且端口通，杀掉后确认端口释放
（`tools/verify/verify_tray.py` 就是这个形状）。
