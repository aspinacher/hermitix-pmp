---
name: batch-cmd-ascii-only
description: Windows .cmd 批处理文件必须纯 ASCII——cmd 按 ANSI 代码页解析,UTF-8 中文注释会被字节流拆断
metadata:
  type: lesson
---

hermitix-load 的构建入口从 Python 换成 Go 时(tools/build/*.cmd),
第一版在 .cmd 里写了中文注释,结果报 "'+' is not recognized" 和
"'tools' is not recognized"——cmd 按系统 ANSI 代码页(GBK)逐行解析
批处理,文件里的 UTF-8 中文字节流被 GBK 误读出的字符包含命令分隔符,
把 rem 注释从中间拆断,后半截当命令执行。

**Why:** cmd 的解析发生在行级别且早于任何 chcp——`chcp 65001` 要等
执行到那行才生效,救不了它上面的中文注释。这与 Go/Python 文件
"源码永远 UTF-8"的习惯直接冲突。

**How to apply:**
- .cmd/.bat 一律纯 ASCII(注释用英文,一行注明"keep ASCII-only"及原因)
- 中文帮助文本放到被调用的 Go/Python 程序里输出,不放在批处理里
- 入口模式:定位 go.exe(候选列表)→ `pushd 仓库根` → `go run ./tools/build %*` →
  `exit /b %ERRORLEVEL%` 保退出码
- 相关:[[project-构建环境]]
