# -*- coding: utf-8 -*-
"""页面清单 manifest —— 页面清单单一真源；build.py 据此生成全部物理页。
现行权威＝docs/需求文档/需求文档-v1.md（FR-M01～M30）与 docs/方案文档/解决方案-v1.md；页面/路由/序号转录自
19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼，禁引为现行规格）。
fp 锚点挂 FP 勾稽编号，经 FR 定义括注映射现行 FR（如 H2→FR-M13、G6★→FR-M09）；
横切新增 FR 无 FP 挂点（FR-M24→m10-11-precision、FR-M27→m01-20-portfolio、FR-M28→m01-21-approvals、
FR-M29→m02-04-policy/m02-05-policy-violations，2026-12-01 补建后 29 条 FR 全部有页面承载；
FR-M30→m01-19-dashboard/m01-22-home 布局自定义，2026-12-02 补锚点后 30 条 FR 全部有页面承载）。

P(file, title, route, dom, seq, share, rep, space, kind, aaa, fp, note)
  file  物理页文件名（mNN-KK-slug）；share 非空＝共页挂注行（不建文件，指向物理页）
  title 页面名（照录域册转写稿）  route 路由（照录域册转写稿）
  dom   所属域  seq 域内序号
  rep   首批 24 代表页（甲方选定）  space  /p/:spaceId 空间壳内页（渲染空间二级菜单）
  kind  生成器版式：custom/form/detail/list/monitor/timeline
  aaa   A-A-A 状态（None＝默认「开/403/链 mock」）
  fp    FP 勾稽锚点（旧 78 全集编号，经 FR 定义括注映射现行 FR；—（聚合/衍生/壳件）＝可归口非独立 FP；待挂 FP＝未决缺口）
  pri  视觉优先级 P0/P1/P2/P3（page-layout-spec §4 机械化规则逐页裁定：R1 P3 条件范围域〔M18/M05〕；R2 P0 主链操作/门禁页；R3 P1 查询统计监控与支撑；R4 P2 辅助配置与专业纵深；测试域分层权威＝test-domain-layering-persona.md §2 L1/L2/L3/L4→P0/P1/P2/P3；共页挂注行不建物理页无 pri）
  note  嵌入态/共页/持账注释

去重口径：manifest 行数 − 共页 5 行（m02-06 审计日志↔m03-01；m15-01..04 ↔ m14-01..04）＝物理页；
当前 127 行 − 5 ＝ 122 物理页（数字随 manifest 实算，以 build 输出为准，勿在文档硬编码持账）。
"""

D01 = "M01 平台壳与认证"; D02 = "M02 权限与策略"; D03 = "M03 审计"
D06 = "M06 需求与设计"; D07 = "M07 发布与验收"; D08 = "M08 计划与协作"
D09 = "M09 测试计划"; D10 = "M10 用例与规格"; D11 = "M11 缺陷"; D12 = "M12 数据与知识"
D13 = "M13 性能场景"; D14 = "M14 制品与引擎"; D15 = "M15 执行机与调度"
D16 = "M16 挡板联调"; D17 = "M17 运维值班"; D18 = "M18 调研与问卷"
D04 = "M04 通知与投递"; D05 = "M05 开放集成"; D19 = "M19 检索与追溯"


def P(file, title, route, dom, seq, share=None, rep=False, space=False,
      kind="list", aaa=None, fp="", note="", pri=""):
    return dict(file=file, title=title, route=route, dom=dom, seq=seq, share=share,
                rep=rep, space=space, kind=kind, aaa=aaa, fp=fp, note=note, pri=pri)


