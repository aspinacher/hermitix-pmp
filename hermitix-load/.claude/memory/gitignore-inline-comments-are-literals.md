---
name: gitignore-inline-comments-are-literals
description: gitignore 的模式行不支持行尾注释——"/bin/  说明" 会被当成整个模式，永远匹配不上
metadata:
  type: feedback
---

**gitignore 的模式行不能带行尾注释**。`/bin/   Go 二进制目录` 会被 git
当成**整个模式**（含那串中文），于是永远匹配不上——而且**不报错**，
`git status` 只是照常把目录列成未跟踪，很容易被当成"规则写对了但目录
还没生成"。

**Why:** 2026-11-10 重整目录时，我把 `.gitignore` 整份重写，给每条规则
配了行尾说明（`/bin/  Go 二进制、agent 产物、插件目录`）。
结果 `/bin/` 与 `/out/` **都没生效**——产物目录一直显示为未跟踪。
查了很久才发现是行尾注释：gitignore 里 `#` 必须是**独立一行**才当注释。

**How to apply:**
- 写 gitignore 时，说明单独占一行，模式行只留模式。
- 写完立刻验：`git check-ignore -v <路径>` ——**没有输出就是没生效**。
  这个检查是零成本的，别省。
- 同类的坑：`gitignore` 的模式**不能包含空格**（除非转义），
  所以"带说明的目录名"一律匹配不上。
- 顺带一个同源教训：`git check-ignore` 对**目录本身**可能不给输出，
  要拿目录里的**具体文件**去问。

相关：[[audit-docs-against-actual-behavior]]（"配了没反应"的一个新变体：
配置语法本身写错了，而工具不报错）。
