---
name: testing-charset-end-to-end
description: 编码类缺陷的测试必须连输入+输出两侧一起配，否则读到的「乱码」是自己的夹具错，不是产品错
metadata:
  type: feedback
---

**写编码相关断言时，输入与输出的字符集要一起配对确认。** 只配了输入（字典按 GBK 读）
而没配输出（CSV 按默认 UTF-8 写），读回来自以为是产品缺陷，其实夹具漏了一项。

**Why:** 2026-11-10 修字典编码缺陷时，我给测试夹具建了 GBK 字典交办 `dictEncoding=GBK`，
断言产物读回来应是「北京,上海,广州」。实际拿到的是同一串的 GBK 字节被 UTF-8 误解码
形态——因为 `OutputDef` 的 options 里没写 `encoding: "GBK"`，`LocalExecutor.openSafely`
按默认 UTF-8 写了 CSV。产品是对的，我的夹具错了。同一轮里我先误判成
「surefire 报告渲染问题」查了一圈字节，绕了远路。

**How to apply:** 涉及字符集的断言，先问三件事——(1) 输入按什么读 (2) 输出按什么写
(3) 我用什么读回来对账。三者必须自洽，否则断言必然假红。报错信息本身就够了：
`LocalExecutor` 的报错说「按 UTF-8 解码」时，说明**字典**读取侧用的是 UTF-8，
而那是我的预期，问题在写侧。另外，断言失败时先用字节级对比（`repr` / hex）确认两边
到底一不一样，别急着信渲染出来的字符串。相关：[[walkthrough-exit-code-is-not-proof]]。
