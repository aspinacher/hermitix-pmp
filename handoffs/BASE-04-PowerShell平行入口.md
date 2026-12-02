# 交接文档：BASE-04 PowerShell 平行入口（含零漂移／证据摘要共享化）

> 日期：2026-12-02｜任务：BASE-04（续批，任务 #36）｜分支：`rewrite/from-scratch`｜起始基线：`e55ffe5`
> 性质：工程流程交付；不宣称 BASE-04 完整就绪
>
> **2026-12-02 校订**：本批交付的「两入口命令逐条对齐」不变量此后仍成立——当日 prototype gate 扩展为 **build→validate→verify_output→anchor_check→zero_drift 五步**时，bash／PS 两入口与 ci.yml 三处同批同步修改（见 `handoffs/FR锚点完整性校验器-anchor-check.md`、`handoffs/FP映射登记与规格包线校验.md`），新校验逻辑未在入口复制；本文共享实现清单（zero_drift.py／evidence_summary.py）不变。
>
> **2026-12-02 续校订**：docs gate 命令链当日再扩展为 `delivery_gate.py && anti_hardcode.py && handoff_numbering.py` 三步（源码反硬编码门禁＋交接文档章节编号机检），两入口与 ci.yml 同样三处同步；「同一命令链、逐条对齐」不变量不变，共享实现清单新增 `tools/srclint/anti_hardcode.py`、`tools/doclint/handoff_numbering.py`（两入口共用同一 Python 实现）。
>
> **2026-12-02 再续校订**：prototype gate 命令链当日再扩展为 build→validate→verify_output→anchor_check→**design_audit**→zero_drift 六步（设计契约机检，原型设计审计批产物），bash／PS 两入口与 ci.yml prototype job 三处同批同步；「同一命令链、逐条对齐」不变量不变，新校验逻辑为单一 Python 实现（`product/prototypes/tools/design_audit.py`），未在入口复制。审计结论见 `handoffs/原型设计审计-design-audit.md`。

## 1. 任务目标

BASE-04 遗留项：证据流水线此前仅有 bash 单入口（`scripts/verify-all.sh`），Windows 本机复探不便。本批交付 PowerShell 平行入口 `scripts/verify-all.ps1`，与 bash 入口**命令逐条对齐、证据契约一致**；同时把两处重复实现（零漂移指纹逻辑、证据摘要写入）提取为共享脚本，杜绝两入口漂移。范围边界不变：MySQL 真库数据门禁、契约对面、CI 平台与浏览器端到端仍依赖 BASE-02 与 Q-12。

## 2. 完成范围

- 新增 `scripts/verify-all.ps1`：四类本地门禁（docs／prototype＋零漂移／frontend／backend）与 bash 入口同一命令链；`cd /d` 固定仓库根（与 bash 的 `( cd "$REPO_ROOT" && ... )` 对应）；gate 输出经 cmd 分组重定向落 `.evidence/run-<UTC>/<gate>.log`；任一 gate 失败即写 FAIL 摘要并以退出码 1 阻断。
- 新增 `product/prototypes/tools/zero_drift.py`：连续两次全量重建 sha256 快照比对（原 bash heredoc 逻辑提取），两入口共用。
- 新增 `scripts/evidence_summary.py`：summary.md/summary.json 单一写入器，字段与重构前 bash 产物完全一致，两入口共用。
- `scripts/verify-all.sh` 重构：gate_prototype 改调 `zero_drift.py`、write_summary 改调 `evidence_summary.py`，删除两处 heredoc 重复实现。
- 文档同步：README 验证节补 PowerShell 入口与共享化说明；实施计划 BASE-04 状态行与 2026-12-02 复核记录补双入口。

## 3. 关键改动与决策

