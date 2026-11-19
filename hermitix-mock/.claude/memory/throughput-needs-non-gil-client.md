---
name: throughput-needs-non-gil-client
description: 测服务端吞吐上限必须用非 GIL 客户端——Python 多线程会先在客户端侧饱和，把不同服务端都压成同一个数
metadata:
  type: feedback
---

判「服务端吞吐上限」时，**别用 Python 多线程客户端**：GIL 让它先在客户端侧饱和，
不同服务端会被压成同一个数，看起来「都差不多」。

**Why:** 2026-11-04 判 P6 门槛时，Python 客户端（2 进程）把 Java / lang-go / lang-rust 全压到
~17–25k，据此差点以为「Go/Rust ≈ Java 的 68%」。换成自建的 Go 客户端（`tools/loadclient`，
即 `load_test --client go`；goroutine + 连接复用、不受 GIL）后：**Java 封顶 ~205k**，
lang-go ~12k、lang-rust ~24k。后续 lang-go 一路优化到 **~207k ≈ Java 的 94%（已过 80% 门槛）**——
池化 → A1 门面 → **去掉每请求 stat**（见 CHANGELOG / [[profile-before-guessing-hot-path]]）。
**口径不对，结论就反**——这一整条线（GIL 客户端、debug 构建、每请求 stat）**都是"口径"问题**。
（另一处口径坑：lang-rust 的 24k 曾是 **debug 构建**——Java 走 JIT、Go 默认优化，Rust 没有，非公平；
`load_test` 已改 `cargo build --release`，release 下 ~30k。**「拿什么二进制在比」也是口径的一部分**。）

**How to apply:**
- 判上限 / 做 P6 这类跨实现对比 → `python -m tools.dev.load_test --target X --client go`（仅 HTTP）。
- Go 客户端输出自带 2xx/4xx/5xx 分档：**503 大量出现 = 服务端脚本池满**（该加 pool 或降并发），
  别把 503 的廉价响应当成吞吐。
- 看「服务端 /metrics 增量」列交叉核对，别只信客户端计数。
- 同源教训见 [[lang-go-bench-noise]]：口径不对，结论就反。Java 夹具要确认真跑脚本（`/api/groupA/ping` 是）。

相关：[[verification-lean]]
