---
name: three-end-consistency-status
description: 三端差异清单在《多语言重构/08》§九（D-1~D-4 已全部对齐）；「已解决」标称常只落在一个端
metadata:
  type: project
---

多语言（Java / Go / Rust）共享**同一份 `transaction.yaml`**，但**能力面并非处处等价**。
差异清单（含反向证据与「已补齐」记录）在 **`docs/开发手册/设计方案/多语言重构/08-Go与Rust挡板实现方案.md` §九**。

2026-11-07 一轮走查核出 **D-1~D-4**（JOB `cron` 扩展语法 / job·tcp·mq 按接口指标 /
JOB 并发上限+`jobServer.threads` / 端口路由 + 组内多交易告警），**四条已全部对齐**。
**做跨端能力时请同步核对 §九**，别只在 Java 侧落地。

**反复出现的形态（每次都值得查一遍）**：各册限制登记表里标「**已解决**」的项，常**只在一个端落实**。
本轮 T-1/T-2（告警）、J-2（cron）、J-3（线程池）四例全是「Java 有、Go/Rust 无」。
查法：把「已解决」那行拿去 Go/Rust 对应处 grep——且要 grep 到**行为**（如 grep `metric` 看 job/tcp/mq
包有没有埋点），不是只看有没有同名方法。

**全局响应延时（类 LoadRunner pacing）**：三端 × **HTTP/TCP/MQ/代理** 全齐
（`hermitix.<模式>.responseDelayMs` + `responseDelayJitterMs`，jitter=0 固定、>0 随机；
HTTP 交易级声明式 `delayMs` 优先）；JOB 无「响应」，其「节奏」即 `schedule` 周期。
性能模型 `TPS ≈ 并发 ÷ (延时 + ~10ms)`、**上限 ≈184k 与延时无关**（只受「客户端能开多少并发」约束），
见《平台公共/04》§3.3。压测扫档一条命令：`load_test --target http --client go --response-delay-ms N`。

相关：[[hermitix-verified-strengths-and-defects]]、[[code-review-verify-before-claiming]]

---

## 2026-11-07（第二批）本轮落地与基线

《平台公共/06》三项需求**全部落地且三端同构**：
① 运行期热调整（`scriptThreads`/`scriptTimeoutMs`，队列容量需重启）；
② 交易组级 `scriptMaxInflight`（超限**排队等**、不 503）；
③ `/metrics` 池三件套 `hermitix_script_pool_{threads,queued,in_flight}`
（**Go/Rust 不出 `queued`**：那两端没有排队队列，抢不到即 503——不出假指标）。

**最终验证基线（2026-11-07，25 个提交后全量复验）**：
Java 单测 **590**、Rust **113**、`go test ./...` 全绿；
`e2e_smoke` **14/14**、`check_lang` **3/3**、`e2e_lang_stub` **23/23**、`parity_check` **17/17**。

**本轮新补的一条跨端一致**：`hermitix.metrics.bind`（三端原默认值不同——
Java 实际 0.0.0.0 且日志印 127.0.0.1、Go/Rust 只听 127.0.0.1），现统一为
「空 = 各端历史默认，填 0.0.0.0 通配」，**默认行为零变更**。

**又一条「已解决只落一端」的实例**：本轮修 `/metrics` 绑定时发现
`Transaction.group()` 类钩子在 Go/Rust 原为**单槽**（`set_group_removed_hook`），
新增第二个消费者（脚本闸摘表）会**静默顶掉**第一个（指标 `ForgetGroup`）⇒ 已改为
多消费者列表 + 逐个 recover。**加生命周期钩子消费者时，先看那个槽是不是只有一个。**
