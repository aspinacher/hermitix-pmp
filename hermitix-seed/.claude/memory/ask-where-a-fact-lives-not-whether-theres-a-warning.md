---
name: ask-where-a-fact-lives-not-whether-theres-a-warning
description: 找"提示不够明显"往往找不出问题——真缺口是另一类：事后可能被问到的事实压根没有持久载体
metadata:
  type: feedback
---

判据要问「**这个信息有没有持久载体**」，而不是「有没有提示」。

2026-11-11：我沿 §49 的教训（信息该落在产物上而不是 stdout）去扫项目里
余下的提示类输出，只想找出"提示不够明显"的地方。结果是：两处提示都**不缺**
（`diff` 那处甚至没有产物可落，stdout 就是它全部输出面）。

但顺着"什么该被持久记住"问下去，查出一个真缺口：
**manifest 不记「哪个节点产出的」**。一批产物分散在三台节点上跑完，
事后无法从清单看出哪个文件出自哪台。失败路径倒是有的
（`TaskResult.failed` 的文案带节点地址），**成功路径没有**——
`task.nodeId()` 派发时有，但 `TaskResult` 不带回来，信息在回传那一步被丢掉。

**Why**: "提示"是我主动给的信息，而"事后会被问到的事实"是用户被动需要的。
前者我会记得加，后者只会在一瞬间被想到，然后就只剩 stdout 那一份。

**How to apply**：
- 列一遍"事后可能被问到的事实"：哪个节点产的、哪几卷成功、为何中止、
  用了什么编码/种子、输入是什么。逐个问**它落在哪个持久载体上**。
- 对照着看最有效：失败原因有 `failedBecause`、成功卷有 `files`、
  节点归属什么都没有——**缺口在对照里自己显出来**，不用猜。
- 查出来先判"是不是文档承诺过"：docs/30 没承诺过溯源，所以是能力缺口
  不是文档说谎 → 登记三选项待决策，不顺手补（要连带改三个类型 +
  manifest 结构，那是取舍不是修错）。
- 顺带记：`diff` 这类**没有产物**的命令，stdout 就是正确载体，
  别为了"统一"硬造一个文件。

相关：[[warnings-must-land-in-the-artifact-users-return-to]]、
[[registered-gap-needs-new-symptom-treatment]]、
[[self-description-must-match-behavior]]
