---
name: audit-docs-against-actual-behavior
description: 文档/help/示例腐烂已被证明反复发生——五个提交连着查出同类问题；用"读代码+跑一遍"而不是读文档来核对
metadata:
  type: feedback
---

**示例、help、手册的腐烂是系统性的，不是偶发。** 2026-11-10 一天内连着查出五个，
全部属于同一族："文档承诺了 X，引擎做的是 Y"，而用户照抄时不会报错。

| 提交 | 问题 |
|---|---|
| `b1e4b2e` | 三处示例教 `-o`，引擎明确拒绝单横线（`--o`） |
| `2bbe0b6` | `scenario.yaml` 的 SLA 引用脚本里**不存在的事务** → 恒报"数据不足" |
| `c5c136d` | 手册教"先起 gui 再关掉它"，实际是要她别起任何进程 |
| `3c7d364` | `controller --help` 写 `--open`，代码从不读它 |
| 本轮 | `examples/plugin` 的手册行根本不成序列 |

**Why:** 示例/help 不在测试里跑。它们烂掉时**没有任何信号**：
单测全绿、`go vet` 干净、CI 过——而用户第一次尝试就失败。
更糟的是有些腐烂不报错，只是静默无效（`--open`、恒"数据不足"的 SLA），
那比崩掉难查十倍。

**How to apply:**
- **别用文档核对文档**。要核一条命令是否有效，`grep` 代码里有没有人读那个
  flag：`grep -rn 'flags\["x"\]' internal/`。零处读取 = 文档在撒谎。
  help.go 里声明的 flag 与 `flags[...]` 实际读取集合做差，是零成本的审计。
- 示例要**真跑**，且判据分档（`tools/verify/verify_examples.py`）：
  全绿 / 有错误（目标没起，非腐烂）/ **不可用（加载期失败，才是腐烂）**。
  只报"退出码非 0"会把"目标没起"误判成示例烂。
- 报"这是 bug"前先确认不是自己喂错：`login-query.yaml` 是脚本不是场景，
  我直接 `run` 它当然失败；`users:50` 把 Python mock 压出的 0.9% 错误
  也不是示例问题（降到 2 即 0.00%）。
- **顺手把能自动化的固住**：示例清单可以进一个脚本，
  flag 审计可以做成一条 grep。腐烂过一次的地方还会再烂。

相关：[[doc-examples-need-tests]]、[[verify-behavior-not-return-values]]。
