---
name: lang-go-bench-noise
description: 本机 Go 微基准噪声极大（单次 min≈median/2）——结论只取多轮 min/median，且要量机制须直接微基准，别拿两个大 bench 相减
metadata:
  type: feedback
---

`impl/go` 的 Lua 执行器微基准在本机（i7-12700KF / Windows）**噪声极大**：同一
`BenchmarkExecute` 单次在 **77–160µs** 间跳（`-count=1` 的 min 与 median 可差近 2 倍）。

**Why:** 2026-11-04 查 P6 第①项（「执行器机制那 ~100µs」）时发现，早前 CHANGELOG 把它算成
`Execute − RunOnly`——**两个各自抖动的 bench 相减**，得出的 100µs 纯属噪声。直接微基准那段机制
（`goroutine + 有界通道 + select + time.After(30s)` 往返）只有 **0.94µs**；据此实现的「固定 worker 池」
A/B：单线程 `Execute` min 83→77µs（~6%），但**并发下（Threads=NumCPU）反而略差**（73→77µs）
⇒ 真实负载无收益，已 revert（改动存 `git stash@{0}`）。

**How to apply:**
- 结论只取**多轮（≥10）的 min/median**（`-benchtime=Nx -count=1` 循环跑），别信单次读数。
- 要量**某段机制**的成本，**直接写微基准确认它**，不要用两个大 bench 相减。
- 报「X 优化了 N%」前先做**开/关**的 A/B（本次关掉缓存强制每次解析：`Execute` 128→83µs，
  才是缓存真收益 ~−35%；旧记的「229→96µs / −58%」同受噪声夸大）。
- 与本机压测同源观察一致：**服务端 CPU 微优化不影响端到端 TPS**（客户端 Python GIL 才是天花板）。

相关：[[code-review-verify-before-claiming]]、[[verification-lean]]
