---
name: doc-numbers-drift-pin-them-mechanically
description: CLAUDE.md 里「N 项测试/M 条命令」这类每次改代码都漂的数字，别靠手改——本轮三个数字两个是错的，已全部机械钉住
metadata:
  type: feedback
---

文档里凡是**每次改代码都会变**的数字，都必须有断言钉住，不能靠人记得改。
2026-11-11 一轮里 CLAUDE.md 的现状句有三个这样的数字，
实测**两个是错的**：

| 数字 | 文档写的 | 实际 |
|---|---|---|
| Java 测试数 | 450 | 451（连加三批用例后没改） |
| Go 测试数 | 14 | 15（加了个测试没登记） |
| 顶级 CLI 命令数 | 15 | 15（对） |

错的两个**没有任何东西会为此变红**，只会让那句话慢慢失真，
直到没人再信它——那它就白写了。

**Why**: 这不是"文档没维护好"的小事。CLAUDE.md 是给未来的我看的现状摘要，
数字错了会让人对整份文档打折，也会让"改这个数字"这件事变成每次提交的隐形税。
我此前每轮都在手工改它，本轮一次漏改就错了两次——说明**靠记忆维护必错**。

**How to apply**:
- Java 侧 `DocsConsistencyTest.claimedJavaTestCountMatchesLastFullRun`：
  读 `target/surefire-reports/TEST-*.xml` 的 `tests=` 之和比对。
  两个坑已处理：单跑某类时 XML 少于 20 个就跳过（否则误报）；
  `target/` 不自动清理会留**孤儿 XML**（删掉的测试类），
  必须按 `target/test-classes` 下类是否还在过滤（实测凭空多过 1 项）。
- CLI 命令数/命令名：对 picocli `@Command(subcommands)` 的注解反射取，
  数量与名字各一条（数量对得上而名字换掉，只有名字条会红）。
- Go 侧 `buildutil.TestClaudeMdGoTestCountIsCurrent`：数
  `tools/**/*_test.go` 的 `func Test` 个数，配套断言**没有 t.Run 子测试**
  （否则"函数个数"≠"实际用例数"，等式不成立）。
- **自指是必然**：计数用的测试自己也是测试，改它自身要连文档一起改
  （Go 那条加进来后数字从 15 变 17）。这不是缺陷，但要在文档里写明，
  否则下次会被它红一次然后困惑半天。

相关：[[self-description-must-match-behavior]]、[[vacuous-test-hides-doc-drift]]
