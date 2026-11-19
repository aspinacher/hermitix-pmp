---
name: batch-tests-then-one-run
description: TD-1 补测时集中改、集中测——不要每写一个类就跑一次全量套件
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 7516f820-5102-4ea7-9bed-650dad21f1c2
  modified: 2026-11-06T07:37:21.955Z
---

补单测（TD-1）时**集中修改、集中测试**：一次写好多个类的用例，再跑一次全量套件、读一次覆盖率。

**Why**：`mvn test` 全量约 **25 分钟**（2026-11-06 实测 23:29 / 24:45；早先记「10–15 分钟」偏乐观），「改一个类 → 跑全量 → 读覆盖率 → 更新登记 → 提交」循环一轮的成本主要花在重复跑套件上。用户明确要求降低这个成本（2026-11-05）。

**How to apply**：
- 批量顺序：挑一批（约 4–6 个）未覆盖行最多的类 → 逐个读源码写用例 → **先 `mvn test-compile`（快）挡编译错** → 再跑**一次** `mvn test` → `jacoco:report` 读一次 → 登记簿一次性追加全部进度 → 提交（可按类分多次 commit，但套件只跑一次）。
- 单类的 `mvn -Dtest=XxxTests test` 只在**定位失败**时才用，不用于「确认写了就绿」。
- 不要因为怕出错就退回「一类一跑」——编译错用 `test-compile` 挡，运行期失败用全量日志一次看全。
- 全量这么贵，**尽量在一轮里多塞几批**再跑（一趟跑前一连写 2 批也可以）；中间想核对某几类的覆盖，用 `mvn -q -o jacoco:report` 读现成的 `target/jacoco.exec`（**没清 exec 就是并集口径**），不必重跑套件。
- **要「干净基线」必须先 `rm target/jacoco.exec`**——该文件默认 append，历次运行会累积，不先清就不是单次全量口径。

与 [[backlog-phase-unit-test-first]]（单元测试优先阶段）配套：那条说「以单测为主快速推进」，这条说「推进的节奏是批量的」。
