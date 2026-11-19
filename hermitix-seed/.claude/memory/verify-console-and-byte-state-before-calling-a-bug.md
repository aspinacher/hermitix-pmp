---
name: verify-console-and-byte-state-before-calling-a-bug
description: 判定"文件坏了/代码有毒"之前，先自证看到的字节与控制台输出是真实的——本会话两次误报都是观测假象
metadata:
  type: feedback
---

报告缺陷（或宣称某处"没问题"）之前，必须先证明**自己看到的现象是真的**。
2026-11-11 一轮里连着两次误报，根因都不是产品：

1. 看到 `infer` 草稿里的中文显示成乱码，判定"写坏了"。
   实际：`raw.decode("utf-8")` 成功、文件是正确的 UTF-8；乱码只是 GBK 控制台
   渲染 UTF-8 中文的产物。
2. 跑 `infer --type auto | head -1` 只看到第一行"类型：定长文件"，
   就断言"歧义提示没触发"。实际：提示在**第 12 行**，是 `head -1` 切掉了。
   （同一次比对里还因为我自己的脚本语法写错，误以为 auto 判错。）

**Why**: 这两次都差点写进缺陷记录，也会带着错误结论去"修"没坏的东西。
后者更贵——它会让我改出真 bug。项目 CLAUDE.md 里已有多条同族教训
（别信自己的汇总脚本、汇编总输出才可信），本次是同一课的新面孔：
**"我看着它坏了"和"它坏了"之间缺一步自证**。

**How to apply**: 判定字符级问题前，先按 codepoint 验
（`text.count(chr(13)) - text.count(chr(13)+chr(10))` 数裸回车；
把可疑字符显式标成 `<CR>`/`<LF>`）。判定"没触发"前，先看**完整输出**
（不要 `head -1`）。判 fixtured 行为异常前，先怀疑**自己的夹具**
（本次三次：脚本 DSL 写错 `entity{}`/`output{}`、字段类型用了不存在的 `text`）。
观察结论 → 先复现到最小一步 → 再下"这是产品缺陷"的判断。

相关：[[dont-write-unverified-root-cause]]、[[suspect-your-own-fixture-first]]、
[[testing-charset-end-to-end]]
