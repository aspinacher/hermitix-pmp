# -*- coding: utf-8 -*-
"""spec_f6.py —— EXTRA 规格（M04 通知与投递／M05 开放集成／M19 检索与追溯）9 物理页。
2026-12-03 用户修正后呈现层为平级模块模型（render.py _module_defs）：三域名即模块名
（通知与投递／开放集成／检索与追溯，均四字/五字，2026-12-05 命名纪律合规不改），
「集成与横切」族名废弃，与测试类型/挡板联调等平级呈现；运维值班与执行调度不占门户首屏
（2026-12-05 用户修正，经侧边栏与全量清单访问）。

事实来源（照录，不发明产品事实）：
  - 页面清单唯一真源＝tools/manifest.py；页面/路由/动作/要点/A-A-A 权威口径＝
    docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md（域册原文存档 backup/docs-legacy-20261130/，仅作来源提炼）；
  - 表列推导：域册 §二 对象关键属性＋§三 表清单（原型补齐，中文列名专业化）；
  - 演示数据池：tools/pools.py（POOLS 池名或 ("id",前缀,起始)/("dt",d0,d1)/("num",lo,hi,unit) 形态，不发明新池）。
"""

EXTRA = {
    # ---- M04 通知与投递（3 页；域册 §五：邮件/Webhook 渠道 CRUD＋连通测试／推送记录查询＋重发／事件×订阅者×渠道矩阵） ----
    "m04-01-channels": dict(
        purpose="邮件与 Webhook 通知渠道配置：渠道 CRUD、凭据引用、启停管理，连通测试走表单向导壳。",
        fields=[
            ("渠道名称", "chanName", "t_chan", "required"),
            ("渠道类型", "chanType", ["邮件 SMTP", "Webhook"], "required"),
            ("服务端点", "endpoint", ["smtp://mail-gw.hermitix.cn", "https://hooks.hermitix.cn/alert"], "required"),
            ("发件标识", "sender", ["noreply@hermitix.cn", "ops-bot@hermitix.cn"], "optional"),
            ("凭据引用", "credRef", ["CRED-mail-relay-0912", "CRED-webhook-sign-0913"], "readonly"),
            ("失败重试", "retry", ("num", 0, 3, " 次"), "optional"),
            ("启用状态", "status", "status_generic", "required"),
        ],
        actions=["新建渠道", "编辑", "删除", "连通测试"],
        banner="演示口径：渠道连通测试表单向导；启用边界与 P2 条件范围见需求 FR-M04 及 Q-10 裁定（不在此复述验收点）；MVP 交付渠道配置、连通测试与站内投递",
        links=[("投递记录", "m04-02-records"), ("订阅规则", "m04-03-rules"), ("消息中心", "m01-09-notifications")],
    ),
    "m04-02-records": dict(
        purpose="通知投递结果留痕查询：按渠道/事件/状态检索推送记录，失败记录支持重发，与消息中心互链。",
        cols=[
            ("记录编号", "recNo", "id_chs", 130, "left"),
            ("渠道", "channel", "t_chan", 150),
            ("事件", "event", "t_event", 200),
            ("投递状态", "status", "status_task", 100, "center"),
            ("重试次数", "retries", ("num", 0, 5, " 次"), 90, "center"),
            ("响应耗时", "latency", "num_ms", 110, "right"),
            ("创建时间", "createdAt", "dt_recent", 160),
        ],
        actions=["查询", "重发"],
        filters=["渠道", "事件", ("状态", "status_generic")],
        links=[("消息中心", "m01-09-notifications")],
        stats=[("今日投递", "num_cnt"), ("失败待重发", "num_cnt")],
        empty="暂无投递记录",
        banner="演示口径：投递记录检索与重发入口；一致性规则真源＝需求 FR-M04 验收点（不在此复述）",
        n=10,
    ),
    "m04-03-rules": dict(
        links=[["通知渠道", "m04-01-channels"], ["投递记录", "m04-02-records"]],
    
        purpose="事件×订阅者×渠道订阅矩阵配置：定义事件分发规则、静默窗口与启用状态（规则粒度升级待裁）。",
        fields=[
            ("规则名称", "ruleName", "t_whk", "required"),
            ("触发事件", "event", "t_event", "required"),
            ("订阅者", "subscriber", "user", "required"),
            ("通知渠道", "channel", "t_chan", "required"),
            ("静默窗口", "silentWindow", ["工作日 22:00-08:00", "周末全天", "午间 12:00-13:30"], "optional"),
            ("启用状态", "status", "status_generic", "required"),
        ],
        actions=["新建规则", "编辑矩阵", "删除"],
        banner="演示口径：事件×订阅者×渠道矩阵；匹配投递规则真源＝需求 FR-M04 验收点（不在此复述）",
    ),
    # ---- M05 开放集成（4 页；域册 §五：api key 签发/吊销/最近调用／事件×URL×签名 secret＋投递日志／外部同步连接（P2 起）／openapi.json 只读导出） ----
    "m05-01-clients": dict(
        purpose="开放平台 API 客户端管理：api key 签发/吊销/轮换，secret 只显一次＋遮罩，查看最近调用情况。",
        fields=[
            ("客户端名称", "clientName", "t_api", "required"),
            ("客户端编号", "clientNo", "id_api", "readonly"),
            ("密钥指纹", "secretMask", ["sk-****9f3a", "sk-****2b7c", "sk-****51e0"], "readonly"),
            ("权限范围", "scope", ["只读", "读写", "管理"], "optional"),
            ("最近调用", "lastCall", "dt_recent", "readonly"),
            ("启用状态", "status", "status_generic", "required"),
        ],
        actions=["签发密钥", "吊销", "轮换"],
        stats=[("客户端数", "num_cnt"), ("今日调用", "num_cnt")],
        banner="Secret 仅在签发时显示一次，请妥善保存；疑似泄漏请立即吊销；签名失败拒绝、重放幂等（FR-M05）。",
        links=[("实时接口", "m05-04-apis")],
    ),
    "m05-02-webhooks": dict(
        links=[["API 客户端", "m05-01-clients"], ["投递记录", "m04-02-records"]],
    
        purpose="Webhook 订阅管理：订阅事件×回调 URL×签名 secret 的配置维护，密钥遮罩并可查看投递日志。",
        fields=[
            ("订阅名称", "subName", "t_whk", "required"),
            ("订阅事件", "event", "t_event", "required"),
            ("回调地址", "callbackUrl", ["https://erp.example.com/hooks/order", "https://bi.example.com/hooks/notify"], "required"),
            ("签名密钥", "signSecret", ["whsec_****7a1d", "whsec_****c4e2"], "readonly"),
            ("启用状态", "status", "status_generic", "required"),
            ("最近投递", "lastDelivery", "dt_recent", "readonly"),
        ],
        actions=["新建订阅", "编辑", "删除"],
        banner="签名 secret 只显示一次并遮罩存储；上游 5xx/超时返回 502 时前端呈现失败提示；签名失败拒绝、重放幂等（FR-M05）。",
    ),
    "m05-03-connectors": dict(
        links=[["实时接口", "m05-04-apis"], ["缺陷台账", "m11-01-defects"]],
    
        purpose="外部系统同步连接配置（P2 起，首批 Jira 类）：类型/端点/凭据维护与测试连接，触发限流时尊重 Retry-After。",
        fields=[
            ("连接器名称", "connName", ["Jira-主线", "Jira-测试", "Confluence-知识库"], "required"),
            ("连接器类型", "connType", ["Jira", "Confluence"], "required"),
            ("外部端点", "endpoint", ["https://jira.example.com", "https://wiki.example.com"], "required"),
            ("凭据引用", "credRef", ["CRED-jira-basic-01", "CRED-jira-token-02"], "required"),
            ("同步方向", "direction", ["拉取", "回推", "双向"], "optional"),
            ("限流阈值", "rateLimit", ("num", 60, 600, " 次/分"), "optional"),
            ("启用状态", "status", "status_generic", "required"),
        ],
        actions=["新建连接", "测试连接", "删除"],
        banner="演示口径：429 限流等待提示与连接测试；降级与事实保留规则真源＝需求 FR-M05 验收点（不在此复述）；首批接入 Jira 类外部系统（P2 条件范围）",
    ),
    "m05-04-apis": dict(
        links=[["API 客户端", "m05-01-clients"], ["Webhook 订阅", "m05-02-webhooks"]],
    
        purpose="openapi.json 只读导出视图：平台实时接口清单（路径/方法/模块/公开性），支持导出与复制地址。",
        cols=[
            ("接口路径", "path", ["/api/v1/open/orders", "/api/v1/open/projects", "/api/v1/open/requirements", "/api/v1/open/defects", "/api/v1/open/cases", "/api/v1/open/datasets", "/api/v1/open/reports", "/api/v1/open/nodes"], 360, "left"),
            ("方法", "method", "http", 80, "center"),
            ("所属模块", "module", "module", 130),
            ("公开性", "visibility", ["开放", "内部"], 90, "center"),
            ("限流阈值", "rateLimit", ("num", 60, 600, " 次/分"), 100, "right"),
            ("更新时间", "updated", "dt_recent", 160),
        ],
        actions=["导出 openapi.json", "复制接口地址"],
        filters=["方法", ("模块", "module"), "公开性"],
        stats=[("开放接口数", "num_cnt"), ("日均调用", "num_cnt")],
        empty="暂无接口",
        banner="导出与运行时一致、不漂移；接口清单随平台构建更新（FR-M05）",
    ),
    # ---- M19 检索与追溯（2 页；kind=custom：rtm-matrix 承载页＋顶栏全局检索，只给 purpose/links/banner） ----
    "m19-01-trace": dict(
        purpose="需求×用例×缺陷双向链路追溯矩阵：缺口高亮，双向跳转用例/缺陷页（rtm-matrix 承载页）。",
        banner="演示口径：缺口高亮与双向跳转；导出同源与权限过滤规则真源＝需求 FR-M19 验收点（不在此复述）",
        links=[("需求池", "m06-04-requirements"), ("用例库", "m10-01-cases"), ("缺陷台账", "m11-01-defects")],
    ),
    "m19-02-global-search": dict(
        purpose="跨项目对象统一检索入口：需求/用例/缺陷/计划一框检索（P1 顶栏占位不渲染→实体化）。",
        banner="演示口径：一框检索与定位；权限过滤规则真源＝需求 FR-M19 验收点（不在此复述）",
        links=[("需求池", "m06-04-requirements"), ("用例库", "m10-01-cases"), ("缺陷台账", "m11-01-defects")],
    ),
}