---
name: walkthrough-exit-code-is-not-proof
description: 演练/验收时 rc=0 与 manifest 正常都不代表产物对，必须逐环节对账；以及「顺手多加一点」会引入新缺陷
metadata:
  type: feedback
---

端到端演练验收时，**rc=0 与 manifest 正常都不构成产物正确的证据**，必须逐环节对账
（字节宽度、行数、关联取值、多 sink 互校、数据库列类型与标度、verify/replay）。

**Why:** 2026-11-09 数据库反推闭环演练里，`run` 返回 0、manifest 也生成了，
但自建表与源表结构不一致——金额小数被抹平成整数、日期列建成 VARCHAR。
日志最后一行是 `Shutdown completed`，肉眼扫一眼就是「成功了」。
更早一次是 manifest 里 `files: []`、表压根不存在，也照样 rc=0。

**How to apply:** 凡演练结论落笔前，先真的去查产物本身（库里跑 SQL、比对字节），
不要以最后一行日志或退出码作结。同理，看到失败先怀疑自己的用法
（classpath、workspace 参数、库里的残留表），别一失败就改代码。

配套的一条：**修缺陷时不要「顺手多加一点」**。同一次修复里我曾顺便给
STRING 列按首行长度定宽，立刻被 `Value too long for column "CUST_NO VARCHAR(10)"`
打票——反推声明的是 `maxLen: 20`，首行只产出 10 字符。那次失败比原缺陷更有价值：
它证明附加改动会引入新缺陷。只修被证实的那一处，边界情况单独验证。

相关：[[mechanical-refactor-hidden-references]]
