---
name: an-empty-comparison-is-not-a-passed-check
description: 0 个文件比 0 个文件 →"复现一致"在逻辑上无懈可击，却把"没比"说成了"比过了"；任何一致性结论都要能回答"比了什么、多少"
metadata:
  type: feedback
---

一个"一致/通过"的结论，必须能回答：**比对了什么、数量多少。**
数量为 0 时，结论的强度要随之降级，并且说出来。

2026-11-11 实例：只写 jdbc 的批次跑 `replay`：

```
产出文件：0 个
  原清单文件数 0，复现文件数 0
复现一致          ← rc=0
```

`Replayer` 比的是「清单 sha256 列表 vs 复现 sha256 列表」，
而 jdbc 的 `artifacts()` 走 `Sink` 默认实现返回空 → manifest 的 `files`
是 `[]` → 两个空列表 `List.equals` 天然 true。**没有任何东西被比对过**，
但用户会把"复现一致"读成"已验证过"。

**Why**: 这不是逻辑错误，是**语义降级**：`0 == 0` 是真的，
可它支撑不起"一致"这个词在用户心里的分量。
数据确实又被插了一遍（所以不该判失败、不该让 CI 红），
但零核对与"核对通过"之间的差距，恰恰是用户最需要知道的那部分。

**How to apply**:
- 在空集合相等的分支上加披露，**不断言失败**——这类情形多半本身没错。
- 披露要说清三件事：本批没有可比对产物、这个"一致"只指哪个层面无差异、
  真要核对该怎么做（本例：jdbc 不落文件，需另跑 SQL 比对）。
- 先看兄弟工具怎么处理：`verify` 本就说"核验通过：**0 个文件**"，
  那个"0"已经说清了 vacuity，所以只要修 replay。**别盲目对称补齐。**

配套判据（修一处要问"同类还有谁"）：这一轮把产物可复现性逐个输出端跑完，
发现 Excel 早就有人处理过同类问题（`pinMetadata()` 把 created/modified
固定到 1970，有专门注释），但当时只修了 Excel、没顺手核 PDF——
PDF 的随机 `/ID` 就这么漏了三年（见 value-reproducible-is-not-artifact-reproducible）。

相关：[[value-reproducible-is-not-artifact-reproducible]]、
[[walkthrough-exit-code-is-not-proof]]
