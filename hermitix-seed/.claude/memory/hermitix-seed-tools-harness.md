# hermitix-seed 项目记忆 · 工具链与编辑工作流

> 2026-11-12~13 多轮会话沉淀。项目记忆位置：`.claude/memory/`（随 repo 走）。

## 规格驱动编辑：`hx-edit` 取代一切 shell 拼接

Windows + GBK 控制台 + 中文内容 = **shell 传参三杀**（引号被吃、中文变乱码、
文件被静默写坏）。本会话的解法，已固化为工具：

- `tools/bin/hx-edit.exe apply <spec.json>`：JSON 规格数组执行
  `replace`（find/replace/expect 次数校验，不命中不改文件）/ `append` / `verify`
- 规格文件用 write 工具写（UTF-8 可靠），非 ASCII 用 `\uXXXX`
- 反例（此会话真实事故）：把 PowerShell 控制台显示的 GBK 乱码当文件内容写回，
  污染了 docs/31 一行——**控制台显示不可信**（坑 14 复发）

**判定律**：任何含中文/引号/多行的文件改动，先 write 规格再 apply；
绝不拼 shell 命令。`hx-file`（read/find/replace/append）为前身，保留兼容。

## PowerShell 行级操作的安全模式（必须配 UTF-8 无 BOM）

```powershell
$lines = [IO.File]::ReadAllLines($p, [Text.UTF8Encoding]::new($false, $true))
$lines[$i] = $new          # $new 必须来自 write 工具写的文件，不能来自 here-string
[IO.File]::WriteAllLines($p, $lines, [Text.UTF8Encoding]::new($false))
```

here-string 里的中文按 GBK 解释，写进去必坏；`WriteAllLines` 默认 UTF-8 BOM。

## read 工具的 offset 偶发失效

本会话 read 多次无视 offset 只返回前若干行。规避：用 `hx-file read <file> <from> <to>`
或 `[IO.File]::ReadAllLines` + 索引。不要在同一参数上反复重试。

## 本机构建口径（勿再探）

- `tools/bin/hx-mvn.exe -o test "-DargLine=-Xmx1g -Xms256m"`（fork JVM 必须给堆）
- `cd tools && go build -o bin/hx.exe ./cmd/hx && go test ./...`
- 离线：无 kafka-clients/jsch/bouncycastle——**反射装载是既定路线**
  （编译期零依赖、缺库中文指路、不进 shaded jar）