# 子进程资源护栏与 OOM 连坐事故（2026-11-16/17 实测）

> 事故链与纪律：在 agent 会话（DSH run_code / Job runner）里跑重型构建命令时，
> **崩的应该是被执行的命令，不是宿主**。完整方案与落地见
> docs/开发手册/设计方案/平台公共/16-子进程资源护栏.md。

## 事故链（本机实测）

- 会话里 spawn 未限并发的 `go test ./...`（16 核按核数并行编译，峰值数 GB）
  → Go 编译器 `fatal error: out of memory` **自杀**（子进程自己崩，这步符合预期）
  → 子进程异常退出 → **DSH 的 Job runner 清理进程树时二次崩溃**
  （managed process cleanup failed: Windows Job runner exited before proving its managed range empty）
  → DSH 拖下水，tool call aborted。2026-11-16 01:46 那次真实宕机（Kernel-Power 41）即此形态。
- 机器背景：32GB 物理，Docker vmmem 占 8.6GB，可用常年在 9-13GB 徘徊。
- **OOM 的牺牲品是随机的**：堆栈里连 go 工具自己缓冲测试输出的 bytes.Buffer
  都能成为牺牲品（sysUsedOS 分配 16MB 失败）。别对着堆栈里的函数改代码，
  先查内存余量与并行度。

## 「DSH 崩」与「OS 崩」要用事件日志分清（2026-11-17 教训）

- 护栏落地当天 `go test ./...` 又两次「宿主重启」——事件日志（`wevtutil qe System`，
  看 41/6008/1074）证明 **OS 没重启**（最近 41 在 11-16 01:46；11-17 凌晨无事件），
  死的是 **DSH 应用**。GUI 端口变化也是旁证（DSH 重启换端口）。
- 全量套件分 7 批逐包跑**全绿且总计约 9 秒**（缓存热后）⇒ 测试内容无毒；
  死亡都发生在**冷缓存首编译的长跑阶段**——长跑 + 中断清理 = DSH Job runner 的雷。
- 判据：**先查事件日志再定「重试什么」**；41/6008 = OS 真宕机（要查内存/硬件），
  无事件 = 只是 DSH 死（把长跑拆批就能绕）。

## 嵌套 Job 的两个硬事实（2026-11-17 探针实测，别再猜）

- **子 Job 的内存上限不强制**：实测峰值 1084MB > 上限 512MB 而进程无恙
  （内存类限制只有**根 Job** 生效）。推论：DSH 会包住子进程 ⇒ 在 DSH 里
  「Job 内存上限」形同虚设，实效护栏 = 限并发 + 堆上限 + 超时杀树 + 孤儿清理。
- **子 Job 的 KILL_ON_JOB_CLOSE 有效**：实测句柄关闭即整树杀。孤儿清理承诺成立。
- **假绿教训**：早前「512MB 上限 2.6s 拦死吃内存进程」是**假绿**——当时系统提交量
  本就近耗尽，进程是被系统级分配失败杀的，不是被 Job 上限杀的；环境一变（余量变足）
  同一测试立刻翻车。**归因前先控制变量**：把「谁杀的」归给某个机制前，
  要在机制明确缺席的情况下复测一次（机制开着时过了 ≠ 机制起的作用）。
- 实验设计：吃内存探针用**单次大分配 + 固定寿命**，别用无限循环——
  循环版在 OOM 后可能被 PowerShell 吞异常无限重试，死活都分不清。
- 判别手段：`Guard.PeakJobMB()`（QueryInformationJobObject class 9）读峰值，
  「峰值超限但进程仍活」= 环境不强制，测试要**证据式 skip** 而非假红。

## 判据（agent 在会话里跑重型命令的纪律）

1. **内存不足先降载**（用户硬性规则 2026-11-17）：可用 < 4GB 时**缓办重活**
   （先做文档/提交/记忆类轻活，或串行化、释放内存），不放任重活挤崩进程；
   真要跑就缩小到目标包且 `-p 1`。
2. **并发必须限**：go 一律 `-p 2` + `GOMAXPROCS=2`；Maven 一律 `-Xmx2g`。
   hutil 已内置（internal/gobuild + internal/mvn），**绕过 hutil 手敲 go/mvn 时要自己带上**。
3. **长跑拆批、每批落盘**：分钟级以上的命令分小批跑，每批结果立即写 `.tmp/` 日志——
   出事时哪批没落盘凶手就是哪批，重试范围也跟着日志走。
4. **重型子命令互斥**：hutil 已内置并发闸（叶子命令 build/e2e-smoke/dist/packaging
   持 OS 级字节锁）；自己写脚本并发 spawn 这些命令时，闸会如实拒绝后到者。

## 依赖与环境纪律（同轮踩的）

- hutil `go.mod` 是**零第三方依赖**，proc 包 Windows 侧全部用 stdlib `syscall`。
  给 Windows 加 OS 级上限**不引 x/sys**——syscall.NewLazyDLL 直调 Kernel32 即可，
  离线可构建、依赖面不扩大（x/sys 方案已否决，16 册有记录）。
- 「module cache 里已有 vX.Y.Z」这类断言**验证过才能写**；上轮写了没验，是未验证断言。
- **run_code 环境缺 `LOCALAPPDATA`/`USERPROFILE`**：go 命令必须显式补
  `GOCACHE`/`GOPATH`/`GOMODCACHE`（从 `where go` 的路径反推主目录），
  否则报「build cache is required, but could not be located」。
- **LockFileEx 的加锁区间由 OVERLAPPED.Offset/OffsetHigh 指定**，参数位上的
  nNumberOfBytesToLockLow/High 只是区间长度——把偏移错传进长度高位字，
  会锁出 [0, 4TB) 整文件、连读都被拒。
- **Windows 字节锁连「读」都挡**（本进程新开的读句柄也一样）——锁标记与
  正常读取的内容必须分离（闸文件：登记@0、锁标记@1MB 偏移）。
- **JobObject API 一律 class 9 + 扩展结构**：class 1（BasicLimit）实测报
  「命令长度不正确」，class 9 的 Set/Query 从未失手。
- `cmd.Wait()` 只返回**一个** error——同一笔误连续犯了三次（探针/测试里）。
  判据：写 `os/exec` 相关代码后 gofmt+vet 过一遍，这类笔误 vet 全抓得到。
- tools.write 写入的 Go 源码行手写缩进可能不合规——写完必跑 `gofmt -l`，列出来就 `gofmt -w`。
- 并发闸只加**叶子命令**：check-all 以子进程调叶子，自己再持闸就是自死锁。