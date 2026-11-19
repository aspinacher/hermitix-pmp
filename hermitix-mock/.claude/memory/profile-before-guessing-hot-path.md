---
name: profile-before-guessing-hot-path
description: 性能瓶颈先上 profiler 再猜——我猜了整整几轮（锁/GC/机制）全错；一次 CPU profile 就定位到"每请求一次 os.Stat"
metadata:
  type: feedback
---

性能问题的根因，**先抓 profile 再猜**。2026-11-04~05 在 lang-go 上我**猜了整整几轮**——
怀疑过执行器机制（goroutine/通道/信号量）、`time.After`、`sync.Pool`、全局锁、GC——**全部猜错**。
临时挂了个 pprof、抓 10 秒 CPU profile，**一眼看到真凶**：

`runtime.cgocall` 占 **71%**、`protoFor` 累计 **62.8%** ⇒ **每请求对脚本文件 `os.Stat` 一次**（判 mtime）。
**Windows 上 stat 走 cgocall，是昂贵系统调用。** 改「最多每 1s 复核一次 mtime」后：
**117k → ~207k**（lang-go 追平 Java 的 **94%**，P6 的 TPS 门槛因此由 Go 满足）；同 10s 窗口 CPU 采样 **211s → 98s**。

**How to apply:**
- 吞吐类问题**先上 profile**（Go：临时 `if os.Getenv("HERMITIX_PPROF")!=""{ go http.ListenAndServe(addr,nil) }`，
  `go tool pprof -top <exe> "http://…/debug/pprof/profile?seconds=12"`）——**别靠读码推理 + 逐个假设去试**。
  这一轮试假设的成本 >> 抓一次 profile 的成本。
- **请求路径里别放文件系统调用**（`os.Stat` / `ReadFile`）：判变更/取内容都**缓存 + 按秒复核**，别每请求做。
  （Rust 侧同病、更重（`run` 每请求 `read_to_string` 整个脚本）——**已跟进四步**：缓存脚本源 + 池化 VM + 门面预建 + 编译块缓存 → 28.5k → ~112k。）
- **没有 profiler 时，两招顶替**（2026-11-05 就这样免 profiler 定位了 Rust 的 malloc 争用）：
  ① 读**进程 CPU 时间**（Windows `GetProcessTimes`）——分清服务端是"在算"还是"在等"；
  ② 挂**计数 `GlobalAlloc`**（零依赖）——量每请求分配量。
- **分配器也是变量（已验）**：Rust 每请求 ~223 次分配 × Windows 系统 malloc 争用（Go 也分 ~186 次，但**按 P 分片、能扩**）
  ⇒ 加 `mimalloc` 后 **+4.5% TPS、−13% CPU/req**（**比预估的 2× 小得多——假设别当结论**）；是余量三处之一
  （另两处：HTTP 层 28µs、脚本路径比隔离多的 ~36µs）。
- **Windows 上 CPU profiler 的现实**：`samply`（本机已 `cargo install`，`~/.cargo/bin/samply.exe`，14MB）可用，
  但它**依赖 `xperf`（Windows Performance Toolkit）**——本机**没有**（`…\Windows Kits\10` 下无 WPT），
  要跑得先装 **Windows ADK**（系统级、需管理员）。`cargo-flamegraph`/`perf` 是 Linux；Tracy 的 GUI 在 GitHub
  （本机到 github 超时）。→ **本机的 CPU 采样只能靠"进程 CPU 时间 + 计数分配器 + 分层计时"这几招顶着。**
- **「做不到」也要先测再讲**：我一度断言「本机离线、加不了 mimalloc」——**错了**：本机**能连外网**
  （推送 gitee 成功即是证）、cargo 走 `tuna` 镜像，`cargo add mimalloc` 一次即成。
  教训：**别把"产品的离线运行要求"误当成"本机的构建现实"**；声称某资源"够不到"之前，先 ping/试一下。
- 同源：**实测 > 推断**（见 [[code-review-verify-before-claiming]]、[[lang-go-bench-noise]]）。

相关：[[throughput-needs-non-gil-client]]、[[verification-lean]]
