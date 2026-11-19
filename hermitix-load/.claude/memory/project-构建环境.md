---
name: project-构建环境
description: hermitix-load 的开发环境约束：bash 里没有 go 命令，构建/测试走 tools/build 的 Go 工具(.cmd 入口)
metadata:
  type: project
---

hermitix-load 开发环境：Windows 10 + IntelliJ IDEA + bash（Git Bash）。

关键约束：**bash 环境中没有 `go` 命令**（PATH 未配，只有 IDEA 内置的）。
`go.exe` 位于 `C:\Users\aspinacher\AppData\Local\Programs\go\bin\go.exe`（Go 1.27.2），
候选表在 `tools/build/main.go` 的 `goCandidates()` 与各 .cmd 里。`GOPROXY=https://goproxy.cn,direct` 已配好。

2026-11-12 起工具链已是 Go（原 Python 全部换掉）：入口 `tools/build/build.cmd` /
`test.cmd` / `java.cmd`（定位 go.exe → `go run ./tools/build`）；.cmd 必须 ASCII-only
（cmd 按 ANSI 代码页解析，UTF-8 中文注释会被拆断，见 [[batch-cmd-ascii-only]]）。

**Why:** 用户全局规则第 1 条：禁用 bash / PowerShell / cmd 直连命令，一律走 tools/ 辅助工具；
且 Windows 下 shell 不兼容，换行符/编码差异会导致假失败。

**How to apply:**
- 构建验证一律 `tools/build/build.cmd`（vet+编译+工具），测试 `tools/build/test.cmd`
- GTK 桌面应用：`tools/build/build.cmd gtk`（需要 WinLibs gcc + gvsbuild GTK4，winget portable 包）
- 不要在 bash 里直敲 `go build` / `go test`

相关：[[project-定位]]、[[gotk4-native-shell-decisions]]
