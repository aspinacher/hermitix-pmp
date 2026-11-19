# 10 · Tuxedo 挡板（方案草案，M15 待定）

> **读者**：**挡板开发者**、**使用者 / 联调**、**方案评审**
> 状态：**草案**——先出方案，评审确认后动工（项目约定：大任务先出方案）。
> 调研时间：2026-11-17（联网调研，来源标注见 §2）。

---

## 1. 职责定位

离线无 Tuxedo 中间件的环境里，为被测系统提供**可连接、可调用**的 Tuxedo 服务端端点：
真 ATMI 客户端（`/WS` Workstation 模式，WSN 地址 `//host:port`）直接 `tpinit`/`tpcall`
连挡板，交易路由到交易组脚本，按 typed buffer 协议应答。

**场景**：银行核心/卡前置大量服务跑在 Tuxedo 上（FML32/VIEW buffer + TPCALL 为主），
联调环境没有可用的 Tuxedo 域或服务数据不可控——挡板让客户端代码路径（连接/编码/调用/超时）
照常跑通，应答完全可控。

## 2. 调研对标（业界现状，注明来源）

| 调研点 | 结论 | 来源 |
|---|---|---|
| /WS 协议可否非官方实现 | **可以**：`henschkowski/tuxmodule`（Python 写 Tuxedo 客户端，**/WS 与 native 双模**）证明协议可被第三方实现——但只有客户端侧，服务端侧需自行定标 | github.com/henschkowski/tuxmodule |
| 官方 wire spec | **无公开规范**（Oracle 私有协议）。官方文档只覆盖 ATMI API 语义（tpcall 签名与 flags：TPNOTRAN/TPNOCHANGE/TPNOBLOCK/TPNOTIME 等） | docs.oracle.com Tuxedo 22c《Sending Synchronous Messages》 |
| 现成模拟器 | **无**：GitHub 无 Tuxedo **服务端**模拟器/挡板（只有客户端库与运维工具）；WireMock（HTTP）、Mountebank（tcp 但仅简单 req/resp）都不覆盖 Tuxedo | github/platform_search（2026-11-17） |
| 国内实践 | 银行测试平台普遍**自研** Tuxedo 测试桩（无开源产品）；中文资料仅中间件入门教程 | bing 中文检索（2026-11-17） |

**定位结论**：业界空白 + 本平台已有「真进程挡板 + 交易组热加载 + 双脚本」的骨架，
Tuxedo 是第 10 个模式而非外挂工具；wire 定标是最大风险项（§8）。

## 3. 架构决策：第十模式 `tuxedoServer`（不走 TCP codec）

/WS 是**有握手/版本协商/认证/连接多路复用**的长连接协议，超出 TCP 模式 codec 接口的形状
（`分帧 → headers+payload → 单应答`，见《02-TCP挡板》§3）：

- 连接级：`tpinit` 会话建立（`TMESGVER` 版本协商、认证）、心跳；
- 调用级：一次连接多笔 TPCALL 复用（序号关联），非「一帧一应答」；
- buffer 级：FML32/VIEW 是**自描述 tagged 结构**，编解码器要懂 buffer 类型，而非透传。

因此：`--mode=tuxedoServer`（九模式之外新增，互斥启动）；TCP 模式接口契约不动。
模式接入前跑 `hutil new-protocol` 完备性检查（九模式基线 → 十模式）。

## 4. 协议分层（草案，wire 细节待 M-a 定标）

```
传输层:   Netty 长连接（hermitix.tuxedoServer.port，缺省 15015）
会话层:   tpinit —— TMESGVER 版本协商 + 认证（security NONE 最小集；APP_PASSWORD 后续）
调用层:   TPCALL（svc 名 + typed buffer + flags）→ 按服务名路由 → 交易组脚本 → 应答
          （TPSUCCESS/TPFAIL + tpurcode 语义）
buffer层: MVP 三类 —— STRING（NUL 结尾文本）/ CARRAY（定长二进制）/ FML32（tagged 自描述）
```

