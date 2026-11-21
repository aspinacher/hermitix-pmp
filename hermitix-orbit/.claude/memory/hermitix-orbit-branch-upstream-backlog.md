---
name: hermitix-orbit-branch-upstream-backlog
description: 重构分支(go/rust/java)维护「上游资产问题清单」作为给 main 的 backlog；main 是共享资产裁定方；合并去向与监控方式
metadata: 
  node_type: memory
  type: project
  originSessionId: 58cea1fe-8e48-43f5-b6a4-2eabafae2396
  modified: 2026-10-19T19:28:31.196Z
---

三个远端重构分支（`origin/feature/go-refactor` / `java-jar-refactor` / `rust-refactor`）
**不是简单的实现分支**——它们按「前端与 SQL 直接复用、不自行修改」推进，把复用中发现的
**上游缺陷**持续记录在一份《上游资产问题清单》里，**等 main 裁决/修复**。

**Why**：共享资产（`app/modules/**` 的前端 + SQL + 建表 + 清单）归 main 所有，
分支发现缺陷只记录不改。所以这份清单本质是**分支写给 main 的 backlog**，
且会**持续更新**（2026-10-19/20 rust 分支把它扩成了带「状态总表（main 从此处看全景）」
的 1600+ 行文档，含 P-1..P-20 / R-0..R-11 / D-0..D-14）。

**How to apply**：
- 分支上清单的位置：rust 分支 `docs/10_项目过程/03_上游问题清单.md`（旧版在
  `docs/11_上游资产问题清单.md` / `docs/参考资料/`）。go/java 分支无同名文件，
  其发现散在提交信息与 `scripts/check_asset_drift.py` 的输出里。
- **合并去向（main 侧单一事实源）**：`docs/10_项目过程/02_重构分支.md`
  （§一 上游问题清单 + §二 分支对齐包，两篇已合一）。
  可施工的缺陷 → 登记进 `docs/10_项目过程/01_待办规划.md` 优先级总表（`S-` 编号）。
- **监控**：`target/branch-merge/last-seen.txt` 记各分支上次 HEAD；有一条 cron
  （每 30 分钟，`.claude/scheduled_tasks.json`）自动 fetch、比对、并入。
- **裁定权在 main**：分支列出的 A/B/C 选项要 main 拍板；main 处于「文档重构」阶段
  （见 [[autonomy-when-to-decide]] 与决策记录 `2026-10-20-分支目标转为文档重构.md`），
  故先登记、不顺手改功能代码。

分支历史与 main **无共同祖先**（main 与 rust 都被「压平为单一初始提交」过），
比对一律用 `git show origin/<b>:<path>` / `git diff <sha> <sha>`，不能 `merge`。
