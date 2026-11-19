---
name: read-the-source-side-before-porting
description: 搬实现前先读那一侧的源码——我照直觉写的两处（关联分隔符、检查点是否计入错误率）都错了
metadata:
  type: feedback
---

跨语言搬实现时，**先读原侧的源码，再动手**。
凭直觉/凭注释/凭"我记得是这样"写的实现，出错率明显高于读过源码的。

**Why:** 2026-11-10 搬 Java 版 scriptrt 时，两处都是我自己先写错的，
都是读完 Go 侧源码才对：

1. **关联规则的分隔符是 `=>`（两个字符），不是 `:`。**
   我按 `:` 切，于是规则 `"token": "=>"` 被切成左边界 `"token"`、
   右边界 `"`——提取必然落空。这类"分隔符差一个字符"的东西，
   看自己的代码比看测试难发现得多。
2. **检查点失败是计入 error 率的**，只是单列一类 check_failed。
   我第一版断言 `errorTotal() == 0`（以为"检查点不算错误"），
   实测 Go 侧 TestBucketErrorRate 里 ErrCheckFailed=2 而 ErrorTotal 期望 5。
   注释说的和代码做的也可能不一致——**测试才是真相**。

**How to apply:**
- 搬任何一个有格式/口径的东西（分隔符、阈值、分类口径、合并规则），
  先 `grep` 原侧的实现**和它的测试**，两边都读。
  测试里的期望值往往直接就是"契约"，比注释权威。
- 跨语言比对时，断言写错和实现写错要**分清**：
  读原侧测试的期望值，若与我的断言冲突，先信原侧——
  那说明我读错了语义，不是原侧有 bug。
- 判据要基于**外部可观测的性质**（提取出什么值、错误率多少），
  不要基于内部中间状态。

相关：[[cross-language-parity-needs-identical-inputs]]（期望值要从原侧抄）、
[[vacuous-assertions-need-a-falsification-check]]。
