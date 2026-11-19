---
name: dont-write-unverified-root-cause
description: 没实拍过的归因不要写成「根因」——写进文档会误导后面的人，包括我自己
metadata:
  type: feedback
---

**没实测过的因果推断，不要用「根因」这个词写进任何文档。** 不确定就留空那一节，
或明确标「未验证的猜测 + 怎么验」。

**Why:** 2026-11-10 我排查 `param set` 在 GBK 工作区报「脚本里没有实体：客户」，
推断是 JVM 用 `sun.jnu.encoding`（Windows ANSI 代码页）解码命令行参数导致中文错了，
还写进了 docs/26 §16 并注明「尚未验证……需要实拍」。实拍后**整条被推翻**：
命令行参数本来就解对了（`U+5BA2 U+6237`），`-Dsun.jnu.encoding` 这个 `-D`
甚至不被接受（属性照旧 GBK）。真因是 `ScriptLoader` 走
`GroovyClassLoader.parseClass(File)`，Groovy 内部按**平台默认编码**读文件，
`-Dfile.encoding` 管不到它——GBK 脚本的实体名被解成 `U+FFFD` 垃圾。
我那条错推断还一度让我以为「改 launcher 就行」，方向整个是偏的。
相关：[[walkthrough-exit-code-is-not-proof]]、[[verify-injection-actually-applied]]。

**How to apply:** 归因分三档写——(1) **已实拍**（贴观测数据）才能叫根因；
(2) **有证据但未定位**就写「现象 + 已排除什么」；(3) **纯猜测**就写
「假设 X，验证方法是 Y」，别混进结论。另外：**先修最像的那一个之前，
先确认它的症状真的匹配**——我这次是被「中文不匹配」这个共同症状骗了，
而三个真凶（字典/配置/脚本加载）症状都一样。
