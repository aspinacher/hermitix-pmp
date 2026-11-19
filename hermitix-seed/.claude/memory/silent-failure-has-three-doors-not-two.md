---
name: silent-failure-has-three-doors-not-two
description: 「配了不生效」有三个入口而非两个——声明了不读、写了没人读（已修三处）、以及最普通的：脚本字段层从没设防
metadata:
  type: feedback
---

我把「配了不生效」记成两个方向（见 [[silent-failure-has-two-directions]]）：
① 声明了不读；② 写了没人读。**实际上有三个门**，第三个我漏了很久：

| 门 | 状态 |
|---|---|
| ① 生成器 `params()` 声明了但 `generate` 不读 | 有 `GeneratorParamsConsistencyTest` 双向盯着 |
| ② `param set <key>` 写进一个没人读的键 | §31 已修（CLI/Web/GUI 共用 `write()` 一处拦） |
| ③ **普通脚本的 `field` 层** | **一直敞口**——2026-11-11 §45 才修 |

③ 的规模比 ② 大得多：把 docs/26 §23 登记为虚构的 12 个参数写进脚本，
`check` 报「共 0 条问题」、`run` 正常产出、退出码全 0，一个字的提示都没有。
我修完 ② 就以为这一类完了——**正好像「修一处必须整类重扫」那条教训说的**。

**Why**: ② 的修法（在 `write()` 一处拦）天然覆盖不到 ③——③ 不经过任何写入 API，
是用户手写脚本、由 `ScriptLoader` 直接解析进来的。同一个判据
「这个键有谁读？」要问的入口是**每一个**，不是"我改过的那一个"。

**How to apply**（③ 的修法）：
`ScriptValidator.validateUnknownFieldParams`，按**生成器自描述**判定：
字段层的键不在该类型 `params()` 里、又不是结构性键（`type`/`check`）就警告。

三条收敛缺一不可：
- **只警告不报错**：这些脚本合法（照样跑、产物合理），报错会让 CI 红在
  非缺陷上；
- **跳过 `params()` 为空的生成器**（如 `name`/`address`）：无从判断，
  宁可漏报不要误报——代价是那两个类型上的虚构参数仍然静默，
  这个边界要写进文档而不是假装覆盖；
- **不提前给结构性键开洞**：`from`/`field` 看着"不是生成器参数"，
  但它们**已登记在 `RefGenerator.params()` 里**，会被 `known` 自动豁免。
  提前开洞就是 §35 踩过的坑（把 `min`/`max` 误列进 check 专属清单）。

另一条边界：这条**只在 `check` 时生效**——`run` 不过 `ScriptValidator`。
所以要顺带在文档里告诉用户"写完脚本先 check"。

相关：[[silent-failure-has-two-directions]]、
[[dispute-list-entries-need-exclusivity-proof]]、
[[fix-one-instance-of-a-class-then-resweep-the-class]]
