---
name: metrics-bind-inconsistent-3ends
description: /metrics 监听地址三端曾不一致（Java 实绑 0.0.0.0、Go/Rust 只听 127.0.0.1）且 Java 日志印错——**Java 侧已于 2026-11-07 修好**（hermitix.metrics.bind + 日志印实际地址），Go/Rust 侧在 preview/multi-lang 分支
metadata:
  type: project
---

**`/metrics` 的监听地址三端原本不一致，且 Java 的日志会说"127.0.0.1"但实际绑的是
0.0.0.0。同批已引入统一配置键 `hermitix.metrics.bind`。**

**Why:** 2026-11-07 做 4C8G 容器化压测时发现：同样的 `-p 19999:19999` 端口映射，
Java 容器的 `/metrics` 从宿主读得到，Go 容器读不到（`RemoteDisconnected`）。

- Java：Netty `b.bind(port)`（不指定地址 ⇒ **0.0.0.0**），但日志印的是
  `监控端点已启动: http://127.0.0.1:19999/metrics` —— **日志与事实不符**；
- Go：`fmt.Sprintf("127.0.0.1:%d", port)` —— 真的只听本机；
- Rust：`format!("127.0.0.1:{}", port)` —— 同上。

**后果**：挡板跑在容器/K8s 里时，只绑 127.0.0.1 的那一端 `/metrics` **无法被
Prometheus 从外部抓取**（除非同 pod sidecar + localhost 抓取）。这是**部署级缺陷**，
不是压测工具的问题。

**已修（Java 侧，2026-11-07；本记忆 2026-11-10 复核更正）**：
- 新增 `hermitix.metrics.bind`（`AbstractServerStarter` 读它、传给 `MetricsHttpServer`）；
  **空 = 通配 0.0.0.0 = 历史行为不变**，填 `0.0.0.0` 即显式通配。
  已记入 `docs/运维手册/04-配置速查.md`（含"容器部署要外部抓取就填 `0.0.0.0`"）
  与《平台公共/04》§3.5。
- Java 那句误导日志已改成印**实际**绑定地址（`MetricsHttpServer`：
  `shown = (bindHost == null ? "0.0.0.0" : bindHost) + ":" + port`）。
- **Go/Rust 侧的同名配置**在 `preview/multi-lang` 分支（main 不含语言实现）——
  下次做多语言相关核对时，顺手确认那两端也读 `hermitix.metrics.bind`，
  否则"三端一致"仍只做到了文档层。

相关：[[same-box-loadtest-ceiling]]（同机压测误区）、
[[three-end-consistency-status]]（三端差异清单——**这条也该并进去**）。

