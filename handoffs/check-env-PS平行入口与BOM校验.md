# 交接文档：check-env PowerShell 平行入口＋.ps1 BOM 校验防线

> 日期：2026-12-02｜任务：BASE-04（续批，任务 #37）｜分支：`rewrite/from-scratch`｜起始基线：`3319c40`
> 性质：工程流程交付；属环境检查层，不触碰四门禁证据流水线语义

## 1. 任务目标

`scripts/check-env.sh` 是 scripts/ 下唯一缺 PowerShell 平行入口的基线检查。本批交付 `scripts/check-env.ps1`（与 bash 入口逐项对齐），并把 2026-12-02 实测踩实的「PS 5.1 脚本必须 UTF-8 BOM」硬约束固化为仓库防线：两个 check-env 入口均校验 `scripts/` 下交付 .ps1 的 BOM。

## 2. 完成范围

- 新增 `scripts/check-env.ps1`：dev-env 加载、基线文件存在性、Java 25、Node.js ≥ 22、BOM 校验、RESULT 汇总与退出码，逐项对齐 bash 入口输出。
- `scripts/check-env.sh` 增补 BOM 校验段（glob 动态发现 `scripts/*.ps1`，`head -c 3`＋`od` 比对 EF BB BF）。
- 三个既有 ASCII 入口（`dev-env.ps1`、`scripts/mvnw.ps1`、`run-backend.ps1`）补 UTF-8 BOM，使「交付 .ps1 必带 BOM」不变量一致。
- 文档：README 脚本清单补 check-env 双入口与 BOM 校验说明；实施计划 2026-12-02 复核记录追加本批。

## 3. 关键改动与决策

1. **校验范围限定 `scripts/` 动态发现**，不硬编码文件清单：新增入口脚本自动纳入校验；`_doc-archive-*` 历史档案中的 .ps1 与 `hermitix-orbit/mvnw.ps1`（Maven 生成物）不在交付入口范围，不纳入。
2. **ASCII 既有入口一并补 BOM**：纯 ASCII 文件在 cp936 下本可解析，但不变量统一后单条规则可判、无例外分支；补 BOM 对 ASCII 内容字节安全。
3. **Java 25 复核方式**：PS 入口经 `java -version` 输出解析主版本（dev-env 已按 25 解析，此处为独立复核），不复制 dev-env.ps1 的 release 文件解析逻辑。
4. **不扩展四门禁**：BOM 校验属环境检查层，不进 `.evidence/` 证据流水线，避免改变既有 BASE-04 证据契约。
5. **反例实测复用 git checkout 恢复法**：剥离 BOM 后跑检、恢复后复跑，全程可逆。

## 4. 验证方式及结果

| 验证 | 命令／操作 | 结果 |
|---|---|---|
| bash 入口 | `bash scripts/check-env.sh` | 7 文件 PASS＋Java 25＋Node ≥22＋5 个 .ps1 BOM PASS＋RESULT: PASS，退出码 0 |
| PS 入口 | `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\check-env.ps1` | 与 bash 输出逐项一致，退出码 0 |
| 反例（PS 入口） | 剥离 verify-all.ps1 BOM 后跑检 | FAIL UTF-8 BOM verify-all.ps1，RESULT: FAIL (1 checks)，退出码 1 |
| 反例（bash 入口） | 同上状态跑 bash 入口 | FAIL UTF-8 BOM scripts/verify-all.ps1，RESULT: FAIL (1 checks)，退出码 1 |
| 恢复 | `git checkout -- scripts/verify-all.ps1` | bash 入口复跑 RESULT: PASS；git status 仅余本批预期改动 |
| BOM retrofit 回归 | PS 证据流水线全量 | 四 gate PASS、退出码 0，证据 `run-20261201T195546Z`（dev-env.ps1 补 BOM 未影响点源） |

## 5. 已知限制或风险

- BOM 校验只覆盖 `scripts/` 目录；将来若在其他目录新增交付 .ps1，需同步扩展范围（当前无此计划）。
- 校验依赖 `git` 之外无新增依赖（od／.NET API 均为既有工具）；在无 Bash 的纯 Windows 环境走 PS 入口，在 Git Bash 环境两入口均可。
- PS 5.1 控制台输出编码现象（重定向 UTF-16LE+BOM、部分捕获层末行显示乱码）同 BASE-04 PowerShell 入口批次的结论：证据文件恒 UTF-8，不影响契约。

## 6. 未完成事项

- BASE-04 完整验收：MySQL 真库门禁、契约测试流水线、CI 平台接入（Q-12）、浏览器端到端证据——均待 BASE-02。
- 业务侧：BASE-02 外部依赖 8 项申请单落实（`handoffs/BASE-02-外部依赖申请清单.md`）。

## 7. 后续接手所需上下文

- 入口：`bash scripts/check-env.sh` 或 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\check-env.ps1`；失败时按 FAIL 行定位，退出码 1。
- 新增 .ps1 交付脚本时：写完必须补 UTF-8 BOM（Write 工具产出无 BOM，需显式补三字节 EF BB BF），否则 check-env 双入口会 FAIL。
- 本批提交后当前 HEAD 为任务 #37 提交；BASE-04 仍为「进行中（部分交付）」。