1. **单一实现优先于入口自治**：零漂移指纹与证据摘要若在两入口各写一份，必然漂移。按「存在多处重复逻辑才统一」的口径，提取两个共享脚本；bash 入口同步重构（不兼容旧 heredoc 实现，直接替换）。
2. **PS 5.1 脚本必须带 UTF-8 BOM**：无 BOM 时 PS 5.1 按系统 ANSI 代码页（cp936）解码脚本文件，中文注释被乱码化的同时吞掉 5 个换行符（解码后 LF 91→86），造成函数括号解析错位（ParseFile 报「缺少右}」）。加 BOM 后 ParseFile 0 错误。这是本机 PS 5.1 的硬约束，后续所有 .ps1 交付必须带 BOM。
3. **日志编码确定化**：python 在重定向时默认按 locale（cp936）写流，与 bash 入口（UTF-8）不一致；脚本内置 `PYTHONUTF8=1`／`PYTHONIOENCODING=utf-8`，使两入口 `<gate>.log` 字节语义一致（供 CI 按 UTF-8 消费）；回显读取显式 `-Encoding UTF8`。
4. **不操纵 `[Console]::OutputEncoding`**：实测强制 UTF-8 会造成控制台主机往返转码损坏字符（乱字U+9352类）；PS 5.1 默认行为（交互控制台按代码页正确渲染、重定向时 UTF-16LE+BOM 自描述）即可接受。控制台末行中文在本工具管道捕获路径下的显示乱码为捕获层假象，不影响证据文件（恒为 UTF-8）。
5. **cmd 分组重定向**：每个 gate 一条 `(... && ... && ...) > log 2>&1` 命令链，`&&` 语义与 bash 一致，退出码取末次失败命令，与 bash 入口的阻断语义相同。
6. **不新增公共契约/抽象**：两个共享脚本均为既有逻辑搬迁，无新依赖、无配置文件。

## 4. 验证方式及结果

| 验证 | 命令／操作 | 结果 |
|---|---|---|
| bash 重构回归 | `bash scripts/verify-all.sh` | 四 gate PASS，证据 `run-20261201T192655Z`；零漂移 125 文件 NONE；summary 字段与重构前一致 |
| PS 全量 | `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\verify-all.ps1` | 四 gate PASS，退出码 0，证据 `run-20261201T193206Z`（工作目录修复前首跑暴露相对路径缺陷，即行修复）；复跑 `run-20261201T193749Z` PASS |
| 证据契约一致 | 两入口 summary.md/summary.json 对比 | 字段集、判定映射（rc→PASS/FAIL）、边界声明一致；docs.log 为合法 UTF-8 |
| PS 反例阻断 | 删 FR-M29 行后跑 PS 入口 | docs FAIL（requirement counts mismatch FR:28）→流水线阻断、退出码 1、FAIL 证据 `run-20261201T194331Z`（summary 判定 FAIL、gates rc=1、后续 gate 未跑）；`git checkout` 恢复后文档门禁 PASS、git status 干净 |
| 编码根因 | AST ParseFile＋字节dump | 无 BOM PS 5.1 按 cp936 解码吞换行（复现并定位）；子进程重定向 stdout 为 UTF-16LE+BOM（证实捕获层乱码为显示假象） |

## 5. 已知限制或风险

- **仅覆盖本地四门禁＋原型零漂移**：MySQL 真库数据验收、契约对面（需前后端双边切片）、CI 平台（Q-12 未裁，Gitee 远端不触发 GitHub Actions）、浏览器端到端均未覆盖——BASE-04 不得据此标完整完成。
- PS 入口的 backend gate 经 cmd 调 `mvnw`（解析 mvnw.cmd），依赖 dev-env.ps1 注入的 JAVA_HOME/MAVEN_HOME 环境变量传递；新机器首次需按 BASE-03 文档准备工具链。
- 控制台 stdout 在重定向/管道时为 UTF-16LE（PS 5.1 默认），消费方需 BOM 识别；证据文件不受影响。
- 后续新增 .ps1 脚本必须带 UTF-8 BOM，否则重蹈本轮解析错位。

## 6. 未完成事项

- BASE-04 完整验收：MySQL 真库门禁、契约测试流水线、CI 平台接入（Q-12）、浏览器端到端证据——均待 BASE-02。
- CI 平台裁定后，将双入口的同一 commands 搬入流水线定义（与 `.github/workflows/ci.yml` 四 job 对齐的口径不变）。
- 业务侧：BASE-02 外部依赖 8 项申请单落实（`handoffs/BASE-02-外部依赖申请清单.md`）。

## 7. 后续接手所需上下文

- 入口：`bash scripts/verify-all.sh` 或 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\verify-all.ps1`；证据在 `.evidence/run-<UTC>/`（summary.md 人读／summary.json 机读）。
- 共享实现：`product/prototypes/tools/zero_drift.py`（指纹）与 `scripts/evidence_summary.py`（摘要）——改口径只改一处，两入口自动一致；勿在入口脚本里复制逻辑。
- 本机 PS 5.1 约束：.ps1 必须 UTF-8 BOM；python 输出编码由入口内置 PYTHONUTF8=1 统一，勿移除。
- BASE-04 在实施计划中的状态仍为「进行中（部分交付）」，完整就绪以 MySQL 真库／契约／CI／浏览器四项补齐为准；工程侧当前唯一主线阻塞＝BASE-02 外部资源。