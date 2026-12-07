# 设计索引分册 · 管理轮域（design-index）

| 文档版本 | v1.0（2026-12-07 自母索引拆分） | 文档状态 | 评审稿 | 母文件 | product/design-docs/design-index.md |

> 本文件为 `product/design-docs/design-index.md` 的分册（AGENTS 硬规则 22 按域簇拆分）；随 build.py 重新生成。
> 指针：本文件为分册，职责矩阵见 `product/design-docs/README.md`（见该索引的分册登记；母文件指针同）。

## 逐页规格（24 行）
| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 30 | m06-01-charter.html | 立项单 | /charter | M06 需求与设计 | 1 | form | P0 | C1 | 开/403 仅立项角色/链 |  |  | 立项单：表单＋状态机（草稿→已激活）；激活后可挂需求 |
| 31 | m06-02-charter-milestones.html | 合同里程碑 | /charter/milestones | M06 需求与设计 | 2 | timeline | P1 | C2 | 开/403/链 mock |  |  | 合同里程碑：时间轴＋抽屉（金额/日期最小集）；复用 M08 日程件 |
| 32 | m06-03-charter-stakeholders.html | 干系人 | /charter/stakeholders | M06 需求与设计 | 3 | list | P1 | C3 | 开/403/链 |  |  | 干系人：影响度标签列表＋模板导入（可被后续通知/验收引用） |
| 33 | m06-04-requirements.html | 需求池 | /requirements | M06 需求与设计 | 4 | list | P0 | D1 | 开/403/链带需求 id | ★ |  | 需求池：列表＋详情抽屉＋定级流转（5 态机）；被基线/用例/缺陷引用时禁删 |
| 34 | m06-05-requirements-review.html | 需求评审 | 同域 review tab | M06 需求与设计 | 5 | detail | P0 | E1 | 开/403/链 mock（默认） |  |  | 需求评审：评审记录＋结论（驳回必填意见） |
| 35 | m06-06-requirements-baseline.html | 需求基线 | 同域 baseline tab | M06 需求与设计 | 6 | detail | P0 | D3 | 开/403/链 mock（默认） |  |  | REQ 域基线快照＋变更单入口（fail-closed）；基线后修改留痕可对比 |
| 36 | m06-07-design-reviews.html | 设计评审 | /design/reviews | M06 需求与设计 | 7 | list | P0 | E1 | 开/403/链 mock（默认） |  |  | 设计评审：评审单＋意见抽屉；驳回无意见→前端拦截 |
| 37 | m06-08-design-baseline.html | 设计基线 | 同域 baseline tab | M06 需求与设计 | 8 | detail | P0 | E2 | 开/403/链 mock（默认） |  |  | DSN 域基线状态机（PENDING→APPROVED）＋409 禁改 |
| 38 | m06-09-review-comments.html | 评审意见 | 嵌入评审详情 | M06 需求与设计 | 9 | detail | P1 | E1 | 开/403/链 mock（默认） |  |  | 评审意见：只增不删＋resolved 标记（嵌入评审详情的原型独立深链页） |
| 39 | m07-01-release-checks.html | 发布检查单 | /release/checks | M07 发布与验收 | 1 | custom | P0 | M1 | 开/403/链 mock（默认） | ★ |  | 发布检查单：逐项确认＋放行动作；未全勾禁放行（门禁件） |
| 40 | m07-02-release-orders.html | 发布单 | /release/orders | M07 发布与验收 | 2 | list | P0 | M1（放行产物） | 开/403/链 mock（默认） |  |  | 发布单：状态机＋遗留缺陷清单挂入（消费 M11） |
| 41 | m07-03-acceptance.html | 验收单 | /acceptance | M07 发布与验收 | 3 | custom | P0 | M2/M3 | 开/403/链 mock（默认） |  |  | 验收单：N:M 挂需求＋逐项签收；客户方角色专用视图（登录只见本页） |
| 42 | m07-04-risks.html | 风险台账 | /risks | M07 发布与验收 | 4 | list | P1 | M4 | 开/403/链 mock（默认） |  |  | 风险台账：登记＋升级流（升级为值班事件走 M17） |
| 43 | m07-05-changes.html | 变更单 | /changes | M07 发布与验收 | 5 | form | P0 | M5 | 开/403/链 mock（默认） |  |  | 变更单：变更登记＋批退必填意见；未审批禁归档 |
| 44 | m08-01-board.html | 项目看板 | /board | M08 计划与协作 | 1 | custom | P1 | F1 | 开/403/链 mock（默认） | ★ |  | 项目看板：阶段列＋卡片拖拽＋泳道（自定义阶段/归档） |
| 45 | m08-02-board-card.html | 卡片详情 | /board/cards/:cardId | M08 计划与协作 | 2 | detail | P1 | F1 | 开/403/链 mock（默认） |  |  | 卡片详情抽屉：评论/活动/工时/关联 |
| 46 | m08-03-schedule.html | 日程 | /board/schedule | M08 计划与协作 | 3 | custom | P1 | F3 | 开/403/链 mock（默认） |  |  | 日程：日历视图＋计划块（复用里程碑/会议） |
| 47 | m08-04-notes.html | 便签与收纳盒 | /board/notes | M08 计划与协作 | 4 | list | P1 | F4 | 开/403/链 mock（默认） |  |  | 便签与收纳盒：便签墙＋盒子分组（pm_note，可归类检索） |
| 48 | m08-05-canvas.html | 画布 | /board/canvas | M08 计划与协作 | 5 | list | P1 | F4 | 开/403/链 mock（默认） |  |  | 画布：白板只读留存【范围待确认】 |
| 49 | m08-06-meetings.html | 会议与纪要 | /board/meetings | M08 计划与协作 | 6 | form | P1 | F3 | 开/403/链 mock（默认） |  |  | 会议与纪要：会议＋纪要（会议可关联纪要） |
| 50 | m08-07-daily.html | 工作汇报 | /board/daily | M08 计划与协作 | 7 | form | P1 | F6 | 开/403/链 mock（默认） |  |  | 工作汇报：日报/周报填报＋汇总（可沉淀为报告/复盘输入） |
| 51 | m08-08-iterations-progress.html | 迭代进度 | /plan/iterations-progress | M08 计划与协作 | 8 | list | P1 | F2/F5 | 开/403/链 mock（默认） |  |  | 迭代进度：迭代燃尽＋工时登记（合并 lifecycle 迭代工时视图） |
| 52 | m08-09-plan-phases.html | 计划与阶段 | /plan/phases | M08 计划与协作 | 9 | list | P1 | F2 | 开/403/链 mock（默认） |  |  | 计划与阶段：阶段计划＋检查项 |
| 53 | m08-10-board-share.html | 分享 | /board/share | M08 计划与协作 | 10 | form | P2 | —（F1 衍生） | 开/403/链 mock（默认） |  |  | 分享：匿名分享链接（短效可撤令牌，同构 M12 文档令牌） |
