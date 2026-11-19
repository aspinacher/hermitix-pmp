---
name: msys-path-mangling
description: git-bash 会把「以 / 开头的参数」改写成 Windows 路径（--path /api/x → C:/Program Files/Git/api/x）——传 URL 路径给工具须加 MSYS_NO_PATHCONV=1
metadata:
  type: feedback
---

在 git-bash 里跑 `python -m tools.dev.load_test --path /api/groupA/decl --client go`，`/api/groupA/decl`
**被 MSYS 路径改写**成 `C:/Program Files/Git/api/groupA/decl`——load_test 拿它当路径去压，
**100% 错误、0 req/s**，报错只说"错误 3030116"，看不出是参数被动过。

**Why:** 2026-11-06 做声明式性能实测时踩到：`--path /api/groupA/decl --client go` 一次 0 req/s、三百万错误；
换默认路径（不传 `--path`）就好 → 才定位到是 **bash 的参数改写**，不是服务端/挡板问题。

**How to apply:**
- 给工具传**以 `/` 开头**的参数（URL 路径 / POSIX 绝对路径）时，前面加 `MSYS_NO_PATHCONV=1`：
  `MSYS_NO_PATHCONV=1 python -m tools.dev.load_test --target http --path /api/x --client go`。
- Python 脚本**内部**拼的路径不受影响（只改写命令行参数里的 `/`）。
- 判据：**参数里带了 URL 路径、却报"连不上 / 全错误"**时，先把它 printf 出来看有没有被改成 `C:/Program Files/Git/...`，
  别一头扎进服务端排查。

相关：[[verification-lean]]、[[code-review-verify-before-claiming]]
