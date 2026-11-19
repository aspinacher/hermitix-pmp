---
name: zero-coverage-packages-hide-real-bugs
description: 0.0% 覆盖率的包不是"没东西可测"——内部/protocol 的 ConnReuse max 合并错就是那么找到的
metadata:
  type: feedback
---

看到 coverage 0.0% 的包，**当它是"有 bug 没被发现"来对待**，
不是"没什么可测"。零覆盖的包往往正好在关键路径上——
因为它们通常只有数据结构/薄封装，容易被认为"没有逻辑"。

**Why:** 2026-11-10 一天内连续清了三个 0.0% 包，抓到一个真 bug：

- `internal/protocol`（257 行）—— `ConnReuse` 是**比率**（0~1），
  合并时却取 `max`。两个 agent 一个 10% 一个 90%，合并得 90%，
  而那 90% 的 agent 只跑了 10% 的量。
  **报表于是显示 90%，「有一半连接没复用」从分列报表上消失**。
  它在分布式合并路径上，日常单机跑永远碰不到。
- `pkg/scriptrun`（102 行）—— 三段生命周期，LoadRunner 语义对齐点。
  没有测试，意味着改错一句措辞（`vuser_init` 前缀、轮次号）没人知道。
- `pkg/api`（177 行）—— 脚本作者 import 的公开 SDK。

**How to apply:**
- `python tools/build/test.py` 看哪一栏写着 `coverage: 0.0%`，
  「内部/protocol」这种名字不像有逻辑的更要看——
  它的 `MergeFrom` 三个实现决定 Controller 侧分列报表的数字对不对。
- 优先测**边界**而不是主路径：零值输入（nil map、未赋值的 time.Time）、
  时钟跳变（end 早于 start）、错误分类的字符串值（下游 JSON/CSV 依赖）。
- 每条都要做负向验证（撤掉修复看它是否变红），否则只是凑覆盖率。
- 但**别为了数字去测存取器**：`pkg/api` 只有 8 条，
  每条都守一个"脚本写错时才走到"的行为。

相关：[[verify-behavior-not-return-values]]、
[[diagnose-leaks-by-counting-not-reading]]。
