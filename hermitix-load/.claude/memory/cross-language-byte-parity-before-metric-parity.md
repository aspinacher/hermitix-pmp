---
name: cross-language-byte-parity-before-metric-parity
description: 跨语言比对前先锁"同样输入→同样字节"——格式差一个字节，指标 diff 就全红没有诊断力
metadata:
  type: feedback
---

跨语言做**指标比对**之前，先锁住一件事：**同样的输入 → 同样的输出字节**。
否则格式上的小差异会让整个 diff 报成"全不同"，那样的比对没有诊断力。

**Why:** 2026-11-10 做 Java 版终端报表时用 Go 生成基准、Java 生成对照，
逐字节 diff。第一次跑红了七处，逐条查出来全是格式差异：

| 差异 | 根因 |
|---|---|
| 每行末尾多一个 `^M` | Java 用了 `System.lineSeparator()`（Windows 上是 `\r\n`），Go 固定 `\n` |
| `4.0` vs `4` | Go 是 `%6.0f`，我写成 `%.1f` |
| 少一行标题 | Go 侧错误分类有 `"\n错误分类:\n"`，没有错误时整段不出现 |

**一条 `\r` 就让整份报告 diff 全红**——而指标一个都没变。

**How to apply:**
- 比对前先做**字节级**的比对（diff 两个文件），不要先做指标的比对。
  格式没对齐时，指标比对的结果无法解读。
- 换行**一律显式写 `\n`**，不要用平台相关的 `System.lineSeparator()`
  或 Go 的 `%n`——Go 的 `\n` 是固定的，Java 的 `%n` 不是。
- 数字格式（`%6.0f` vs `%.1f`）这类**渲染精度**也是格式的一部分，
  两边要逐个格式串对齐。
- 生成器**写文件时显式用 UTF-8**，不要打 stdout：Windows 上
  `System.out` 用控制台代码页（本机 GBK），中文出来是乱码，diff 没法用。
- 把这个比对做成**自动检查**（本项目是 `tools/verify/verify_report_parity.py`，
  已并入 verify_all），而不是一次性的手工 diff——
  否则下一次改报表格式又会悄悄分叉。

相关：[[cross-language-parity-needs-identical-inputs]]（输入要逐位相同）、
[[read-the-source-side-before-porting]]（格式要从原侧抄）。
