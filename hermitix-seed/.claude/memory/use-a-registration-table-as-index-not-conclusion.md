---
name: use-a-registration-table-as-index-not-conclusion
description: docs/26 的虚构清单做得很好，但它晚于教学存在——表格本身不会让别处闭嘴；要把它当索引用，反向扫"谁还在教"
metadata:
  type: feedback
---

**登记过的清单，要反过来当索引用——它不是结论。**

典型流程是：发现缺口 → 登记到 docs/26 → 认为这事处理完了。
但清单**晚于那些教学/用法存在**，所以表格的存在本身不会让别处闭嘴。

2026-11-11 实例：docs/26 §23 早列了一张「虚构的字段类型与参数」表
（`custom`/`datetime`/`nullable`/`str.charset`/`int.range`… 十几种，还标了严重度）。
看着很完备。把同一判据反过来用（谁还在教这些？）一扫，五处仍在教：

- docs/01 §3.2 **整节**上下文 API 建立在 `custom` 上
- docs/02 §5.1 同形示例
- docs/22 **主示例**——照抄报 `startup failed: Unexpected input`，
  因为 `layout: [机构号:[0,4], …]` 冒号后是裸标识符，Groovy 直接解析失败；
  而语法一错，它后面串着的**另外六个问题一个都报不到**
  （`custom`、`nullRate`、`range` 用错类型、`split:{}` 花括号、
  `trailer: 汇总行` 引用不存在的变量、重复 `dataset("客户")`）
- docs/24 行85 的 `nullable`/`edge`
- docs/03 §6.2（上一轮已修）

**Why**: "最差情形"藏在语法错误后面——一个示例只要第一步就解析失败，
后面的问题**全部静默**。用户会以为只有一个 `layout` 问题，改完再撞下一个。
而 docs/22 是端到端走查的主示例，最该被信任。

**How to apply**:
- 任何登记表（虚构清单/已知缺口/待决策）在写完后，`grep` 一遍
  "谁还在用这些名字"，特别是**代码块**里的。
- 修一处示例后别停：把它附近整段读完，语法错会掩盖后面的问题——
  所以我最终是把整段重写再跑一遍，而不是只改 `layout` 那行。
- 顺带翻出的表外缺口要补进表（本例：`finishCtx` 整节不存在，
  是重扫时翻出来的，原表没有）。
- 登记表更新时写清"这次修正了哪些仍在教的位置"——那才是净值，
  否则下一个人还会再发现一次同样的一批。

相关：[[fix-one-instance-of-a-class-then-resweep-the-class]]、
[[registered-gap-needs-new-symptom-treatment]]
