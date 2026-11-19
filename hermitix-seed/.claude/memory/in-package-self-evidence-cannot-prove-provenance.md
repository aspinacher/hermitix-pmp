---
name: in-package-self-evidence-cannot-prove-provenance
description: 包内清单和产物一样可改——「自洽的伪造」能通过所有逐条校验；完整性必须配一个包外值，且解包/验收那侧要主动报出来
metadata:
  type: feedback
---

凡是"用包内数据自证"的完整性检查，都拦不住**连包内数据一起改**的伪造。
2026-11-11 在 `unpack` 上实测：把 `hermitix-seed.yaml` 内容换掉、同时把
`pack-manifest.json` 里对应条目的 sha256 改成新内容的——逐条校验**全数通过**，
`unpack` 报"校验通过"退出码 0，伪造包被当作完好无损收下。

唯一能拦它的是**包外的值**（zip 自身的 sha256，`pack` 早就在报）。
但 `unpack` 只报"校验通过"、不复述这个值——等于把该做的核对推给用户，
还不告诉他要拿什么去比。

**Why**: 逐条校验防的是**传输损坏**（截断、改一个字节却忘了连清单一起改），
不防**蓄意伪造**。这两件事被一句"校验通过"混为一谈，最危险：
收方以为拿到的是完好交付物，实际可能是被改过的。真正的验收要的是后者。

**How to apply**: 设计/审计任何自证式完整性检查时问一句
「**有没有一个包外的值可供核对？有的话，解包/验收那一侧必须把它报出来。**」
本次就是把 `archiveSha256` 加进 `UnpackReport` 并在 CLI 打印
（"请与 pack 当时报的值核对"）。

推论（同一形状在别处也要想）：`verify` 的 sha256 记在 manifest.json 里，
而 manifest.json **也在批次目录内**——它拦的是产物被改，不拦"产物与清单
一起被改"。那类场景要靠外部存档的记录，不是 verify 能解决的。
反过来说：**别把工具的能力宣传成它能防的事**。

相关：[[self-description-must-match-behavior]]、[[walkthrough-exit-code-is-not-proof]]
