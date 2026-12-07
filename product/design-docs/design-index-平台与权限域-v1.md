# 设计索引分册 · 平台与权限域（design-index）

| 文档版本 | v1.0（2026-12-07 自母索引拆分） | 文档状态 | 评审稿 | 母文件 | product/design-docs/design-index.md |

> 本文件为 `product/design-docs/design-index.md` 的分册（AGENTS 硬规则 22 按域簇拆分）；随 build.py 重新生成。
> 指针：本文件为分册，职责矩阵见 `product/design-docs/README.md`（见该索引的分册登记；母文件指针同）。

## 逐页规格（38 行）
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
| 119 | m04-01-channels.html | 渠道配置 | /settings/notification/channels | M04 通知与投递 | 1 | form | P2 | B9 | 开/403/链 mock（默认） | ★ |  | 邮件与 Webhook 通知渠道配置：渠道 CRUD、凭据引用、启停管理，连通测试走表单向导壳。 |
| 120 | m04-02-records.html | 投递记录 | /settings/notification/records | M04 通知与投递 | 2 | list | P1 | A3/B9 | 开/403/链 mock（默认） |  |  | 通知投递结果留痕查询：按渠道/事件/状态检索推送记录，失败记录支持重发，与消息中心互链。 |
| 121 | m04-03-rules.html | 订阅规则 | /settings/notification/rules | M04 通知与投递 | 3 | form | P2 | A3/B10★ | 开/403/链 mock（默认） |  |  | 事件×订阅者×渠道订阅矩阵配置：定义事件分发规则、静默窗口与启用状态（规则粒度升级待裁）。 |
| 122 | m05-01-clients.html | API 客户端 | /settings/integration/clients | M05 开放集成 | 1 | form | P3 | B8/L5 | 开/403/链 mock（默认） | ★ |  | 开放平台 API 客户端管理：api key 签发/吊销/轮换，secret 只显一次＋遮罩，查看最近调用情况。 |
| 123 | m05-02-webhooks.html | Webhook 订阅 | /settings/integration/webhooks | M05 开放集成 | 2 | form | P3 | B8/L5 | 开/403/链 mock（默认） |  |  | Webhook 订阅管理：订阅事件×回调 URL×签名 secret 的配置维护，密钥遮罩并可查看投递日志。 |
| 124 | m05-03-connectors.html | 外部连接器 | /settings/integration/connectors | M05 开放集成 | 3 | form | P3 | L5 | 开/403/链 mock（默认） |  |  | 外部系统同步连接配置（P2 起，首批 Jira 类）：类型/端点/凭据维护与测试连接，触发限流时尊重 Retry-After。 |
| 125 | m05-04-apis.html | 实时接口 | /settings/apis | M05 开放集成 | 4 | list | P3 | B8 | 链 |  |  | openapi.json 只读导出视图：平台实时接口清单（路径/方法/模块/公开性），支持导出与复制地址。 |
| 126 | m19-01-trace.html | 追溯矩阵 | 同域 trace tab（自 M06 迁入，T4） | M19 检索与追溯 | 1 | custom | P0 | D2/D4 | 开/403/链带筛选态 | ★ |  | 需求×用例×缺陷双向链路追溯矩阵：缺口高亮，双向跳转用例/缺陷页（rtm-matrix 承载页）。 |
| 127 | m19-02-global-search.html | 全局检索 | 顶栏（跨项目） | M19 检索与追溯 | 2 | custom | P1 | N4★ | 开（token 有效）/403/链 |  |  | 跨项目对象统一检索入口：需求/用例/缺陷/计划一框检索（P1 顶栏占位不渲染→实体化）。 |
