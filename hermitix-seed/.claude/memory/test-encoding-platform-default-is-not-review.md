---
name: test-encoding-platform-default-is-not-review
description: 测试用 System.lineSeparator() 断言，说明有人撞见过平台差异并绕开了——不等于这个行为被审视过
metadata:
  type: feedback
---

看到测试里出现 `System.lineSeparator()` / `Platform.isWindows()` /
`assumeTrue(...)` 这类**迁就环境的断言**时，要停一下：
它说明**有人撞见过这个差异，然后绕开了**——不说明这个差异被审视过、
更不说明它合理。

2026-11-11 实例：`CsvSinkTest` 用
`assertEquals("a,b,c" + System.lineSeparator() + ..., raw)` 断言 CSV 行尾。
顺着这条线查下去，发现 `CsvSink` 根本没有 `lineSep` 选项
（`BufferedWriter.newLine()` 直接吃平台默认），而 docs/04 §3
却写着「行尾符可配」——**文档承诺了一个不存在的能力**。

更要紧的是后果：本项目核心承诺是「同种子同产物可复现」，
`replay`/`verify` 全建立在逐字节比对上。CSV 行尾随平台变，
等于同一批次换台机器 `sha256` 就不同，`verify` 报「校验和不符」而内容没错。
定长输出端没这问题（`lineSep` 真可配）。

**Why**: 环境迁就式断言是**一个被记下来的问题**，但记在测试里、
只有改测试的人会看见。它不会让任何人问"这依赖该不该存在"。
同时它会让后来人以为"这里处理过了"——比没有断言更容易蒙混过关。

**How to apply**: 见到这类断言，问三个问题：
1. 这个平台/环境差异，是**产品有意接受的**，还是**当时绕不开**？
2. 它跟项目的核心承诺冲不冲突（本例：字节可复现性）？
3. 文档有没有把它说出来（本例：文档还说反了）？

结论是"文档错了但实现不动"时，按 `registered-gap-needs-new-symptom-treatment`
处理：更正文档 + 登记待决策，不擅自改实现（改它会变产物字节形态、
影响存量批次兼容，那是取舍不是修 bug）。

相关：[[registered-gap-needs-new-symptom-treatment]]、
[[self-description-must-match-behavior]]
