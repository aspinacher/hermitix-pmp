# 设计索引分册 · 测试领域域（design-index）

| 文档版本 | v1.0（2026-12-07 自母索引拆分） | 文档状态 | 评审稿 | 母文件 | product/design-docs/design-index.md |

> 本文件为 `product/design-docs/design-index.md` 的分册（AGENTS 硬规则 22 按域簇拆分）；随 build.py 重新生成。
> 指针：本文件为分册，职责矩阵见 `product/design-docs/README.md`（见该索引的分册登记；母文件指针同）。

## 逐页规格（21 行）
| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 56 | m10-01-cases.html | 用例库 | /cases | M10 用例与规格 | 1 | custom | P0 | G1 | 开/403/链带 case id | ★ |  | 用例库：列表默认按评审状态分组＋详情抽屉，步骤 seq 结构化编辑器（case-steps 公共件）；批量向导与行内「一键转缺陷」为 P0 主操作（persona §4.1 功能测试高频人群）。 |
| 57 | m10-02-case-steps.html | 用例步骤 | 嵌入用例详情 | M10 用例与规格 | 2 | detail | P0 | G1 | 开/403/链 mock（默认） |  |  | 用例步骤嵌入用例详情：步骤序＋预期＋前置，重复 seq 前端拦截；编辑器为跨模块公共件。 |
| 58 | m10-03-case-review.html | 用例评审 | 同域 review tab | M10 用例与规格 | 3 | detail | P0 | G1 | 开/403/链 mock（默认） |  |  | 用例评审 tab：DRAFT→IN_REVIEW→PASS/REJECT 全流转，评审结论驱动用例状态（新增升格页）。 |
| 59 | m10-04-case-versions.html | 用例版本 | 同域 versions tab | M10 用例与规格 | 4 | detail | P0 | G1 | 开/403/链 mock（默认） |  |  | 用例版本 tab：版本 diff＋恢复留痕，diff 视图公共件同源渲染（同 M12 文档版本）。 |
| 60 | m10-05-case-coverage.html | 覆盖关联 | 用例详情关联面板 | M10 用例与规格 | 5 | detail | P0 | D4/G1 | 开/403/链 mock（默认） |  |  | 用例详情覆盖关联面板：挂同项目 APPROVED 需求，缺链定版 fail-closed 对话框且无关闭开关。 |
| 61 | m10-06-spec-automation.html | 自动化规格 | 同域 spec-automation tab | M10 用例与规格 | 6 | detail | P2 | G2 | 开/403/链 mock（默认） | ★ |  | 自动化规格 tab：框架/仓库路径/入口表单＋脚本上传（file_key），execution_kind 机器规格后端裁定；触发方式（手动/定时/事件）与 flaky 识别隔离、重试策略留痕（FR-M21）。 |
| 62 | m10-07-spec-frontend.html | 前端规格 | 同域 spec-frontend tab | M10 用例与规格 | 7 | detail | P2 | G3 | 开/403/链 mock（默认） | ★ |  | 前端规格 tab：浏览器/页面路径/视口三要素表单，合并自 spec-frontend 插件页。 |
| 63 | m10-08-spec-security.html | 安全规格 | 同域 spec-security tab | M10 用例与规格 | 8 | detail | P2 | G4 | 开/403/链 mock（默认） | ★ |  | 安全规格 tab：风险等级/检查项/依据标准，合并自 spec-security 插件页；执行证据附件管理与结果可追溯（FR-M23）。 |
| 64 | m10-09-specs-overview.html | 规格总览 | /cases/specs | M10 用例与规格 | 9 | list | P1 | —（G2/G3/G4 聚合） | 开/403/链 mock（默认） |  |  | 规格总览：自动化/前端/安全三类规格跨用例汇总视图，按 kind 筛选，聚合 G2/G3/G4。 |
| 65 | m10-10-cases-batch.html | 批量进出 | 用例页导入导出向导 | M10 用例与规格 | 10 | form | P1 | —（G1 衍生） | 开/403/链 mock（默认） |  |  | 用例批量进出向导：模板下载＋导入导出＋失败行报告，用例页公共入口（G1 衍生）。 |
| 66 | m10-11-precision.html | 精准测试覆盖映射 | /cases/precision | M10 用例与规格 | 11 | custom | P2 | FR-M24（横切新增） | 开/403/链 mock（默认） | ★ |  | 精准测试覆盖映射（FR-M24 横切新增）：用例↔代码覆盖双向映射，按变更影响向各执行域推荐最小用例集并记录采纳结果；无映射数据不生成推荐。 |
| 82 | m13-01-scenarios.html | 性能场景 | /perf/scenarios | M13 性能场景 | 1 | list | P2 | H1 | 开/403/链带 scenario id | ★ |  | 性能场景库：场景列表与详情抽屉，脚本、文件与内容同详情维护，步骤预览只读。 |
| 83 | m13-02-thread-groups.html | 线程组 | 场景详情 thread-groups tab | M13 性能场景 | 2 | detail | P2 | H1 | 开/403/链 mock（默认） |  |  | 场景线程模型配置：线程数、Ramp-Up 与循环次数等线程组参数。 |
| 84 | m13-03-exec-plan.html | 执行计划 | 场景详情 plan tab | M13 性能场景 | 3 | detail | P2 | H2 | 开/403/链 mock（默认） |  |  | 场景执行计划：计划主档、计划步骤与高级参数三件套，高级参数折叠展开。 |
| 85 | m13-04-scenes.html | 场景编排 | /perf/scenes | M13 性能场景 | 4 | list | P2 | H2 | 开/403/链 mock（默认） |  |  | 场景编排视图：perf-scenes 场景组合与 group-pressures 组压测配比编排。 |
| 86 | m13-05-executions.html | 执行记录 | /perf/executions | M13 性能场景 | 5 | list | P0 | H5 | 开/403/链 mock（默认） |  |  | 性能执行记录：触发执行、实时进度与报告入口，进度条消费回流事件。 |
| 87 | m13-06-monitor.html | 监控拓扑 | /perf/monitor | M13 性能场景 | 6 | monitor | P2 | H4 | 开/403/链 mock（默认） | ★ |  | 压测监控拓扑只读视图：拓扑节点、环境与问卷数据同页呈现。 |
| 88 | m13-07-settings.html | 压测设置 | /perf/settings | M13 性能场景 | 7 | form | P2 | —（H1/H2 全局档） | 开/403/链 mock（默认） |  |  | 压测全局设置档：默认环境、采样间隔与结果保留策略配置。 |
| 89 | m13-08-report-templates.html | 报告模板 | /perf/report-templates | M13 性能场景 | 8 | form | P2 | H6 | 开/403/链 mock（默认） |  |  | 性能报告模板 CRUD：模板名称、报告类型与默认模板设置。 |
| 90 | m13-09-reports.html | 测试报告 | /perf/reports | M13 性能场景 | 9 | list | P2 | H6 | 开/403/链 mock（默认） |  |  | 性能测试报告列表与导出，未验章标识禁默认通过色（未验不假绿）。 |
| 91 | m13-10-purposes.html | 测试目的 | /perf/purposes | M13 性能场景 | 10 | form | P2 | H7 | 开/403/链 mock（默认） |  |  | 测试目的两级管理：全局测试目的与场景级测试目的及达标目标。 |
