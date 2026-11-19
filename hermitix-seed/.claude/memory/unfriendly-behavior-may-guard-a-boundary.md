---
name: unfriendly-behavior-may-guard-a-boundary
description: 看到既有行为的「明显不友好」时，先确认它是否在守某条边界——我曾差点把防篡改校验改成永真
metadata:
  type: feedback
---

修改既有代码的行为前（哪怕它明显难用、报错信息不友好），**先确认它是不是在守某条边界**。

**Why:** 2026-11-09 演练 replay 时，我因为「不带 -w 复现别处批次必失败」，第一反应是
把默认边界改成「清单脚本自身所在目录」——manifest 里就记着脚本绝对路径，看着顺理成章。
但那是错的：`withinWorkspace` 的校验是 `isUnder(script, boundary)`，边界若由被校验的
数据推导，`isUnder(script, dirname(script))` 恒为真，**这道防篡改校验就报废了**。
manifest.json 与产物一样可被改，没有这道校验，「按清单复现」就变成「按改清单的人
指定的脚本跑」。而且代码注释里**此前已经评估并否决过同一方案**——我是在重复一个
已经做过的错误决定。

**How to apply:** 遇到「这设计明显不友好」的既有行为，按顺序做：
1. 先读它周围的注释/Javadoc，看是否已有明确的设计决策（有就尊重，别推翻）；
2. 问自己「这个校验在防谁」——如果把默认值改成从被校验数据推导，校验是否变成永真；
3. 改不动边界时，改**边界之外**的东西：报错信息、提示文案、缺省的辅助参数。
本例最终只把「越界」提示补上了「请加 -w <目录>」，行为与安全性都没变，问题也解决了。

相关：[[walkthrough-exit-code-is-not-proof]]、[[mechanical-refactor-hidden-references]]
