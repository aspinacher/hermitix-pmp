# 设计索引 · 全量页面清单（design-index）

> 版本：v1.1 ｜ 2026-12-01 ｜ 由 `python tools/build.py` 从 manifest.py＋spec_f1..f6.py 自动生成，勿手改

> 口径：页面清单逐域实数相加 **127 行** − 跨域共页 **5 行**（M02/M03 审计日志 1；M14/M15 共 4）＝ **122 个物理页**。

> FP 勾稽：全部物理页均有 FP 锚点或归口登记，无待挂缺口。


## 逐页规格（127 行照录）

| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1 | m01-01-login.html | 登录 | /login | M01 平台壳与认证 | 1 | custom | P0 | A1 | 403→登录页/链带 redirect | ★ |  | 口令＋TOTP 双因素登录入口；成功后回跳来源页（403→登录/链带 redirect） |
| 2 | m01-02-sso-callback.html | 单点登录 | /sso/callback | M01 平台壳与认证 | 2 | custom | P0 | A1 | 开/403/链 mock（默认） |  |  | OIDC/SSO 回调落地；校验通过后进入首页（登录落地页） |
| 3 | m01-03-login-providers.html | 登录来源管理 | /settings/login-providers | M01 平台壳与认证 | 3 | form | P2 | B4 | 开/403/链 mock（默认） |  |  | 登录来源渠道 CRUD＋连接测试（测试连通后方可启用） |
| 4 | m01-04-profile.html | 个人中心 | /me/{profile,password,totp} | M01 平台壳与认证 | 4 | form | P2 | A2 | 开/403/链 mock（默认） |  |  | 个人中心：资料/改密/双因素（TOTP）三项自助生效 |
| 5 | m01-05-projects.html | 项目管理 | /projects | M01 平台壳与认证 | 5 | custom | P0 | B1 | 条目裁剪（非成员不见） | ★ |  | 项目管理：组织维度列表＋创建；非成员不见条目（条目裁剪） |
| 6 | m01-06-space-shell.html | 项目空间 | /p/:spaceId 壳 | M01 平台壳与认证 | 6 | custom | P0 | B1 | 非成员 403 不泄露/链 spaceId+tab | ★ |  | 项目空间壳：二级菜单＝各业务域；面包屑＋空间切换器；非成员 403 不泄露 |
| 7 | m01-07-members.html | 项目成员 | /p/:spaceId/members | M01 平台壳与认证 | 7 | list | P0 | B2 | 开/403/链 mock（默认） |  |  | 项目成员增删＋角色分配（经 M02 权限点即时生效） |
| 8 | m01-08-iterations.html | 迭代管理 | /p/:spaceId/iterations | M01 平台壳与认证 | 8 | list | P1 | F2 | 开/403/链 mock（默认） |  |  | 迭代 CRUD（业务归 M08 登录面）；空间内迭代建档 |
| 9 | m01-09-notifications.html | 消息中心 | /w/notifications | M01 平台壳与认证 | 9 | custom | P1 | A3 | 开/403/链 mock（默认） | ★ |  | 消息中心：站内消息＋投递记录合并（me_message＋M03 投递记录） |
| 10 | m01-10-upload.html | 上传 | —（通用组件） | M01 平台壳与认证 | 10 | custom | P2 | A4 | token 失效 404 |  |  | 上传通用组件：统一附件契约（file_key）；token 失效 404 |
| 11 | m01-11-system-info.html | 系统信息 | /settings/system-info | M01 平台壳与认证 | 11 | list | P1 | —（壳件） | 开/403/链 mock（默认） |  |  | 系统信息：版本/健康/引擎与 DB 状态（壳件只读） |
| 12 | m01-12-system-config.html | 系统配置 | /settings/config | M01 平台壳与认证 | 12 | form | P2 | B7 | 开/403/链 mock（默认） |  |  | 系统配置读写＋schema 检视（越界被 schema 拒绝） |
| 13 | m01-13-scheduler.html | 定时任务 | /settings/scheduler | M01 平台壳与认证 | 13 | list | P1 | B7 | 开/403/链 mock（默认） |  |  | 定时任务：列表/启停/触发（触发有执行记录） |
| 14 | m01-14-text-overrides.html | 文案覆盖 | /settings/text-overrides | M01 平台壳与认证 | 14 | form | P2 | B7 | 开/403/链 mock（默认） |  |  | 文案键覆盖/导出（前端文案运行时覆盖） |
| 15 | m01-15-plugins.html | 插件管理 | /settings/plugins | M01 平台壳与认证 | 15 | custom | P2 | B5 | 开/403/链 mock（默认） | ★ |  | 插件管理：15 插件启停/详情（api/菜单/权限/前端检视） |
| 16 | m01-16-layout.html | 布局方案 | /settings/layout | M01 平台壳与认证 | 16 | form | P2 | B6 | 开/403/链 mock（默认） |  |  | 布局方案：CRUD/activate/duplicate |
| 17 | m01-17-menu-config.html | 菜单调优 | /settings/menu-config | M01 平台壳与认证 | 17 | form | P2 | B6 | 开/403/链 mock（默认） |  |  | 菜单树 GET·PUT·reset（reset 可回退） |
| 18 | m01-18-topology.html | 拓扑 | /settings/topology | M01 平台壳与认证 | 18 | list | P1 | —（壳件） | 开/403/链 mock（默认） |  |  | 部署拓扑只读视图（壳件） |
| 19 | m01-19-dashboard.html | 仪表盘 | /w/dashboard | M01 平台壳与认证 | 19 | custom | P1 | —（聚合） | 开/403/链 mock（默认） | ★ |  | 工作台仪表盘：待办/项目/告警入口卡＋计划口径汇总（无执行证据置灰，FR-M09）＋面板布局自定义编辑态演示（FR-M30，契约 page-layout-spec §7）（聚合壳件） |
| 20 | m01-20-portfolio.html | 项目组合总览 | /portfolio | M01 平台壳与认证 | 20 | custom | P1 | FR-M27（横切新增） | 开/403/链 mock（默认） |  |  | 项目组合总览（管理端 T4）：PM 视角跨项目阶段/待审批数/开放风险数/最近发布状态；承载 FR-M27，投影与鉴权规则以需求验收点为准（不在此复述） |
| 21 | m01-21-approvals.html | 我的审批 | /approvals | M01 平台壳与认证 | 21 | list | P0 | FR-M28（横切新增） | 开/403/链 mock（默认） |  |  | 我的审批（FR-M28，管理端 T1）：跨域汇总立项/变更/发布放行待审批事项，通过/驳回（必填意见）并留痕；审批不替代执行证据、不改写工具轮执行记录。 |
| 22 | m01-22-home.html | 首页 | /w/home | M01 平台壳与认证 | 22 | custom | P0 | —（聚合） | 开/403/链 mock（默认） |  |  | 登录落地首页：persona §3 六人群矩阵主链入口＋跨域个人待办一屏；fail-closed 权限过滤（FR-M02）；与 m01-19 分工——首页＝个人工作入口、仪表盘＝度量汇总；布局自定义演示见 m01-19（FR-M30）。 |
| 23 | m02-01-roles.html | 角色管理 | /settings/roles | M02 权限与策略 | 1 | list | P0 | B2 | 开/403/链 mock（默认） |  |  | 角色 CRUD＋权限点分配（动作×范围；合并原 ProjectRoleRoutes＋rbac） |
| 24 | m02-02-permissions.html | 权限点目录 | /settings/permissions | M02 权限与策略 | 2 | custom | P0 | B3 | 开/403/链 mock（默认） | ★ |  | 权限点目录：全量只读＋检索（按模块命名空间分组；目录真源归一） |
| 25 | m02-03-my-permissions.html | 我的权限 | /settings/my-permissions | M02 权限与策略 | 3 | form | P1 | B3 | 开—本人/链 |  |  | 我的权限自证视图：当前账号生效权限与目录一致 |
| 26 | m02-04-policy.html | 策略配置 | /settings/policy | M02 权限与策略 | 4 | form | P0 | FR-M29（横切新增） | 开/403/链 mock（默认） |  |  | 策略档/规则 CRUD（pm_policy_*：时间窗口/IP 段/频次限制；FR-M29 横切新增） |
| 27 | m02-05-policy-violations.html | 违例留痕 | /settings/policy/violations | M02 权限与策略 | 5 | list | P1 | FR-M29（横切新增） | 开/403/链 mock（默认） |  |  | 违例留痕查询（策略命中记录；FR-M29 横切新增） |
| 28 | （共页）　↳m03-01-audit | 审计日志 | /settings/audit | M02 权限与策略 | 6 | list | （共页） | B9（共页挂注） | 开/403/链 mock（默认） |  | 共页 | M02/M03 共页：域册双列实数，物理页归 M03 建图 |
| 29 | m03-01-audit.html | 审计日志 | /settings/audit | M03 审计 | 1 | monitor | P1 | B9 | 开/403/链 mock（默认） | ★ |  | 审计日志：请求级留痕（username/module/action/uri/ip/success/duration）查询＋导出 |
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
| 54 | m09-01-plans.html | 计划制订 | /plans | M09 测试计划 | 1 | form | P1 | G6★ | 开/403/链 mock（默认） | ★ |  | 测试计划制订页：计划 CRUD＋范围挂载（用例/迭代）＋状态机（草稿→激活→归档），承载 plan 读写面。 |
| 55 | m09-02-plans-executions.html | 计划执行跟踪 | /plans/executions | M09 测试计划 | 2 | list | P0 | G6★ | 开/403/链 mock（默认） |  |  | 计划执行跟踪页：执行记录＋排期/实际偏差视图＋hook 触发日志，执行完成事件供报告中心与看板消费。 |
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
| 67 | m11-01-defects.html | 缺陷台账 | /defects | M11 缺陷 | 1 | list | P0 | L1 | 开/403/链 mock（默认） | ★ |  | 缺陷台账：列表＋详情抽屉，状态机待确认→修复中→待验证→关闭，转缺陷与遗留清单的汇总源。 |
| 68 | m11-02-defect-flow.html | 缺陷流转 | 详情内流转条 | M11 缺陷 | 2 | detail | P0 | L2 | 开/403/链 mock（默认） |  |  | 缺陷流转：详情内流转条，流转＋驳回必填意见＋附件，非法跃迁 409（M10_STATE_ILLEGAL）拦截。 |
| 69 | m11-03-defect-convert.html | 一键转缺陷 | 来源页动作（用例执行/值班事件） | M11 缺陷 | 3 | custom | P0 | L6 | 开/403/链 mock（默认） |  |  | 一键转缺陷：来源页动作（用例执行/值班事件），从执行失败/事件预填＋带现场证据（截图/日志 file_key）。 |
| 70 | m11-04-defect-links.html | 缺陷关联 | 详情关联面板 | M11 缺陷 | 4 | detail | P0 | L3 | 开/403/链 mock（默认） |  |  | 缺陷关联：详情关联面板，挂需求/用例/发布单，双向互见；跨模块目标禁 DB FK、应用层校验＋孤儿扫描。 |
| 71 | m11-05-defect-stats.html | 缺陷统计 | /defects/stats | M11 缺陷 | 5 | list | P1 | L4 | 开/403/链 mock（默认） |  |  | 缺陷统计：按状态/类型/严重度图表（复用报告域图表件，M12/M14 同源）。 |
| 72 | m11-06-defect-categories.html | 类型配置 | /defects/categories | M11 缺陷 | 6 | form | P2 | L4 | 开/403/链 mock（默认） |  |  | 缺陷类型配置：类型 CRUD（defect_category），名称唯一（uk_名称），台账筛选值来源。 |
| 73 | m11-07-defect-legacy.html | 遗留清单 | 发布单挂入视图 | M11 缺陷 | 7 | list | P1 | —（M1 衍生） | 开/403/链 mock（默认） |  |  | 遗留清单：某发布版本未关闭缺陷聚合，发布单挂入视图（M1 衍生），随发布单归档。 |
| 74 | m12-01-datasets.html | 测试数据集 | /datasets | M12 数据与知识 | 1 | custom | P1 | K2 | 开/403/链 mock（默认） | ★ |  | CSV/Excel 数据集登记与取值池管理：claim/release 领取释放，lease 租约过期倒计时。 |
| 75 | m12-02-dataset-claims.html | 取值记录 | 同域 claims tab | M12 数据与知识 | 2 | list | P1 | K3 | 开/403/链 mock（默认） |  |  | 取值池租约台账，记录谁、何时、领取了哪种数据集，lease 到期自动释放。 |
| 76 | m12-03-docs.html | 项目文档 | /docs | M12 数据与知识 | 3 | list | P1 | N1 | 开/403/链 mock（默认） | ★ |  | 项目文档树与在线编辑器，每次编辑生成原子版本，个人文档并入项目树默认折叠。 |
| 77 | m12-04-doc-versions.html | 文档版本 | 同域 versions tab | M12 数据与知识 | 4 | detail | P1 | N1 | 开/403/链 mock（默认） |  |  | 文档原子版本列表，版本 diff 对比视图与历史版本恢复留痕。 |
| 78 | m12-05-doc-share.html | 文档分享 | 同域 share tab | M12 数据与知识 | 5 | detail | P2 | N1 | 开（token 有效）/失效 404/链 mock |  |  | 文档匿名分享链接管理：短效可撤令牌，过期或撤销后外链访问失效。 |
| 79 | m12-06-knowledge.html | 知识条目 | /knowledge | M12 数据与知识 | 6 | list | P1 | N2 | 开/403/链 mock（默认） |  |  | 知识条目新建、编辑与点赞，沉淀团队测试与运维经验。 |
| 80 | m12-07-reports.html | 报告中心 | /reports | M12 数据与知识 | 7 | list | P1 | N3 | 开/403/链 mock（默认） | ★ |  | 测试报告统一列表，挂接模板生成，用例结果归入报告详情。 |
| 81 | m12-08-report-templates.html | 报告模板 | /reports/templates | M12 数据与知识 | 8 | form | P2 | N3 | 开/403/链 mock（默认） |  |  | 报告模板 CRUD：模板名称、适用范围与报表页眉配置。 |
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
| 92 | m14-01-exec-nodes.html | 执行机节点 | /exec/nodes | M14 制品与引擎 | 1 | list | P1 | I1 | 开/403/链 mock（默认） | ★ |  | 执行机节点接入管理与租约监控：注册/心跳/上下线/维护七动作，WS 15s 未心跳判失联置 degraded |
| 93 | m14-02-node-installs.html | 节点装机 | 节点详情 installs tab | M14 制品与引擎 | 2 | detail | P2 | I1 | 开/403/链 mock（默认） | ★ |  | 节点维度装机管理：引擎安装/部署/版本对账四动作，版本握手失败 409 专用对话框提示 |
| 94 | m14-03-exec-agents.html | 机器通道 | /exec/agents | M14 制品与引擎 | 3 | monitor | P1 | H3 | 开/403/链 mock（默认） |  |  | 机器指令通道只读监控：指令下发与回执 claim/result 双列对账，缺失回执高亮待追 |
| 95 | m14-04-exec-tasks.html | 任务队列 | /exec/tasks | M14 制品与引擎 | 4 | list | P0 | H3 | 开/403/链 mock（默认） | ★ |  | 执行任务队列领取与跟踪：领取/进度/报告三动作，失败任务自动回队列重派提示 |
| 96 | m14-06-artifacts.html | 制品库 | /exec/artifacts | M14 制品与引擎 | 6 | list | P1 | I2 | 开/403/链 mock（默认） |  |  | 制品库统一管理：分类目录与制品引用记录查询，支持下载与公开令牌访问 |
| 97 | m14-07-artifact-tokens.html | 公开令牌 | /exec/artifacts/tokens | M14 制品与引擎 | 7 | form | P2 | I2 | 开/403/链 mock（默认） |  |  | 制品公开令牌签发与吊销：secret 只显一次并遮罩，失效 410 引导重新签发 |
| 98 | （共页）　↳m14-01-exec-nodes | 执行机节点 | /exec/nodes | M15 执行机与调度 | 1 | list | （共页） | I1 | 开/403/链 mock |  | 共页 | executor 前端包整族平入；M14/M15 共页（域册双列实数） |
| 99 | （共页）　↳m14-02-node-installs | 节点装机 | 节点详情 installs tab | M15 执行机与调度 | 2 | list | （共页） | I1 | 开/403/链 mock |  | 共页 | 合并（自 ops engine-installs）；共页 |
| 100 | （共页）　↳m14-03-exec-agents | 机器通道 | /exec/agents | M15 执行机与调度 | 3 | list | （共页） | H3 | 开/403/链 mock |  | 共页 | 合并（自 ops/agent claim-result）；共页 |
| 101 | （共页）　↳m14-04-exec-tasks | 任务队列 | /exec/tasks | M15 执行机与调度 | 4 | list | （共页） | H3 | 开/403/链 mock |  | 共页 | 合并（自 spec-performance executions claim）；共页 |
| 102 | m16-01-mock-instances.html | Mock 实例 | /mock/instances | M16 挡板联调 | 1 | list | P1 | J1 | 开/403/链 mock（默认） | ★ |  | 挡板实例：实例 CRUD＋status/dispatched，重复启动 409（M14_INSTANCE_ALREADY_RUNNING）拦截。 |
| 103 | m16-02-mock-rules.html | Mock 规则 | 实例详情 rules tab | M16 挡板联调 | 2 | detail | P1 | J2 | 开/403/链 mock（默认） |  |  | 挡板规则：实例详情 rules tab，规则 CRUD（{instanceId}/rules 4），匹配条件＋响应体。 |
| 104 | m16-03-mock-package.html | 交易组 | 实例详情 package tab | M16 挡板联调 | 3 | detail | P1 | J3 | 开/403/链 mock（默认） |  |  | 交易组：实例详情 package tab，package GET＋conf GET/PUT，fail-hold：保存失败保留原配置。 |
| 105 | m16-04-mock-runtimes.html | 运行态 | /mock/runtimes | M16 挡板联调 | 4 | monitor | P1 | J4 | 开/403/链 mock（默认） |  |  | 挡板运行态：mock-runtimes 只读监控，2s 轮询，实例/健康/最近活动快照。 |
| 106 | m17-01-resources.html | 资源浏览器 | /ops/resources | M17 运维值班 | 1 | list | P1 | O1 | 开/403/链 mock（默认） |  |  | K8s 类集群资源受控管理：只读 CRUD 面，破坏性动作走二次确认 |
| 107 | m17-02-pipelines.html | 编排流水线 | /ops/pipelines | M17 运维值班 | 2 | list | P1 | I3 | 开/403/链 mock（默认） |  |  | 编排流水线触发执行与运行历史管理：触发 run、历史查询与删除 |
| 108 | m17-03-pools.html | 资源池 | /ops/pools | M17 运维值班 | 3 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 资源池容量与调度维护：池节点、用量统计与 CRUD 管理 |
| 109 | m17-04-interpreters.html | 解释器 | /ops/interpreters | M17 运维值班 | 4 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 解释器登记管理：零 permission 端点显式化，补齐治理自证 |
| 110 | m17-05-device-types.html | 设备类型 | /ops/device-types | M17 运维值班 | 5 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 设备类型字典维护：零 permission 端点显式化，支撑节点与资源池分类 |
| 111 | m17-06-chaos.html | 混沌场景 | /ops/chaos | M17 运维值班 | 6 | list | P2 | O3 | 开/403/链 mock（默认） | ★ |  | 混沌演练场景管理：稳态指标与验证假设声明、故障注入、爆炸半径与中止回滚、演练记录（FR-M20 五要素） |
| 112 | m17-07-chaos-templates.html | 故障模板 | /ops/chaos/templates | M17 运维值班 | 7 | form | P2 | O3 | 开/403/链 mock（默认） |  |  | 混沌故障模板维护：故障参数定义，供场景注入引用，无模板 404 引导新建 |
| 113 | m17-09-diag-rules.html | 诊断规则 | /ops/diagnosis/rules | M17 运维值班 | 9 | form | P2 | O4 | 开/403/链 mock（默认） |  |  | 诊断规则优先级与匹配条件配置：触发自动分析，同优先级冲突 409 提示 |
| 114 | m17-10-duty.html | 值班表 | /ops/duty | M17 运维值班 | 10 | form | P2 | O5 | 开/403/链 mock（默认） |  |  | 值班排班管理：班次安排、备份值班人与轮换周期维护 |
| 115 | m17-11-events.html | 值班事件 | /ops/events | M17 运维值班 | 11 | list | P0 | O5 | 开/403/链 mock（默认） | ★ |  | 值班事件登记与流转：状态机 transition、一键转缺陷、Jira 限流等待提示 |
| 116 | m17-12-retros.html | 复盘 | /ops/retros | M17 运维值班 | 12 | form | P0 | O6 | 开/403/链 mock（默认） |  |  | 值班复盘记录：改进项沉淀与关联事件回放（表归 M07 持账） |
| 117 | m18-01-surveys.html | 问卷管理 | /surveys | M18 调研与问卷 | 1 | form | P3 | H8★ | 开/403/链 mock（默认） | ★ |  | 问卷管理（FR-M18 条件范围）：问卷 CRUD、字段编辑器与发布/回收状态机；定档纳入前不计入默认完成率。 |
| 118 | m18-02-survey-answers.html | 作答监控 | /surveys/answers | M18 调研与问卷 | 2 | list | P3 | H8★ | 开/403/链 mock（默认） |  |  | 问卷作答监控（FR-M18 条件范围）：作答列表、字段统计与导出。 |
| 119 | m04-01-channels.html | 渠道配置 | /settings/notification/channels | M04 通知与投递 | 1 | form | P2 | B9 | 开/403/链 mock（默认） | ★ |  | 邮件与 Webhook 通知渠道配置：渠道 CRUD、凭据引用、启停管理，连通测试走表单向导壳。 |
| 120 | m04-02-records.html | 投递记录 | /settings/notification/records | M04 通知与投递 | 2 | list | P1 | A3/B9 | 开/403/链 mock（默认） |  |  | 通知投递结果留痕查询：按渠道/事件/状态检索推送记录，失败记录支持重发，与消息中心互链。 |
| 121 | m04-03-rules.html | 订阅规则 | /settings/notification/rules | M04 通知与投递 | 3 | form | P2 | A3/B10★ | 开/403/链 mock（默认） |  |  | 事件×订阅者×渠道订阅矩阵配置：定义事件分发规则、静默窗口与启用状态（规则粒度升级待裁）。 |
| 122 | m05-01-clients.html | API 客户端 | /settings/integration/clients | M05 开放集成 | 1 | form | P3 | B8/L5 | 开/403/链 mock（默认） | ★ |  | 开放平台 API 客户端管理：api key 签发/吊销/轮换，secret 只显一次＋遮罩，查看最近调用情况。 |
| 123 | m05-02-webhooks.html | Webhook 订阅 | /settings/integration/webhooks | M05 开放集成 | 2 | form | P3 | B8/L5 | 开/403/链 mock（默认） |  |  | Webhook 订阅管理：订阅事件×回调 URL×签名 secret 的配置维护，密钥遮罩并可查看投递日志。 |
| 124 | m05-03-connectors.html | 外部连接器 | /settings/integration/connectors | M05 开放集成 | 3 | form | P3 | L5 | 开/403/链 mock（默认） |  |  | 外部系统同步连接配置（P2 起，首批 Jira 类）：类型/端点/凭据维护与测试连接，触发限流时尊重 Retry-After。 |
| 125 | m05-04-apis.html | 实时接口 | /settings/apis | M05 开放集成 | 4 | list | P3 | B8 | 链 |  |  | openapi.json 只读导出视图：平台实时接口清单（路径/方法/模块/公开性），支持导出与复制地址。 |
| 126 | m19-01-trace.html | 追溯矩阵 | 同域 trace tab（自 M06 迁入，T4） | M19 检索与追溯 | 1 | custom | P0 | D2/D4 | 开/403/链带筛选态 | ★ |  | 需求×用例×缺陷双向链路追溯矩阵：缺口高亮，双向跳转用例/缺陷页（rtm-matrix 承载页）。 |
| 127 | m19-02-global-search.html | 全局检索 | 顶栏（跨项目） | M19 检索与追溯 | 2 | custom | P1 | N4★ | 开（token 有效）/403/链 |  |  | 跨项目对象统一检索入口：需求/用例/缺陷/计划一框检索（P1 顶栏占位不渲染→实体化）。 |

## 统计

- 页面清单行数：127（含共页挂注 5）｜物理页：122｜代表页：33
- 版式分布：custom 21、form 34、detail 21、list 41、monitor 4、timeline 1
- 优先级分布：P0 35、P1 45、P2 36、P3 6（判据＝page-layout-spec §4 机械化规则；域级分层权威＝test-domain-layering-persona.md §2）
- FP 状态：显式锚点 113 ｜ 聚合/衍生归口 9 ｜ 待挂 FP 0（待裁决）
- 待建候选页：无

本索引随 build.py 重新生成；源事实 authority＝docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/序号转录自 19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）。
