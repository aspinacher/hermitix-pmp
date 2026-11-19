---
name: hermitix-orbit-output-location-and-background
description: 一切输出只落项目内（禁 C 盘/%TEMP%，两次被抓+17GB 事故）；草稿/fixture 落 target/、方案进 docs/；长任务用 hermitix-orbit-tool bg、禁 sleep
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 7516f820-5102-4ea7-9bed-650dad21f1c2
  modified: 2026-11-13T00:00:00.000Z
---

**输出落点纪律（用户三次加码）＋ 后台执行机制**（S-237③：并入原 scratch-files-target-only，一条一处定义）。

## 一、输出落点：**一切输出只落项目内，任何情况不写 C 盘**

1. `target/`（可重建产物，随手可清）· `var/`（运行期数据，**不可删**）· `docs/`（方案/设计/决策按册落）。
2. **禁**：系统临时目录（Windows `%TEMP%`）、`~/.claude/plans`（plan 模式默认路径在 C 盘——改写 docs/ 或 target/）。

**Why（三次）**：① 实测 %TEMP% 堆到 **17.26 GB / 14 万个目录**，C 盘剩 13 GB，JVM 起不来
（`JNI_CreateJavaVM failed -4`），拖垮 IDE 与系统；② 2026-11-01 在 C 盘堆 17 个中转文件，用户
「已经明确要求不要输出到这边」；③ 同日方案草稿写进 C 盘 plans/，用户再令「不要输出到 C 盘」。

**How to apply**：
- 草稿 / fixture / 探针产物 / 备份 → `target/`（绕 heredoc 编码坑就写 `target/scratch-xxx.md` 再读，用完即删）；
  **会话结束前清掉自己造的 scratch**。
- 方案 / 设计 / 决策 → `docs/` 对应册（08 设计 / 09 决策），按命名规范。
- e2e 临时产物 → 从脚本位置推 `target/` 相对路径（compliance 禁 e2e 写绝对路径）。
- Java 测试临时目录 → `TestTemp.dir(prefix)`（落 `target/test-tmp/`），别用 `Files.createTempDirectory`
  （JUnit 不清理）；pom 已把 surefire `java.io.tmpdir` 指到 `target/surefire-tmp`（antrun 先建目录——
  sqlite-jdbc 解原生库到不存在目录直接抛异常）。
- 判据：跑完全量后，系统 %TEMP% 里我们的目录数 = 0。

## 二、后台执行：长任务一律 `bg`，不阻塞开发、禁 sleep

- `hermitix-orbit-tool bg <任务> [参数…] [--as 名字]` → `… status [名字…]`；状态三态＝已结束(退出码可信) /
  运行中 / **中途没了**(退出码未知，绝不当成功)。退出码靠子进程自报（`HERMITIX_BG_STATUS`）。
- 两条坑：日志目录**不能**放 `target/`（`deploy` 的 clean 会删）→ 放 `var/bg/`；
  Windows `DETACHED_PROCESS` 会杀 `mvn.cmd`（0xc000013a）→ 只用 `CREATE_NEW_PROCESS_GROUP`。

关联：[[hermitix-orbit-build-env]]、[[hermitix-orbit-docs-layout]]、[[working-honesty-and-hygiene]]、
[[hermitix-orbit-verify-deployed-artifact]]、[[no-container-build-fast-build]]（构建宿主化）。
