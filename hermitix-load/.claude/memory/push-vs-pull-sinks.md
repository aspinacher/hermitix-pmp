---
name: push-vs-pull-sinks
description: 验 sink 要先分清 push 还是 pull——prometheus 在本项目是 Pushgateway pusher，没有 /metrics 可抓
metadata:
  type: feedback
---

验"某个 sink 能不能用"之前，**先确认它是 push 还是 pull**。
把 push 型当 pull 型验，会得到"功能坏了"的假结论，然后照着那个假结论去改
本来正确的代码。

**Why:** 2026-11-10 写 `tools/verify/verify_sinks.py` 验七个 sink。
对 prometheus 我按 Prometheus 的标准形态去抓 `http://.../metrics`，
连接被拒，于是判断"sink 没起监听、功能有 bug"，准备去修代码。
实际读 `NewPrometheusSink` 才发现它拿的是 `PushgatewayURL`，
整个实现是 POST 出去（push 模型），**没有监听端口这回事**。
是我的判据写错了，不是代码错了。

**How to apply:**
- 先 grep 出构造函数，看它收的是 `Listen` 还是 `URL/PushgatewayURL`。
  收 URL → push，验"假对端收到字节"；收 Listen → pull，验"运行期抓得到"。
- 一次配齐七个 sink 跑真机，判据取**产物**：文件非空、
  jsonl 每行能 `json.loads`、假对端 `recv` 到 N 字节。
  不拿"有没有报错"当判据（docs/17 记过三次"接上了但数字没动"）。
- 例外要先问"这是 bug 还是设计"：standalone 下的 controller sink
  不推是 `Config.MetricPush` 注释里写明的有意决定
  （client 要等注册后才建得成）。发现这类别急着接，
  先搜有没有注释已经解释过——我在这一点上先改后查，白绕一圈。

相关：[[verify-behavior-not-return-values]]。
