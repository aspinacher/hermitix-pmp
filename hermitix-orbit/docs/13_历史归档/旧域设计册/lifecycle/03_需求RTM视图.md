# 03 · 需求登记/评审/RTM 视图（lifecycle 域）

> 状态：🔨后端先行已交付 · 最后核对: 2026-11-22 · 关联：LC-03 · 模板：12_文档模板/08_功能点设计.md

## 一、用途与背景

- 实施项目的需求要有**登记簿与追溯链**：客户原话→需求条目→评审结论→下游用例/缺陷的 RTM 视图（参照：禅道「需求」、Jira Issue↔Test 覆盖、ATlassian traceability）。现状：需求散在文档与看板卡片里，无追溯。

## 二、范围

- 做：需求条目（编号 REQ-xxx/描述/优先级/状态 草稿|已评审|已实现|已验证）、评审记录（结论/参与人/日期）、**RTM 视图**（需求 ↔ 用例 ↔ 缺陷 ↔ 里程碑四向矩阵，聚合各域既有数据只读呈现）。
- 不做：需求版本 diff、用户故事地图（P2）。

## 三、页面布局与交互

- **需求列表页**：表格＝REQ 编号/标题/优先级(P0-P3)/状态/评审结论徽标/追溯计数（用例 n·缺陷 m）；行点击开抽屉。
- **需求抽屉**：描述富文本 + 评审时间线 + 追溯三栏（左需求中用例右缺陷，连线高亮缺口——无用例覆盖的需求标红）。
- **RTM 视图页**：矩阵表（行=需求，列=用例/缺陷/里程碑覆盖计数+状态点），顶部筛选（状态/优先级/覆盖率），「导出 RTM」按钮出 CSV。
- 边界：外部缺陷系统对接的缺陷按只读条目进矩阵。

## 四、表结构

- `lc_requirement`：id, project_id, code(REQ-序), title, description, priority, status(DRAFT|REVIEWED|IMPLEMENTED|VERIFIED), charter_milestone_id(可空), creator, create_time, modify_time
- `lc_requirement_review`：id, requirement_id, conclusion, participants, review_date
- RTM 视图不建表：聚合 spec 域用例（scenario↔case 关联既有表）与 defect 域（defect 需求字段）。

## 五、接口设计

| method | path | 权限 | 说明 |
|---|---|---|---|
| GET/POST | /api/v1/projects/{slug}/{workType}/requirements | lifecycle:req | 列表/新建 |
| GET/PUT/DELETE | .../requirements/{id} | lifecycle:req | 详情/改/删 |
| POST | .../requirements/{id}/reviews | lifecycle:req | 登记评审结论 |
| GET | .../rtm | lifecycle:req | RTM 矩阵（聚合查询） |
| GET | .../rtm/export | lifecycle:req | CSV 导出 |

## 六、依赖与边界

- 依赖 project 域 + 读取 spec-perf/spec-automation 用例表 + defect 表（只读聚合）。
- 边界：上游域不在时 RTM 相应列显示「无数据」，需求 CRUD 不受影响。

## 七、验收标准

- 冒烟：需求 CRUD + 评审登记 + RTM 矩阵含用例/缺陷聚合行 + 缺口标红（lifecycle 批次）。
- 单测：状态机、覆盖率计算。

## 八、变更记录

变更记录**统一登记**于 [10_项目过程/17_设计册变更记录](../../../10_项目过程/17_设计册变更记录.md)，本册不再就地追加（规范：07_协作规范/08_文档随代码走 硬规则 6——每条变更必填理由，理由不成立不登记）。
