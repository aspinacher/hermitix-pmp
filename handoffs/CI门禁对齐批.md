# CI 门禁对齐批（第三入口与本地双入口同构）

- 日期：2026-12-06
- 类型：批次交接（CI 对齐＋全量回归）
- 触发：用户连续「继续」——测试机仍不可达（每轮探测），转向不依赖远端的门禁体系收口。

## 1. 发现的问题

`.github/workflows/ci.yml` 停留在旧门禁序列：2026-12-05 当日新增的 4 个门禁**从未进 CI**——`standards_audit.py`（GB/T 8567/9385/DDD 64 检查点）、`requirement_quality.py`（9385 需求歧义）、`page_quality.py`（四模板完备度）、`semantic_audit.py`（A-A-A/mock 语义）。后果：本地双入口拦得住的问题，CI 拦不住——「三入口同构」名不副实。

## 2. 修复

1. `deliverables` job 补两步：`standards_audit.py`＋`requirement_quality.py`（本地 docs gate 七步对齐）；
2. `prototype` job 补两步：`page_quality.py`＋`semantic_audit.py`（本地 prototype gate 八步对齐）；
3. 全局 env 补 `PYTHONUTF8=1`（与 verify-all.ps1 日志编码口径一致，防 GH runner locale 差异）；
4. 修复后 CI 引用门禁清单与本地双入口逐项一致（delivery_gate／anti_hardcode／handoff_numbering／handoff_index --check／dgate／standards_audit／requirement_quality ＋ build／validate／verify_output／anchor_check／design_audit／page_quality／semantic_audit／zero_drift ＋ npm ci/verify、./mvnw）；
5. CI 结构自检：四个 job 的 step 均含 run/uses（9/10/4/5）、无制表符、无奇数列缩进。

## 3. 验证

本地 12 项门禁全量回归 **ALL PASS**（build 122/122、page_quality 122/122、semantic_audit 122 页、zero_drift 126 NONE、delivery_gate docs=10 xref=0）；证据 run-20261206T003000Z。CI 自身执行待下次 push 触发（GH Actions 在线执行，本地无法复跑——如实登记）。

## 4. 门禁体系现状（三入口同构，全部有据）

| 层 | docs gate（7 工具） | prototype gate（8 工具） | frontend | backend |
|---|---|---|---|---|
| bash 入口 | ✅ 实测 PASS | ✅ 实测 PASS | ✅ | ✅ |
| PowerShell 入口 | ✅ 实测 PASS | ✅ 实测 PASS | ✅ | ✅ |
| CI（ubuntu） | ✅ 序列对齐 | ✅ 序列对齐 | ✅ npm ci＋verify | ✅ ./mvnw |

## 5. 遗留（不变）

- 测试机 `10.110.120.10` 不可达（呈报已发）：prune 实测／新 Dockerfile 构建实测／compose 深解析三项待恢复；
- CI 实跑待下次 push 触发 GitHub Actions。