PAGES = [
    # ---- M01 平台壳与认证（22） ----
    P("m01-01-login", "登录", "/login", D01, 1, kind="custom", rep=True, fp="A1",
      aaa="403→登录页/链带 redirect", note="口令＋TOTP；来源页回跳", pri="P0"),
    P("m01-02-sso-callback", "单点登录", "/sso/callback", D01, 2, kind="custom", fp="A1",
      note="OIDC/SSO 回调落地", pri="P0"),
    P("m01-03-login-providers", "登录来源管理", "/settings/login-providers", D01, 3, kind="form", fp="B4",
      note="渠道 CRUD＋连接测试", pri="P2"),
    P("m01-04-profile", "个人中心", "/me/{profile,password,totp}", D01, 4, kind="form", fp="A2",
      note="资料/改密/双因素", pri="P2"),
    P("m01-05-projects", "项目管理", "/projects", D01, 5, kind="custom", rep=True, fp="B1",
      aaa="条目裁剪（非成员不见）", note="列表（组织维度）＋创建", pri="P0"),
    P("m01-06-space-shell", "项目空间", "/p/:spaceId 壳", D01, 6, kind="custom", rep=True, space=True, fp="B1",
      aaa="非成员 403 不泄露/链 spaceId+tab", note="二级菜单＝各业务域；面包屑＋切换器", pri="P0"),
    P("m01-07-members", "项目成员", "/p/:spaceId/members", D01, 7, space=True, fp="B2",
      note="成员增删＋角色分配（经 M02 权限点）", pri="P0"),
    P("m01-08-iterations", "迭代管理", "/p/:spaceId/iterations", D01, 8, space=True, fp="F2",
      note="迭代 CRUD，业务归 M08 登录面", pri="P1"),
    P("m01-09-notifications", "消息中心", "/w/notifications", D01, 9, kind="custom", rep=True, fp="A3",
      note="合并（me_message＋M03 投递记录）：站内消息＋投递记录", pri="P1"),
    P("m01-10-upload", "上传", "—（通用组件）", D01, 10, kind="custom", fp="A4",
      aaa="token 失效 404", note="统一附件 M11 契约（file_key）", pri="P2"),
    P("m01-11-system-info", "系统信息", "/settings/system-info", D01, 11, fp="—（壳件）",
      note="版本/健康/引擎与 DB 状态", pri="P1"),
    P("m01-12-system-config", "系统配置", "/settings/config", D01, 12, kind="form", fp="B7",
      note="配置读写＋schema 检视", pri="P2"),
    P("m01-13-scheduler", "定时任务", "/settings/scheduler", D01, 13, fp="B7",
      note="列表/启停/触发", pri="P1"),
    P("m01-14-text-overrides", "文案覆盖", "/settings/text-overrides", D01, 14, kind="form", fp="B7",
      note="文案键覆盖/导出", pri="P2"),
    P("m01-15-plugins", "插件管理", "/settings/plugins", D01, 15, kind="custom", rep=True, fp="B5",
      note="15 插件启停/详情（api/菜单/权限/前端检视）", pri="P2"),
    P("m01-16-layout", "布局方案", "/settings/layout", D01, 16, kind="form", fp="B6",
      note="CRUD/activate/duplicate", pri="P2"),
    P("m01-17-menu-config", "菜单调优", "/settings/menu-config", D01, 17, kind="form", fp="B6",
      note="GET·PUT·reset 菜单树", pri="P2"),
    P("m01-18-topology", "拓扑", "/settings/topology", D01, 18, fp="—（壳件）",
      note="部署拓扑只读视图", pri="P1"),
    P("m01-19-dashboard", "仪表盘", "/w/dashboard", D01, 19, kind="custom", rep=True, fp="—（聚合）",
      note="待办/项目/告警入口卡＋计划口径汇总（无执行证据置灰，FR-M09）", pri="P1"),
    P("m01-20-portfolio", "项目组合总览", "/portfolio", D01, 20, kind="custom", fp="FR-M27（横切新增）",
      note="管理端 T4：PM 跨项目阶段/待审批/开放风险/最近发布；只读投影逐项目鉴权，无权限不出现不进计数", pri="P1"),
    P("m01-21-approvals", "我的审批", "/approvals", D01, 21, fp="FR-M28（横切新增）",
      note="管理端 T1：跨域待办审批中心（立项/变更/发布放行）；驳回必填意见，审批不替代执行证据", pri="P0"),
    P("m01-22-home", "首页", "/w/home", D01, 22, kind="custom", fp="—（聚合）",
      note="登录落地首页：persona §3 六人群矩阵主链入口定制＋跨域个人待办一屏；fail-closed 权限过滤（FR-M02）"
           "无权限入口不出现不进计数；与 m01-19 仪表盘分工＝个人工作入口／度量汇总", pri="P0"),

    # ---- M02 权限与策略（6；审计日志共页 M03） ----
    P("m02-01-roles", "角色管理", "/settings/roles", D02, 1, fp="B2",
      note="合并（原 ProjectRoleRoutes＋rbac）；角色 CRUD＋权限点分配（动作×范围）", pri="P0"),
    P("m02-02-permissions", "权限点目录", "/settings/permissions", D02, 2, kind="custom", rep=True, fp="B3",
      note="123→目标权限点全量目录（按模块命名空间分组），只读＋检索", pri="P0"),
    P("m02-03-my-permissions", "我的权限", "/settings/my-permissions", D02, 3, kind="form", fp="B3",
      aaa="开—本人/链", note="当前账号生效权限自证视图；数据面＝M01 u_self_permission_read", pri="P1"),
    P("m02-04-policy", "策略配置", "/settings/policy", D02, 4, kind="form", fp="FR-M29（横切新增）",
      note="策略档/规则 CRUD（pm_policy_*）", pri="P0"),
    P("m02-05-policy-violations", "违例留痕", "/settings/policy/violations", D02, 5, fp="FR-M29（横切新增）",
      note="违例记录查询", pri="P1"),
    P("m02-06-audit-share", "审计日志", "/settings/audit", D02, 6, share="m03-01-audit", fp="B9（共页挂注）",
      note="M02/M03 共页：域册双列实数，物理页归 M03 建图"),

    # ---- M03 审计（1） ----
    P("m03-01-audit", "审计日志", "/settings/audit", D03, 1, kind="monitor", rep=True, fp="B9",
      note="自旧「权限与审计」析出（T2）；username/module/action/uri/ip/success/duration 查询＋导出", pri="P1"),

    # ---- M06 需求与设计（9） ----
    P("m06-01-charter", "立项单", "/charter", D06, 1, kind="form", space=True, fp="C1",
      aaa="开/403 仅立项角色/链", note="表单＋状态机（草稿→已激活）", pri="P0"),
    P("m06-02-charter-milestones", "合同里程碑", "/charter/milestones", D06, 2, kind="timeline", space=True, fp="C2",
      aaa="开/403/链 mock", note="时间轴＋抽屉（金额/日期最小集）；复用 M08 日程件", pri="P1"),
    P("m06-03-charter-stakeholders", "干系人", "/charter/stakeholders", D06, 3, space=True, fp="C3",
      aaa="开/403/链", note="影响度标签列表＋模板导入", pri="P1"),
    P("m06-04-requirements", "需求池", "/requirements", D06, 4, rep=True, space=True, fp="D1",
      aaa="开/403/链带需求 id", note="列表＋详情抽屉＋定级流转（5 态机）", pri="P0"),
    P("m06-05-requirements-review", "需求评审", "同域 review tab", D06, 5, kind="detail", space=True, fp="E1",
      note="评审记录＋结论（驳回必填意见）", pri="P0"),
    P("m06-06-requirements-baseline", "需求基线", "同域 baseline tab", D06, 6, kind="detail", space=True, fp="D3",
      note="REQ 域基线快照＋变更单入口（fail-closed）", pri="P0"),
    P("m06-07-design-reviews", "设计评审", "/design/reviews", D06, 7, space=True, fp="E1",
      note="评审单＋意见抽屉；驳回无意见→前端拦截", pri="P0"),
    P("m06-08-design-baseline", "设计基线", "同域 baseline tab", D06, 8, kind="detail", space=True, fp="E2",
      note="DSN 域基线状态机（PENDING→APPROVED）＋409 禁改", pri="P0"),
    P("m06-09-review-comments", "评审意见", "嵌入评审详情", D06, 9, kind="detail", space=True, fp="E1",
      note="嵌入态；意见只增不删＋resolved 标记", pri="P1"),

    # ---- M07 发布与验收（5） ----
    P("m07-01-release-checks", "发布检查单", "/release/checks", D07, 1, kind="custom", rep=True, space=True, fp="M1",
      note="检查单逐项确认＋放行动作；未全勾禁放行（门禁件）", pri="P0"),
    P("m07-02-release-orders", "发布单", "/release/orders", D07, 2, space=True, fp="M1（放行产物）",
      note="状态机＋遗留缺陷清单挂入（消费 M11）", pri="P0"),
    P("m07-03-acceptance", "验收单", "/acceptance", D07, 3, kind="custom", space=True, rep=False, fp="M2/M3",
      note="N:M 挂需求＋逐项签收；客户方角色专用视图（登录只见本页）", pri="P0"),
    P("m07-04-risks", "风险台账", "/risks", D07, 4, space=True, fp="M4",
      note="台账表＋升级流（升级为值班事件走 M17）", pri="P1"),
    P("m07-05-changes", "变更单", "/changes", D07, 5, kind="form", space=True, fp="M5",
      note="变更登记＋批退必填意见；未审批禁归档", pri="P0"),

    # ---- M08 计划与协作（10） ----
    P("m08-01-board", "项目看板", "/board", D08, 1, kind="custom", rep=True, space=True, fp="F1",
      note="阶段列＋卡片拖拽＋泳道", pri="P1"),
    P("m08-02-board-card", "卡片详情", "/board/cards/:cardId", D08, 2, kind="detail", space=True, fp="F1",
      note="抽屉：评论/活动/工时/关联", pri="P1"),
    P("m08-03-schedule", "日程", "/board/schedule", D08, 3, kind="custom", space=True, fp="F3",
      note="日历视图＋计划块", pri="P1"),
    P("m08-04-notes", "便签与收纳盒", "/board/notes", D08, 4, space=True, fp="F4",
      note="便签墙＋盒子分组（pm_note）", pri="P1"),
    P("m08-05-canvas", "画布", "/board/canvas", D08, 5, space=True, fp="F4",
      note="白板只读留存【范围待确认】", pri="P1"),
    P("m08-06-meetings", "会议与纪要", "/board/meetings", D08, 6, kind="form", space=True, fp="F3",
      note="会议＋纪要", pri="P1"),
    P("m08-07-daily", "工作汇报", "/board/daily", D08, 7, kind="form", space=True, fp="F6",
      note="合并（delivery/daily_report）：日报/周报填报＋汇总", pri="P1"),
    P("m08-08-iterations-progress", "迭代进度", "/plan/iterations-progress", D08, 8, space=True, fp="F2/F5",
      note="合并（lifecycle 迭代工时视图）：迭代燃尽＋工时登记", pri="P1"),
    P("m08-09-plan-phases", "计划与阶段", "/plan/phases", D08, 9, space=True, fp="F2",
      note="阶段计划＋检查项", pri="P1"),
    P("m08-10-board-share", "分享", "/board/share", D08, 10, space=True, kind="form", fp="—（F1 衍生）",
      note="分享链接（匿名令牌，同构 M12 文档令牌）", pri="P2"),

    # ---- M09 测试计划（2） ----
    P("m09-01-plans", "计划制订", "/plans", D09, 1, space=True, kind="form", rep=True, fp="G6★",
      note="计划 CRUD＋范围挂载＋状态机；对应 FR-M09（G6★）", pri="P1"),
    P("m09-02-plans-executions", "计划执行跟踪", "/plans/executions", D09, 2, space=True, fp="G6★",
      note="执行记录＋排期/实际偏差视图＋hook 触发日志；对应 FR-M09（G6★）", pri="P0"),

    # ---- M10 用例与规格（11） ----
    P("m10-01-cases", "用例库", "/cases", D10, 1, kind="custom", rep=True, space=True, fp="G1",
      aaa="开/403/链带 case id", note="列表＋详情抽屉；步骤 seq 结构化编辑器（case-steps 公共件）", pri="P0"),
    P("m10-02-case-steps", "用例步骤", "嵌入用例详情", D10, 2, kind="detail", space=True, fp="G1",
      note="嵌入态；步骤序＋预期＋前置；重复 seq 前端拦截", pri="P0"),
    P("m10-03-case-review", "用例评审", "同域 review tab", D10, 3, kind="detail", space=True, fp="G1",
      note="DRAFT→IN_REVIEW→PASS/REJECT 全流转", pri="P0"),
    P("m10-04-case-versions", "用例版本", "同域 versions tab", D10, 4, kind="detail", space=True, fp="G1",
      note="版本 diff＋恢复留痕（diff 视图公共件）", pri="P0"),
    P("m10-05-case-coverage", "覆盖关联", "用例详情关联面板", D10, 5, kind="detail", space=True, fp="D4/G1",
      note="挂同项目 APPROVED 需求；缺链定版 fail-closed 对话框且无关闭开关", pri="P0"),
    P("m10-06-spec-automation", "自动化规格", "同域 spec-automation tab", D10, 6, kind="detail", space=True, rep=True, fp="G2",
      note="框架/仓库路径/入口表单＋脚本上传（file_key）", pri="P2"),
    P("m10-07-spec-frontend", "前端规格", "同域 spec-frontend tab", D10, 7, kind="detail", space=True, rep=True, fp="G3",
      note="浏览器/页面路径/视口表单", pri="P2"),
    P("m10-08-spec-security", "安全规格", "同域 spec-security tab", D10, 8, kind="detail", space=True, rep=True, fp="G4",
      note="风险等级/检查项/依据标准", pri="P2"),
    P("m10-09-specs-overview", "规格总览", "/cases/specs", D10, 9, space=True, fp="—（G2/G3/G4 聚合）",
      note="三类规格跨用例汇总视图（按 kind 筛选）", pri="P1"),
    P("m10-10-cases-batch", "批量进出", "用例页导入导出向导", D10, 10, kind="form", space=True, fp="—（G1 衍生）",
      note="模板下载＋失败行报告", pri="P1"),
    P("m10-11-precision", "精准测试覆盖映射", "/cases/precision", D10, 11, space=True, rep=True, kind="custom", fp="FR-M24（横切新增）",
      note="用例↔代码覆盖双向映射＋变更影响推荐最小集＋采纳结果；无映射数据 fail-closed 不虚构推荐；双 tab（覆盖映射/推荐最小集）自定义 body，交互契约见 product/design-docs/m10-11-precision-interaction-spec.md", pri="P2"),

    # ---- M11 缺陷（7） ----
    P("m11-01-defects", "缺陷台账", "/defects", D11, 1, rep=True, space=True, fp="L1",
      note="列表＋详情抽屉；状态机（待确认→修复中→待验证→关闭）", pri="P0"),
    P("m11-02-defect-flow", "缺陷流转", "详情内流转条", D11, 2, kind="detail", space=True, fp="L2",
      note="流转＋驳回必填意见＋附件", pri="P0"),
    P("m11-03-defect-convert", "一键转缺陷", "来源页动作（用例执行/值班事件）", D11, 3, kind="custom", space=True, fp="L6",
      note="跨模块公共件；从执行失败/事件预填＋带现场证据（截图/日志 file_key）", pri="P0"),
    P("m11-04-defect-links", "缺陷关联", "详情关联面板", D11, 4, kind="detail", space=True, fp="L3",
      note="挂需求/用例/发布单，双向互见（link 承载 M19）", pri="P0"),
    P("m11-05-defect-stats", "缺陷统计", "/defects/stats", D11, 5, space=True, fp="L4",
      note="按状态/类型/严重度图表（复用报告域图表件）", pri="P1"),
    P("m11-06-defect-categories", "类型配置", "/defects/categories", D11, 6, kind="form", space=True, fp="L4",
      note="类型 CRUD（defect_category）", pri="P2"),
    P("m11-07-defect-legacy", "遗留清单", "发布单挂入视图", D11, 7, space=True, fp="—（M1 衍生）",
      note="某发布版本的未关闭缺陷聚合", pri="P1"),

    # ---- M12 数据与知识（8） ----
    P("m12-01-datasets", "测试数据集", "/datasets", D12, 1, kind="custom", rep=True, space=True, fp="K2",
      note="CSV/Excel 登记＋取值池（claim/release＋lease 过期倒计时——公共件）", pri="P1"),
    P("m12-02-dataset-claims", "取值记录", "同域 claims tab", D12, 2, space=True, fp="K3",
      note="lease 台账（谁/何时/用哪种）", pri="P1"),
    P("m12-03-docs", "项目文档", "/docs", D12, 3, space=True, rep=True, fp="N1",
      note="文档树＋编辑器；每次编辑原子版本；编辑器双栈现状保留", pri="P1"),
    P("m12-04-doc-versions", "文档版本", "同域 versions tab", D12, 4, kind="detail", space=True, fp="N1",
      note="版本 diff 视图＋恢复（diff 视图公共件）", pri="P1"),
    P("m12-05-doc-share", "文档分享", "同域 share tab", D12, 5, kind="detail", space=True, fp="N1",
      aaa="开（token 有效）/失效 404/链 mock", note="匿名分享链接（短效可撤令牌）", pri="P2"),
    P("m12-06-knowledge", "知识条目", "/knowledge", D12, 6, space=True, fp="N2",
      note="条目 CRUD＋点赞", pri="P1"),
    P("m12-07-reports", "报告中心", "/reports", D12, 7, space=True, rep=True, fp="N3",
      note="报告列表＋模板", pri="P1"),
    P("m12-08-report-templates", "报告模板", "/reports/templates", D12, 8, kind="form", space=True, fp="N3",
      note="模板 CRUD（report_ext）", pri="P2"),

    # ---- M13 性能场景（10） ----
    P("m13-01-scenarios", "性能场景", "/perf/scenarios", D13, 1, space=True, rep=True, fp="H1",
      aaa="开/403/链带 scenario id", note="列表＋详情抽屉；脚本/文件/内容同详情；步骤预览消费 M10 case-steps（只读）", pri="P2"),
    P("m13-02-thread-groups", "线程组", "场景详情 thread-groups tab", D13, 2, space=True, kind="detail", fp="H1",
      note="线程模型配置表单", pri="P2"),
    P("m13-03-exec-plan", "执行计划", "场景详情 plan tab", D13, 3, space=True, kind="detail", fp="H2",
      note="plan/plan-steps/advanced 三件套；高级参数折叠", pri="P2"),
    P("m13-04-scenes", "场景编排", "/perf/scenes", D13, 4, space=True, fp="H2",
      note="perf-scenes＋group-pressures 编排视图", pri="P2"),
    P("m13-05-executions", "执行记录", "/perf/executions", D13, 5, space=True, fp="H5",
      note="触发/进度/报告入口；进度条消费 M13 回流事件", pri="P0"),
    P("m13-06-monitor", "监控拓扑", "/perf/monitor", D13, 6, space=True, rep=True, kind="monitor", fp="H4",
      note="monitor-topology/env/surveys 只读拓扑图【范围待确认：fe §5③】", pri="P2"),
    P("m13-07-settings", "压测设置", "/perf/settings", D13, 7, space=True, kind="form", fp="—（H1/H2 全局档）",
      note="perf-settings 全局档", pri="P2"),
    P("m13-08-report-templates", "报告模板", "/perf/report-templates", D13, 8, space=True, kind="form", fp="H6",
      note="report-templates CRUD", pri="P2"),
    P("m13-09-reports", "测试报告", "/perf/reports", D13, 9, space=True, fp="H6",
      note="report/report-doc 列表＋导出；「未验不假绿」：未验章标识禁默认通过色", pri="P2"),
    P("m13-10-purposes", "测试目的", "/perf/purposes", D13, 10, space=True, kind="form", fp="H7",
      note="test-purposes＋global-test-purposes 两级", pri="P2"),

    # ---- M14 制品与引擎（6；与 M15 共 4 页） ----
    P("m14-01-exec-nodes", "执行机节点", "/exec/nodes", D14, 1, space=True, rep=True, fp="I1",
      note="节点列表＋register/heartbeat/online/offline/maintenance 七动作；失联徽标（WS 15s→degraded）", pri="P1"),
    P("m14-02-node-installs", "节点装机", "节点详情 installs tab", D14, 2, space=True, rep=True, kind="detail", fp="I1",
      note="引擎安装/部署/对账四动作；版本握手失败 409 专用对话框", pri="P2"),
    P("m14-03-exec-agents", "机器通道", "/exec/agents", D14, 3, space=True, kind="monitor", fp="H3",
      note="指令下发与回执监控；claim/result 双列对账", pri="P1"),
    P("m14-04-exec-tasks", "任务队列", "/exec/tasks", D14, 4, space=True, rep=True, fp="H3",
      note="领取/进度/报告三动作；失败回队列重派提示", pri="P0"),
    P("m14-06-artifacts", "制品库", "/exec/artifacts", D14, 6, space=True, fp="I2",
      note="制品 categories/usages＋下载", pri="P1"),
    P("m14-07-artifact-tokens", "公开令牌", "/exec/artifacts/tokens", D14, 7, space=True, kind="form", fp="I2",
      note="public token 签发/吊销；secret 只显一次＋遮罩；失效 410→重新签发引导", pri="P2"),

    # ---- M15 执行机与调度（4；共页挂注 M14） ----
    P("m15-01-exec-nodes", "执行机节点", "/exec/nodes", D15, 1, share="m14-01-exec-nodes", fp="I1",
      aaa="开/403/链 mock", note="executor 前端包整族平入；M14/M15 共页（域册双列实数）"),
    P("m15-02-node-installs", "节点装机", "节点详情 installs tab", D15, 2, share="m14-02-node-installs", fp="I1",
      aaa="开/403/链 mock", note="合并（自 ops engine-installs）；共页"),
    P("m15-03-exec-agents", "机器通道", "/exec/agents", D15, 3, share="m14-03-exec-agents", fp="H3",
      aaa="开/403/链 mock", note="合并（自 ops/agent claim-result）；共页"),
    P("m15-04-exec-tasks", "任务队列", "/exec/tasks", D15, 4, share="m14-04-exec-tasks", fp="H3",
      aaa="开/403/链 mock", note="合并（自 spec-performance executions claim）；共页"),

    # ---- M16 挡板联调（4） ----
    P("m16-01-mock-instances", "Mock 实例", "/mock/instances", D16, 1, space=True, rep=True, fp="J1",
      note="实例 CRUD＋status/dispatched；重复启动 409 拦截（M14_INSTANCE_ALREADY_RUNNING）", pri="P1"),
    P("m16-02-mock-rules", "Mock 规则", "实例详情 rules tab", D16, 2, space=True, kind="detail", fp="J2",
      note="规则 CRUD（{instanceId}/rules 4）", pri="P1"),
    P("m16-03-mock-package", "交易组", "实例详情 package tab", D16, 3, space=True, kind="detail", fp="J3",
      note="package GET＋conf GET/PUT；fail-hold：失败保留原配置", pri="P1"),
    P("m16-04-mock-runtimes", "运行态", "/mock/runtimes", D16, 4, space=True, kind="monitor", fp="J4",
      note="mock-runtimes 只读监控（2s 轮询）", pri="P1"),

    # ---- M17 运维值班（11） ----
    P("m17-01-resources", "资源浏览器", "/ops/resources", D17, 1, space=True, fp="O1",
      note="K8s 类 resources CRUD（{plural}/{name} 5 条）", pri="P1"),
    P("m17-02-pipelines", "编排流水线", "/ops/pipelines", D17, 2, space=True, fp="I3",
      note="触发 run＋runs 历史（GET/DELETE）", pri="P1"),
    P("m17-03-pools", "资源池", "/ops/pools", D17, 3, space=True, kind="form", fp="O2",
      note="pools CRUD＋usages", pri="P2"),
    P("m17-04-interpreters", "解释器", "/ops/interpreters", D17, 4, space=True, kind="form", fp="O2",
      note="零 permission 端点显式化（「没有页面＝没有治理」）", pri="P2"),
    P("m17-05-device-types", "设备类型", "/ops/device-types", D17, 5, space=True, kind="form", fp="O2",
      note="零 permission 端点显式化", pri="P2"),
    P("m17-06-chaos", "混沌场景", "/ops/chaos", D17, 6, space=True, rep=True, fp="O3",
      note="chaos-scenarios＋触发/回滚", pri="P2"),
    P("m17-07-chaos-templates", "故障模板", "/ops/chaos/templates", D17, 7, space=True, kind="form", fp="O3",
      note="fault-templates CRUD；注入无模板 404 引导新建", pri="P2"),
    P("m17-09-diag-rules", "诊断规则", "/ops/diagnosis/rules", D17, 9, space=True, kind="form", fp="O4",
      note="diag-rules＋analysis；同优先级冲突 409 提示", pri="P2"),
    P("m17-10-duty", "值班表", "/ops/duty", D17, 10, space=True, kind="form", fp="O5",
      note="duties 排班", pri="P2"),
    P("m17-11-events", "值班事件", "/ops/events", D17, 11, space=True, rep=True, fp="O5",
      note="events 流转（transition）＋转单抽屉挂 M10 一键转缺陷；Jira 429 尊重 Retry-After", pri="P0"),
    P("m17-12-retros", "复盘", "/ops/retros", D17, 12, space=True, kind="form", fp="O6",
      note="表归 M07、页在 M17（表页错位持账）；retros 记录", pri="P0"),

    # ---- M18 调研与问卷（2，条件范围 FR-M18） ----
    P("m18-01-surveys", "问卷管理", "/surveys", D18, 1, kind="form", rep=True, fp="H8★",
      note="条件范围（FR-M18 定档纳入后）：问卷 CRUD＋字段编辑器＋发布/回收状态机", pri="P3"),
    P("m18-02-survey-answers", "作答监控", "/surveys/answers", D18, 2, fp="H8★",
      note="条件范围（FR-M18 定档纳入后）：作答列表＋字段统计＋导出", pri="P3"),

    # ---- M04 通知与投递（3） ----
    P("m04-01-channels", "渠道配置", "/settings/notification/channels", D04, 1, kind="form", rep=True, fp="B9",
      note="邮件/Webhook 渠道 CRUD＋连通测试", pri="P2"),
    P("m04-02-records", "投递记录", "/settings/notification/records", D04, 2, fp="A3/B9",
      note="推送记录查询＋重发；与消息中心 tab 互链", pri="P1"),
    P("m04-03-rules", "订阅规则", "/settings/notification/rules", D04, 3, kind="form", fp="A3/B10★",
      note="事件×订阅者×渠道矩阵【待确认：规则粒度是否升级为范围×静默窗口，随 M05 一并裁】", pri="P2"),

    # ---- M05 开放集成（4） ----
    P("m05-01-clients", "API 客户端", "/settings/integration/clients", D05, 1, kind="form", rep=True, fp="B8/L5",
      note="api key 签发/吊销/最近调用；secret 只显一次＋遮罩", pri="P3"),
    P("m05-02-webhooks", "Webhook 订阅", "/settings/integration/webhooks", D05, 2, kind="form", fp="B8/L5",
      note="订阅事件×URL×签名 secret＋投递日志", pri="P3"),
    P("m05-03-connectors", "外部连接器", "/settings/integration/connectors", D05, 3, kind="form", fp="L5",
      note="P2 起；外部系统同步连接配置（首批 Jira 类）；429 尊重 Retry-After", pri="P3"),
    P("m05-04-apis", "实时接口", "/settings/apis", D05, 4, fp="B8", aaa="链",
      note="openapi.json 只读导出视图（原 ApiList 平移；页归 M05、导出端点权限 M01 不变）", pri="P3"),

    # ---- M19 检索与追溯（2） ----
    P("m19-01-trace", "追溯矩阵", "同域 trace tab（自 M06 迁入，T4）", D19, 1, space=True, kind="custom", rep=True, fp="D2/D4",
      aaa="开/403/链带筛选态", note="需求×用例×缺陷矩阵＋缺口高亮，双向跳用例/缺陷页", pri="P0"),
    P("m19-02-global-search", "全局检索", "顶栏（跨项目）", D19, 2, kind="custom", fp="N4★",
      aaa="开（token 有效）/403/链", note="跨项目对象检索（需求/用例/缺陷/计划统一入口）；P1 占位不渲染→实体化", pri="P1"),
]

assert len(PAGES) == 127, f"manifest 行数 {len(PAGES)} != 127"