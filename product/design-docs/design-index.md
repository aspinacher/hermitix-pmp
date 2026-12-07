# 设计索引 · 全量页面清单（design-index）

> 版本：v1.2 ｜ 2026-12-07 ｜ 由 `python tools/build.py` 从 manifest.py＋spec_f1..f6.py 自动生成，勿手改

> 口径：页面清单逐域实数相加 **127 行** − 跨域共页 **5 行**（M02/M03 审计日志 1；M14/M15 共 4）＝ **122 个物理页**。

> FP 勾稽：全部物理页均有 FP 锚点或归口登记，无待挂缺口。


## 分册指针（AGENTS 硬规则 22 按域簇拆分）

| 分册 | 覆盖域 | 行数 |
|---|---|---|
| [平台与权限域](design-index-平台与权限域-v1.md) | M01/M02/M03/M04/M05/M19 | 38 |
| [管理轮域](design-index-管理轮域-v1.md) | M06/M07/M08/M26/M27/M28 | 24 |
| [测试领域域](design-index-测试领域域-v1.md) | M10/M13/M20/M21/M22/M23/M24/M25 | 21 |
| [支撑与横切域](design-index-支撑与横切域-v1.md) | M09/M11/M12/M14/M15/M16/M17/M18/M29/M30 | 44 |

## 统计

- 页面清单行数：127（含共页挂注 5）｜物理页：122｜代表页：33
- 版式分布：custom 21、form 34、detail 21、list 41、monitor 4、timeline 1
- 优先级分布：P0 35、P1 45、P2 36、P3 6（判据＝page-layout-spec §4 机械化规则；域级分层权威＝test-domain-layering-persona.md §2）
- FP 状态：显式锚点 113 ｜ 聚合/衍生归口 9 ｜ 待挂 FP 0（待裁决）
- 待建候选页：无

本索引随 build.py 重新生成；源事实 authority＝docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/序号转录自 19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）。
