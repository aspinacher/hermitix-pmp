---
name: doc-examples-need-tests
description: 文档示例不随代码测试会静默烂掉，本仓库已因此栽过四次；守卫的正确写法与它所暴露的坑
metadata:
  type: feedback
---

文档里的示例必须有一个测试从文档文件里抽代码块喂给解析器。
**不要把示例复制进测试**——复制那份会漂移，真给人抄的那份坏了却查不到。

**Why:** 本会话连栽四次，每次形态不同但根因同一条：

1. `docs/14` 的"完整示例"三处错误（缺引号、控制流写成标量、
   if 的 then/else 缩进浅一层）。它是新手唯一会照抄的东西。
2. `docs/03` 的 Result 契约没列 `Duration` 字段，而漏填它编译过得、
   单测绿，直到报表 netMs 恒 0。tcpdriver 六条返回路径漏了五条。
3. `pkg/api` 与 `pkg/scriptrt` 的注释写着关联规则是 `left,right`，
   实现是 `left=>right`。示例照着错注释写，串里没有 `=>` 时走
   "无分隔符"分支把整个响应体当值静默返回——不报错，提取等于没做。
4. 手册第 2/3 章的字段表，写的时候发现"集合点只有 Lua/Go 有、
   YAML 没有"，而设计文档读起来像三方言都有。

**How to apply:** 写/改任何文档示例时，同步加或更新守卫：

- `internal/yamlscript/docexample_test.go` 管脚本示例（Parse）
- `internal/scenario/manual_examples_test.go` 管场景示例（Load + Validate）

守卫自身有两个坑，改这块前先读：

- **行尾不能写死 `\n`**。仓库存 LF 但工作区按 git autocrlf 检出成 CRLF，
  测试进程读到 `\r\n`，于是正则一次都匹配不上，报"一个示例都没验到"——
  看起来像文档没有示例，其实是正则失效。用 `\s*` 兼容。
- `Write` 工具是**全量覆盖**不是追加。往长文档续写章节必须用追加方式，
  否则前面章节被静默抹掉（我已因此丢过一次 1-3 章，靠 git checkout 找回）。

相关：[[verify-behavior-not-return-values]]
