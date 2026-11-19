---
name: byte-slicing-strings-corrupts-utf8
description: 用 len()/[:n] 切字符串是字节操作，中文会被切成乱码——日志、grep、排查全失效
metadata:
  type: feedback
---

Go 里 `len(s)`、`s[:2]`、`s[len(s)-2:]` 都是**字节**操作。
字符串含非 ASCII 时，它们会把 UTF-8 序列断成两半，产出 � 乱码。
要"限制长度""留头去尾""截断展示"这类需求，一律先转 `[]rune`。

**Why:** 2026-11-10 在 `internal/cli` 的 `maskToken`（令牌脱敏，避免明文进日志）
撞上。原实现 `tok[:2] + "****" + tok[len(tok)-2:]`，
实测 `maskToken("压测引擎令牌")` → `"压\xe5****\x89\x8c"`：
`e58e` 是"压"(e58e8b) 的前两字节，`898c` 是"令"的后两字节。

**为什么这次的乱码特别糟**（不只是难看）：日志要被 grep/正则消费，
断码**匹配不上**——排查时"明明记得有中文却搜不到"。
而 `maskToken` 保留首尾两位的目的恰恰是排查（多 agent 时认出是哪个令牌），
把它改成乱码等于在它唯一的目的上失灵。

**How to apply:**
- 判长度也用 rune 数：`len([]rune(s)) <= 4`，因为两个 ASCII 与两个中文
  都该算"短"。短令牌留头尾等于全露（4 位露 4 位）。
- 写测试时判"结果仍是合法 UTF-8"而不是某个具体值——
  具体切法随实现变，但合法性是硬要求。

**本项目已修四处（2026-11-10 一天内）**，说明这是同一个疏忽的四次复发：

| 位置 | 原写法 | 后果 |
|---|---|---|
| `internal/cli/maskToken`（84f467f） | `tok[:2]` + `tok[len-2:]` | 日志乱码且 grep 搜不到 |
| `internal/driver.truncate`（14c0897） | `s[:n]` | UA 截断后启动日志乱码 |
| `internal/agent/normalizeMsg`（d1113c0） | `msg[:120]` | **错误明细聚合键不稳定**，同一类错误分成两行 |
| `pkg/scriptrt.normalizeErr`（f1331c9） | `msg[:80]` | 同上，同一类错误分成两行 |

后两处最重：产物是聚合键，劈坏后**错误分类失去意义**，
而错误分类正是压测结论"该修什么"的输入。

**扫法**：`grep -rn '\[:[0-9]*\]\|len(.*)-[0-9]'` 全仓 Go 文件，
但要排除两类安全写法（`internal/yamlscript/expr.go` 的 `trimParens`/
`unquote`）：先确认了 ASCII 分隔符（`(`/`)`/引号/`:`）再切片，
切点必然在字符边界上，不会劈开多字节序列。这类不要改，
改了就白费还会引入 `[]rune` 转换的开销。

- 纯函数 + 有安全/可诊断含义的（脱敏、掩码、截断）优先测，
  它们错了不报错，只是静静地把信息弄坏。
- **成对设防 vs 每层都防**：`normalizeErr(nil)` 会 panic，
  但两个调用点都有 `if res.Err != nil` 守着，所以那**不是 bug**。
  没去"顺手"加 nil 判断——加了会让每层都防一次，最后没人说得清谁负责。
  改成把前提写进注释 + 测试钉住"传 nil 就该 panic"
  （panic 是调用方违约的明确信号，静默返回空串反而让违约没人发现）。

相关：[[zero-coverage-packages-hide-real-bugs]]。
