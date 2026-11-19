---
name: write-timing-decides-whether-a-value-exists
description: 同一个取值 spec 在 open 时无意义、在 close 时才对——写入时机决定数据"存不存在"，给的是看起来合理的 0 而非异常
metadata:
  type: feedback
---

看到一个**取值 spec**（`count` / `sum:字段` / "本文件大小" 之类）时，
先问「**它依赖的数据在这个写入时机存在吗？**」

2026-11-11 实测：`header: [code:"H", columns:[[value:"count", at:1, len:5]]]`
产出的文件明明有 3 条记录，头行却是 `H00000`——**不报错、不告警、
check 0 条问题、run rc=0**。只有人去读那个字段时才发现。

根因是时机：
- `trailer` 在 `close` 时写 → 所有行已生成完，合计已累计好 → `count`/`sum` 有意义；
- `header` 在 `open` 时写 → 一行都还没有 → 只能传 0 和空表。

`FixedFileSink.open()` 里 `header.render(0L, Map.of(), ...)` 两侧都"正确"，
合起来却产出一个**撒谎的头行**。

**Why**: 这类边界比抛异常更难发现——它给一个**看起来完全合理的值**（0），
没有任何信号说它不对。用户会信任那个 0（"哦这批没数据"），
而真相是数据在下面躺着。同类还有 header 想写"本文件字节数/校验和"。

**How to apply**: 纯文本/静态校验就能拦住：在 header 的 columns 里见到
`count`/`sum:` 就警告，并同时给出**为什么恒为 0**（open 时还没有数据）、
**该用什么**（`const:`）、**或挪去哪儿**（`trailer`）三件事。
用**警告不用错误**——文件仍产得出来、结构也合法，只是那个值不是用户以为的。

更一般的判据：**凡是有"先写"和"后写"两个时机的输出结构（头行/尾行、
目录项/文件内容、元数据/正文），都要逐个取值问一遍它在先写时机存不存在。**
先写的那个只能放常量，或放能提前算出来的东西。

相关：[[silent-failure-has-two-directions]]、[[self-description-must-match-behavior]]
