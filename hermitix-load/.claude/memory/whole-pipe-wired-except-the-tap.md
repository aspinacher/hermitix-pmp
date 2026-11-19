---
name: whole-pipe-wired-except-the-tap
description: 最深的"建了没接"是整条链全通唯独没有写数方——grep 消费方全是绿的，要反着 grep 生产方
metadata:
  type: feedback
---

查"配了没反应"时，**只 grep 读取方是查不出来的**。最深的形态是：
指标有定义、有 Clone/MergeFrom、有 json tag、有 Snapshot 字段、
有两处渲染、有合并逻辑——**唯独没有任何一行写它**。
消费方个个正常，所以"链子看起来是完好的"。

**Why:** 2026-11-10 查 `docs/06` M3 未勾选的"参数化报表"时撞上。
`metrics.TDMStat` 四个字段 + `reporter.Snapshot.TDM` +
`renderLive`/`renderFinal` 各一处渲染 + `MergeInto` 的合并 + json tag，
**全都接好了**；而 `grep -rn FetchTotal --include=*.go` 除去定义处
**零命中**。从定义到显示全通，唯独没有水龙头。

后果比"配了没反应"更隐蔽：用户开了 TDM 参数化，想问"取数延迟多少、
队列还剩多少、失败几回"只能去翻日志——而那三个问题正是判断
"该不该调 prefetch"的依据。

**How to apply:**
- **反着 grep**：先找字段的**消费方**（渲染、sink、合并），确认它们都在，
  再去 grep **生产方**（`xxx.FetchTotal++`、`Set`、`Add`）。
  消费方齐全而生产方零命中 = 就是这个形态。
- 顺手查口径：同一个结构里可能混着计数器与瞬时值。
  `QueueDepth` 是"此刻还剩几条"，却被 `MergeFrom` 累加——
  只增不减、趋于无穷。发现指标缺席时，把在场的那些也审一遍。
- 补生产方时要处理"清零时机"：取数统计按轮累加、reporter 侧也累加，
  两次都累加就是翻倍。所以 `snapshotTDMStats()` 取后清零，
  而瞬时值（QueueDepth）不清——下一轮本来就读新的。
- 它在本会话是**第六个**同类（前五个：`stop_gui.py` 的 pid 文件、
  `SLAFailed()` 无调用方、`--open` 有文档无读取、controller sink 有校验无装配、
  linux 测试缺 build tag）。**这个形态会反复出现，值得每次改完都问一句**
  "这个东西有谁在写？"

相关：[[audit-docs-against-actual-behavior]]、[[verify-behavior-not-return-values]]。