**明确不做**（诚实边界，同 Kafka/MQTT 先例）：事务（tpbegin/tpcommit 最小 no-op，不回滚）、
对话模式（tpconnect/tpsend/tprecv）、事件订阅（tpsubscribe/tpost）、/Q 队列、域网关（DMCONFIG）、
加密/压缩（-z/-Z）、多机（single server 内存态）。

## 5. 交易声明与脚本 API（草案）

```yaml
# scripts/tuxedoServer/<组>/<交易>/transaction.yaml
service: PAYQUERY          # svc 名路由（Tuxedo service 名精确匹配）
bufferType: FML32          # STRING | CARRAY | FML32
main: main.groovy
entry: execute
```

```groovy
void execute(request, response) {
    // request: getService() / getBufferType() / getFML32("FIELD") / getPayload() / getPayloadText()
    response.setTpurcode(0)                      // 用户返回码（tpcall 的 TPFAIL 场景）
    response.setFML32("RESPCODE", "00")          // 或 setPayloadText / setPayload
}
```

- 声明式免脚本（`response:` 节）与 HTTP/TCP 对称（模板占位取请求字段）；
- 故障注入（`fault:` 节）复用现有机制（tpfail/断连/延时）。

## 6. 配置（草案）

```yaml
hermitix:
  tuxedoServer:
    port: 15015
    bossThreads: 1
    workerThreads: 2
    scriptDir: ""
    scanIntervalSeconds: 5
    scriptThreads: 16
    scriptQueueCapacity: 1000
    scriptTimeoutMs: 30000
```

## 7. 实施排期（M 步，每步可独立交付验证）

| 步 | 内容 | 验收 |
|---|---|---|
| M-a | **协议定标**：借 tuxmodule 源码对照 + 真 /WS 抓包（若可申请 Tuxedo 环境）钉死帧头/握手/TPCALL 消息格式 | 探针记录 + wire 字节样例集入库 |
| M-b | 帧编解码 + tpinit（NONE 认证）+ 心跳 | 单测：手工 wire 字节（同 Kafka/MQTT 先例，不依赖 tuxedo runtime） |
| M-c | TPCALL 路由 + STRING/CARRAY + 脚本/声明式/故障注入 | 单测 + 起进程冒烟（e2e-smoke 第九项，方案过审后入清单） |
| M-d | FML32 编解码（field id/name、occurrence、嵌套） | 单测覆盖 FLD 类型全集 + round-trip |
| M-e | 事务/对话/事件评估（场景驱动，默认不做） | 评估结论入册 |

## 8. 风险表

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| X-1 | **无官方 wire spec**——帧头/握手细节靠逆向 | 定标偏差会导致真客户端连不上 | M-a 双源定标（tuxmodule + 抓包）；探针法（A/B 隔离，同 MQTT decoder 教训） |
| X-2 | 客户端 Tuxedo 版本差异（8 ~ 22c） | 版本协商失败 | TMESGVER 声明低版本范围（同 Kafka ApiVersions「版本协商杠杆」设计） |
| X-3 | FML32 语义面大（嵌套/occurrence/编码页） | M-d 工作量超预期 | MVP 只覆盖核心类型；按联调报文样本驱动 |
| X-4 | 加密域（-z/-Z）/认证域 | 安全开启的客户端连不上 | 明确边界：security NONE + 无加密（内网联调定位，文档声明） |
| X-5 | /WS 长连接资源（连接泄漏/慢客户端） | 句柄耗尽 | 复用 TCP 模式连接管理与超时策略 |

## 9. 待评审确认

1. **端口缺省值** 15015 是否避开现有端口族（11000/10002/16161/18000/11100/19092/1883/12000/19999）——初判无冲突；
2. M-a 需要真 Tuxedo 环境抓包吗（有则定标快、无则纯靠 tuxmodule 源码对照，周期 +）；
3. buffer MVP 集合（STRING/CARRAY/FML32）是否符合首批联调场景；VIEW 是否第一批就要。
