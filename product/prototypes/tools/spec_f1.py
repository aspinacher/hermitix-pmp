# -*- coding: utf-8 -*-
"""spec_f1.py —— EXTRA 规格：平台能力域（M01 平台壳与认证 22＋M02 权限与策略 5＋M03 审计 1）28 物理页。
呈现层平级模块归属见 render.py _module_defs（M01→「平台管理」／M02→「权限与策略」／M03→「审计日志」，
/settings 路由页经侧边栏「平台设置」组与顶栏「平台管理」承载；2026-12-05 模块名四字/五字化后同此口径）。
页面清单唯一真源＝tools/manifest.py；页面事实 authority＝
docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/动作/要点
转录自 19 域册 §三/§五（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼，禁引为现行规格）；
FR 验收口径＝需求文档同编号 FR「验收标准」列原文。custom 页（body 由主理人自制）只给 purpose＋可选 links/banner。"""

EXTRA = {
    # ---- M01 ----
    "m01-01-login": dict(purpose="口令＋TOTP 双因素登录入口；成功后回跳来源页（403→登录/链带 redirect）",
                         banner="演示口径：双因素登录与失败/回跳行为；规则真源＝需求 FR-M01 验收点（不在此复述）",
                         links=[("首页", "m01-22-home"), ("工作台", "m01-19-dashboard"), ("登录来源渠道", "m01-03-login-providers"), ("原型门户", "__portal__")]),
    "m01-02-sso-callback": dict(purpose="OIDC/SSO 回调落地；校验通过后进入首页（登录落地页）",
                                banner="演示口径：OIDC 回调落地与失败处置呈现；校验规则真源＝需求 FR-M01 验收点（不在此复述）",
                                links=[("首页", "m01-22-home"), ("工作台", "m01-19-dashboard")]),
    "m01-03-login-providers": dict(
        links=[["单点登录回调", "m01-02-sso-callback"], ["系统配置", "m01-12-system-config"]],
    
        purpose="登录来源渠道 CRUD＋连接测试（测试连通后方可启用）",
        fields=[("渠道名称", "chanName", "t_chan", "required"), ("协议类型", "proto", ["OIDC", "SAML", "LDAP", "CAS"]),
                ("客户端 ID", "clientId", "id_usr"), ("回调地址", "callback", ["https://orbit.example.com/sso/callback"]),
                ("连接状态", "status", "status_generic"), ("创建时间", "created", "dt_recent")],
        actions=["新建渠道", "编辑", "删除", "连接测试"], banner="渠道测试连通后方可启用（FR-M01）"),
    "m01-04-profile": dict(
        links=[["登录来源", "m01-03-login-providers"], ["项目管理", "m01-05-projects"]],
    
        purpose="个人中心：资料/改密/双因素（TOTP）三项自助生效",
        fields=[("姓名", "name", "user"), ("账号", "account", "id_usr"), ("邮箱", "email", ["zhangqm@example.com", "limb@example.com"]),
                ("手机", "phone", ["138****2201", "139****8877"]), ("双因素", "totp", "yesno"), ("最近登录", "lastLogin", "dt_recent")],
        actions=["修改密码", "绑定 TOTP"],
        banner="资料/改密/TOTP 三项自助即时生效；改密后旧服务端会话全部失效（FR-M01）"),
    "m01-05-projects": dict(purpose="项目管理：组织维度列表＋创建；非成员不见条目（条目裁剪）",
                            banner="非成员不见项目：条目与计数同时裁剪（fail-closed）（FR-M01）",
                            links=[("项目成员", "m01-07-members"), ("项目空间", "m01-06-space-shell"), ("仪表盘", "m01-19-dashboard")]),
    "m01-06-space-shell": dict(purpose="项目空间壳：二级菜单＝各业务域；面包屑＋空间切换器；非成员 403 不泄露",
                               banner="非成员 403 且不泄露空间存在性；二级菜单按权限点裁剪（FR-M02）",
                               links=[("需求池", "m06-04-requirements"), ("项目看板", "m08-01-board"), ("用例库", "m10-01-cases"),
                                      ("全部项目", "m01-05-projects"), ("工作台", "m01-19-dashboard")]),
    "m01-07-members": dict(
        stats=[["成员总数", "num_cnt"], ["管理员", "role"], ["待激活", "num_cnt"]],
    
        purpose="项目成员增删＋角色分配（经 M02 权限点即时生效）",
        cols=[("成员", "name", "user", 110), ("账号", "account", "id_usr", 110), ("角色", "role", "role", 120, "center"),
              ("加入时间", "joined", "dt_recent", 160), ("状态", "status", "status_generic", 100, "center")],
        actions=["添加成员", "分配角色", "移出"], filters=["角色"],
        banner="角色分配经 M02 权限点即时生效；移出后该成员空间访问即拒（fail-closed）（FR-M02）",
        links=[("角色管理", "m02-01-roles"), ("权限点目录", "m02-02-permissions")]),
    "m01-08-iterations": dict(
        stats=[["迭代总数", "num_cnt"], ["进行中", "num_cnt"], ["已完成", "num_cnt"]],
    
        purpose="迭代 CRUD（业务归 M08 登录面）；空间内迭代建档",
        cols=[("迭代", "name", "t_iter", 160), ("开始", "start", "dt_wide", 110), ("结束", "end", "dt_wide", 110),
              ("状态", "status", "status_generic", 100, "center"), ("进度", "progress", "num_pct", 90, "right"), ("负责人", "owner", "user", 100)],
        actions=["新建迭代", "编辑", "归档"], filters=["状态"],
        banner="演示口径：迭代建档与进度呈现；汇总规则真源＝需求 FR-M08 验收点（不在此复述）",
        links=[("迭代进度", "m08-08-iterations-progress"), ("计划与阶段", "m08-09-plan-phases")]),
    "m01-09-notifications": dict(purpose="消息中心：站内消息＋投递记录合并（me_message＋M03 投递记录）",
                                 banner="演示口径：消息中心与投递结果互链；计数/重投规则真源＝需求 FR-M04 验收点（不在此复述）",
                                 links=[("渠道配置", "m04-01-channels"), ("订阅规则", "m04-03-rules"), ("投递记录", "m04-02-records")]),
    "m01-10-upload": dict(
        links=[["项目管理", "m01-05-projects"], ["制品库", "m14-06-artifacts"]],
    purpose="上传通用组件：统一附件契约（file_key）；token 失效 404",
                          banner="演示口径：统一上传组件走 file_key 契约；令牌失效行为真源＝需求 FR-M01 验收点（不在此复述）"),
    "m01-11-system-info": dict(
        stats=[["服务节点", "num_cnt"], ["在线率", "num_pct"], ["构建版本", "id_ver"]],
        filters=[("环境", "env")],
        links=[["定时任务", "m01-13-scheduler"], ["拓扑", "m01-18-topology"]],
    
        purpose="系统信息：版本/健康/引擎与 DB 状态（壳件只读）",
        cols=[("检查项", "item", ["服务版本", "JVM 运行时", "数据库连接", "执行引擎", "插件数量", "许可证状态"], 160),
              ("当前值", "value", ["v2.4.1", "OpenJDK 25.0.1", "MySQL 8.0.40 · 正常", "JMeter 5.6.3 · 就绪", "15", "企业版 · 有效"], 260),
              ("状态", "status", "status_generic", 100, "center"), ("更新时间", "updated", "dt_recent", 160)],
        actions=["刷新", "导出诊断信息"],
        banner="只读壳件：仅观测版本/健康/引擎与 DB 状态，不承载写操作（FR-M01）"),
    "m01-12-system-config": dict(
        links=[("系统信息", "m01-11-system-info"), ("文案覆盖", "m01-14-text-overrides")],
        purpose="系统配置读写＋schema 检视（越界被 schema 拒绝）",
        fields=[("配置分组", "group", ["系统", "安全", "通知", "存储"]), ("配置键", "key", ["system.locale", "security.token.ttl", "notify.retry.max"]),
                ("当前值", "value", ["zh-CN", "3600s", "3"]), ("Schema 类型", "schema", ["string", "integer", "duration"]),
                ("修改人", "modifier", "user"), ("更新时间", "updated", "dt_recent")],
        actions=["重置", "检视 schema"], banner="配置越界被 schema 拒绝（FR-M01）"),
    "m01-13-scheduler": dict(
        stats=[["任务总数", "num_cnt"], ["启用", "num_cnt"], ["今日执行", "num_cnt"]],
        links=[["系统配置", "m01-12-system-config"], ["任务队列", "m14-04-exec-tasks"]],
    
        purpose="定时任务：列表/启停/触发（触发有执行记录）",
        cols=[("任务", "name", "t_pipe", 180), ("Cron 表达式", "cron", ["0 0 2 * * ?", "0 */5 * * * ?", "0 30 23 * * ?"], 160),
              ("状态", "status", "status_generic", 100, "center"), ("上次执行", "lastRun", "dt_recent", 150),
              ("下次执行", "nextRun", "dt_recent", 150), ("耗时", "cost", "dur", 100, "right")],
        actions=["新建任务", "启停", "立即触发"], filters=["状态"],
        banner="启停与立即触发均留执行记录；触发失败可按同一任务重试（FR-M01）"),
    "m01-14-text-overrides": dict(
        links=[["系统配置", "m01-12-system-config"], ["菜单调优", "m01-17-menu-config"]],
    
        purpose="文案键覆盖/导出（前端文案运行时覆盖）",
        fields=[("文案键", "key", ["common.action.confirm", "defect.status.pending"]), ("语言", "lang", ["简体中文", "English"]),
                ("覆盖值", "value", ["确认", "Pending"]), ("生效范围", "scope", ["全局", "项目空间"]), ("修改人", "modifier", "user")],
        actions=["导出", "重置默认"],
        banner="覆盖仅前端运行时生效；重置默认可回退到内置文案（FR-M01）"),
    "m01-15-plugins": dict(purpose="插件管理：15 插件启停/详情（api/菜单/权限/前端检视）",
                           banner="演示口径：停用后的 fail-closed 呈现；宿主可用性规则真源＝需求 FR-M01 验收点（不在此复述）",
                           links=[("菜单调优", "m01-17-menu-config"), ("权限点目录", "m02-02-permissions")]),
    "m01-16-layout": dict(
        links=[["工作台", "m01-19-dashboard"], ["菜单调优", "m01-17-menu-config"]],
    
        purpose="布局方案：CRUD/activate/duplicate",
        fields=[("方案名称", "name", ["默认双栏", "测试工作台", "管理控制台"]), ("适用角色", "role", "role"),
                ("布局类型", "type", ["双栏", "三栏", "看板优先"]), ("状态", "status", "status_generic"),
                ("创建人", "creator", "user"), ("创建时间", "created", "dt_recent")],
        actions=["新建方案", "启用", "复制", "删除"],
        banner="布局方案按适用角色生效；启用新方案后可回退默认布局（FR-M01）"),
    "m01-17-menu-config": dict(
        purpose="菜单树 GET·PUT·reset（reset 可回退）",
        fields=[("菜单节点", "node", ["工作台", "项目空间", "资源中心", "平台管理"]), ("路由", "route", ["/w/dashboard", "/p/:spaceId"]),
                ("可见角色", "role", "role"), ("关联权限点", "perm", ["m01_menu_read", "m02_permission_read"]),
                ("排序", "order", ("num", 1, 99, "")), ("状态", "status", "status_generic")],
        actions=["reset 回退"], links=[("权限点目录", "m02-02-permissions")], banner="reset 可回退（FR-M01）"),
    "m01-18-topology": dict(
        stats=[["节点", "num_cnt"], ["在线", "num_cnt"], ["失联", "num_cnt"]],
        filters=["状态"],
        links=[["执行机节点", "m14-01-exec-nodes"], ["监控拓扑", "m13-06-monitor"]],
    
        purpose="部署拓扑只读视图（壳件）",
        cols=[("节点", "node", "t_node", 180), ("角色", "role", ["控制面", "执行面", "数据面", "网关"], 110, "center"),
              ("环境", "env", "env", 110, "center"), ("地址", "addr", "ip", 150), ("状态", "status", "status_generic", 100, "center")],
        actions=["刷新", "导出"], banner="只读视图：拓扑仅观测，不承载集群写操作（FR-M01）"),
    "m01-19-dashboard": dict(purpose="工作台仪表盘：待办/项目/告警入口卡＋计划口径汇总（无执行证据置灰，FR-M09）＋面板布局自定义编辑态演示（FR-M30，契约 page-layout-spec §7）（聚合壳件）",
                             banner="聚合壳件 fail-closed：计划口径汇总只读，无执行证据的完成态置灰不显示（FR-M09）；面板布局可拖拽换位/缩放，偏好按断点分别持久化、损坏回落默认（FR-M30）",
                             links=[("需求池", "m06-04-requirements"), ("缺陷台账", "m11-01-defects"),
                                    ("值班事件", "m17-11-events"), ("消息中心", "m01-09-notifications"),
                                    ("测试计划", "m09-01-plans"), ("项目管理", "m01-05-projects")]),
    "m01-20-portfolio": dict(
        purpose="项目组合总览（管理端 T4）：PM 视角跨项目阶段/待审批数/开放风险数/最近发布状态；承载 FR-M27，投影与鉴权规则以需求验收点为准（不在此复述）",
        links=[("项目管理", "m01-05-projects"), ("我的审批", "m01-21-approvals"),
               ("追溯矩阵", "m19-01-trace"), ("工作台", "m01-19-dashboard")],
    ),
    "m01-21-approvals": dict(
        stats=[["待审批", "num_cnt"], ["已通过", "num_cnt"], ["已驳回", "num_cnt"]],
    
        purpose="我的审批（FR-M28，管理端 T1）：跨域汇总立项/变更/发布放行待审批事项，通过/驳回（必填意见）并留痕；审批不替代执行证据、不改写工具轮执行记录。",
        cols=[
            ("审批ID", "apvNo", ("id", "APV", 8801), 110, "center"),
            ("审批类型", "apvType", ["立项审批", "变更审批", "发布放行"], 110, "center"),
            ("审批对象", "objectRef", "t_doc", None, "left"),
            ("来源域", "domain", "module", 130, "left"),
            ("发起人", "applicant", "user", 100, "center"),
            ("等待时长", "waitDur", ("num", 1, 96, "小时"), 100, "center"),
            ("状态", "status", "status_generic", 100, "center"),
        ],
        actions=["通过", "驳回（必填意见）", "查看详情"],
        filters=["审批类型"],
        banner="驳回必填意见；审批留痕可追；审批放行不替代执行证据、不改写工具轮执行记录（FR-M28）",
        links=[("立项", "m06-01-charter"), ("变更", "m07-05-changes"), ("发布", "m07-02-release-orders"),
               ("组合总览", "m01-20-portfolio")],
        n=10,
    ),
    "m01-22-home": dict(
        purpose="登录落地首页：persona §3 六人群矩阵主链入口＋跨域个人待办一屏；fail-closed 权限过滤（FR-M02）；与 m01-19 分工——首页＝个人工作入口、仪表盘＝度量汇总；布局自定义演示见 m01-19（FR-M30）。",
        banner="首页按权限点裁剪：无权限入口不出现、不进计数（默认拒绝，fail-closed，FR-M02）；待办计数与各域明细同源（FR-M04/M17/M28）；计划口径只读、无执行证据置灰（FR-M09）；⌘/Ctrl+K 全局检索（FR-M19）",
        links=[("仪表盘", "m01-19-dashboard"), ("项目组合总览", "m01-20-portfolio"),
               ("我的审批", "m01-21-approvals"), ("消息中心", "m01-09-notifications"),
               ("全局检索", "m19-02-global-search"), ("我的权限", "m02-03-my-permissions")],
    ),

    # ---- M02 ----
    "m02-01-roles": dict(
        stats=[["角色总数", "num_cnt"], ["内置角色", "num_cnt"], ["自定义角色", "num_cnt"]],
    
        purpose="角色 CRUD＋权限点分配（动作×范围；合并原 ProjectRoleRoutes＋rbac）",
        cols=[("角色", "name", "role", 150), ("权限点数", "permCount", "num_cnt", 100, "right"),
              ("成员数", "memberCount", "num_cnt", 100, "right"), ("作用范围", "scope", ["全局", "项目", "空间"], 110, "center"),
              ("状态", "status", "status_generic", 100, "center"), ("更新时间", "updated", "dt_recent", 160)],
        actions=["新建角色", "分配权限点", "删除"], filters=["作用范围"],
        banner="演示口径：角色分配与自证视图；生效时效规则真源＝需求 FR-M02 验收点（不在此复述）",
        links=[("权限点目录", "m02-02-permissions"), ("我的权限", "m02-03-my-permissions")]),
    "m02-02-permissions": dict(purpose="权限点目录：全量只读＋检索（按模块命名空间分组；目录真源归一）",
                               banner="演示口径：权限点目录树与「我的权限」自证入口；目录一致性与拒绝规则真源＝需求 FR-M02 验收点（不在此复述）",
                               links=[("角色管理", "m02-01-roles"), ("我的权限", "m02-03-my-permissions"),
                                      ("访问策略", "m02-04-policy"), ("违例留痕", "m02-05-policy-violations")]),
    "m02-03-my-permissions": dict(
        links=[["角色管理", "m02-01-roles"], ["权限点目录", "m02-02-permissions"]],
    
        purpose="我的权限自证视图：当前账号生效权限与目录一致",
        fields=[("账号", "account", "id_usr"), ("当前角色", "role", "role"), ("生效权限点数", "count", "num_cnt"),
                ("权限真源", "source", ["M02 权限点目录（单一真源）"]), ("自证时间", "verified", "dt_recent")],
        actions=["刷新自证", "导出"], banner="数据面＝M01 u_self_permission_read（页归 M02、端点在 M01）；一致性规则真源＝需求 FR-M02 验收点（不在此复述）"),
    "m02-04-policy": dict(
        links=[["违例留痕", "m02-05-policy-violations"], ["权限点目录", "m02-02-permissions"]],
    
        purpose="策略档/规则 CRUD（pm_policy_*：时间窗口/IP 段/频次限制；FR-M29 横切新增）",
        fields=[("策略档名称", "name", ["工作时间窗口", "办公网 IP 段", "登录频次限制"]), ("规则类型", "type", ["时间窗口", "IP 段", "频次限制", "角色排除"]),
                ("作用范围", "scope", ["全局", "项目", "模块"]), ("效果", "effect", ["允许", "拒绝", "二次认证"]),
                ("状态", "status", "status_generic"), ("更新时间", "updated", "dt_recent")],
        actions=["新建策略", "编辑", "启用/停用"]),
    "m02-05-policy-violations": dict(
        stats=[["违例总数", "num_cnt"], ["今日", "num_cnt"], ["已处置", "num_cnt"]],
        links=[["访问策略", "m02-04-policy"], ["审计日志", "m03-01-audit"]],
    
        purpose="违例留痕查询（策略命中记录；FR-M29 横切新增）",
        cols=[("记录编号", "no", "id_res", 130), ("策略档", "policy", ["工作时间窗口", "办公网 IP 段", "登录频次限制"], 160),
              ("主体", "subject", "user", 100), ("动作", "action", "http", 90, "center"),
              ("命中规则", "rule", ["23:00 后访问拒绝", "非办公网 IP", "5 分钟内 6 次登录"], 260), ("时间", "time", "dt_recent", 160)],
        actions=["查询", "导出"], filters=[("策略", "t_cat"), "主体", "时间"]),

    # ---- M03 ----
    "m03-01-audit": dict(
        stats=[["审计总数", "num_cnt"], ["今日", "num_cnt"], ["高风险", "num_cnt"]],
        links=[["违例留痕", "m02-05-policy-violations"], ["登录来源", "m01-03-login-providers"]],
    
        purpose="审计日志：请求级留痕（username/module/action/uri/ip/success/duration）查询＋导出",
        cols=[("时间", "time", "dt_recent", 160), ("用户", "user", "user", 100), ("模块", "module", "module", 140),
              ("动作", "action", "http", 80, "center"), ("路径", "uri", ["/api/v1/orders", "/api/v1/requirements", "/api/v1/cases", "/api/v1/defects"], 200),
              ("来源 IP", "ip", "ip", 140), ("结果", "result", ["成功", "失败"], 90, "center"), ("耗时", "cost", "dur", 100, "right")],
        actions=["查询", "导出", "清理（合法范围）"], filters=["模块", "用户", "结果"],
        banner="自旧「权限与审计」析出（T2）；M02/M03 共页（本页物理归 M03 建图）；清理边界与分轨规则真源＝需求 FR-M03 验收点（不在此复述）"),
}