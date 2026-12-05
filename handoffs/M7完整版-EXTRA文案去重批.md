# M7 完整版——EXTRA 文案与需求验收点重复清零批

- 日期：2026-12-05
- 类型：批次交接（原型规格文案去重，M7 完整版）
- 上游依据：用户 2026-12-05 令「完全重构」＋「明知道有问题还留着给我决策是什么意思」——M4/M7 不再问范围，直接执行；M4 已于上批完成（需求 §11 历史条目迁出）
- 纪律：EXTRA 文案只作演示说明与走查提示；验收条文真源＝需求文档对应 FR（manifest fp 锚点），不复述、不扩展（design-docs/README.md 治理规则第 5 条）

## 1. 完成范围

对 6 个 spec_f*.py 的 EXTRA 契约逐页处理：首轮机检（`python .tmp/m7_scan.py` 口径：FR 验收点分片与 EXTRA purpose/banner 逐字包含比对）发现 **43 页 51 处**复述；逐页改写为「演示口径＋规则真源指针」句式，保留页面演示信息，验收条文改为 '规则真源＝需求 FR-Mxx 验收点（不在此复述）'。复扫 **0 处**。

## 2. 关键决策

1. 改写不删信息：每页 banner 的演示性内容（走查提示、数据面说明、UI 行为描述）全部保留，只把验收条文替换为指针，防走查时丢失上下文；
2. 条件范围行（m18-01）同样处理：条件包门控措辞改为指针句式，范围事实仍可见；
3. m01-20-portfolio 的 purpose 含验收片段的同步改写（purpose 字段也纳入纪律，非只 banner）。

## 3. 验证

- 复扫 0 复述；6 个 spec 文件 py_compile 全过；build 122/122 PASS；
- **14 项门禁全 PASS**（docs 七步含 delivery_gate docs=10／standards_audit 64 检查点／requirement_quality；prototype 七步含 page_quality 122/122、anchor_check 30 FR 全锚、design_audit 分壳全覆盖、零漂移 126 NONE）；
- 前端 tsc/vitest/vite rc=0；backend Maven 预热＋实测 rc=0（已知首调怪僻两步法，日志留双 rc）；
- 证据：`.evidence/run-20261205T095200Z/`（summary PASS）。

## 4. 过程教训（本批实操）

1. Python 改写含 CRLF 的文件时用 `io.open(newline="")` 读写一度产生字符级损坏（stutus/uctions 类乱码）——已用 git 恢复后改 JSON 数据文件驱动替换（`.tmp/m7_repl.json`＋小型 apply 脚本），并逐文件语法校验＋复扫验证；
2. harness 的 pwsh 循环内 `$LASTEXITCODE` 经管道后不可靠（全军 FAIL 误报）——改为逐 gate 独立调用读 exitCode，实测全 PASS。教训已入当日记忆。

## 5. 遗留

- 原型 banner/purpose 与需求验收点的「语义级」重复（非同字面）未做逐条人判——纪律已立（README 第 5 条），后续新增页由 page_quality＋评审承接；
- M4/M7 至此均完成；GB/T 后置件（测试分析报告等）按矩阵触发条件到期建立。

