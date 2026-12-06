# -*- coding: utf-8 -*-
"""spec_f2.py —— EXTRA 规格：交付生命周期域（M06 需求与设计 9＋M07 发布与验收 5＋M08 计划与协作 10）24 物理页。
2026-12-03 用户修正：交付生命周期不占门户首屏（F 族层废弃），经侧边栏平级模块组与全量清单访问；
呈现层模块归属见 render.py _module_defs／_sidebar_module_defs（域名即模块名）。
页面清单唯一真源＝tools/manifest.py；页面事实 authority＝
docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/动作/要点
转录自 19 域册 §三/§五（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼，禁引为现行规格）；
FR 验收口径＝需求文档同编号 FR「验收标准」列原文。custom 页（body 由主理人自制）只给 purpose＋可选 links/banner。"""

EXTRA = {
    # ---- M06 ----
    "m06-01-charter": dict(
        purpose="立项单：表单＋状态机（草稿→已激活）；激活后可挂需求",
        fields=[("项目名称", "project", "project"), ("立项编号", "charterNo", ["CH-2026-014", "CH-2026-021", "CH-2026-033"]),
                ("客户方", "client", "t_stake"), ("合同金额（元）", "amount", ("num", 80000, 460000, "")),
                ("计划周期", "cycle", "t_iter"), ("当前状态", "status", ["草稿", "已激活", "已归档"], "center"),
                ("立项负责人", "owner", "user"), ("创建时间", "created", "dt_recent")],
        actions=["激活", "编辑"], flow=["草稿", "已激活", "已归档"],
        banner="A-A-A：开/403 仅立项角色/链；激活后可挂需求；非法跃迁拒绝（FR-M06）", links=[("合同里程碑", "m06-02-charter-milestones"), ("需求池", "m06-04-requirements")]),
    "m06-02-charter-milestones": dict(
        purpose="合同里程碑：时间轴＋抽屉（金额/日期最小集）；复用 M08 日程件",
        cols=[("里程碑", "name", "t_milestone", 180), ("计划日期", "planDate", "dt_wide", 120),
              ("金额（元）", "amount", ("num", 50000, 380000, ""), 130, "right"), ("实际日期", "actualDate", "dt_wide", 120),
              ("状态", "status", "status_generic", 100, "center"), ("责任人", "owner", "user", 100)],
        actions=["新建里程碑", "编辑"], links=[("日程", "m08-03-schedule")],
        banner="里程碑金额/日期为最小集；与日程同源、变更留痕（FR-M06）"),
    "m06-03-charter-stakeholders": dict(
        stats=[["干系人", "num_cnt"], ["甲方", "org"], ["内部", "num_cnt"]],
        links=[["立项单", "m06-01-charter"], ["合同里程碑", "m06-02-charter-milestones"]],
    
        purpose="干系人：影响度标签列表＋模板导入（可被后续通知/验收引用）",
        cols=[("干系人", "name", "t_stake", 200), ("角色", "role", "role", 120, "center"),
              ("影响度", "impact", ["高", "中", "低"], 100, "center"), ("联系渠道", "channel", "t_chan", 140),
              ("接收通知", "notify", "yesno", 100, "center"), ("更新时间", "updated", "dt_recent", 160)],
        actions=["添加干系人", "模板导入", "移除"], filters=["影响度"],
        banner="干系人可被后续通知/验收引用；影响度标签驱动通知范围（FR-M06）"),
    "m06-04-requirements": dict(
        purpose="需求池：列表＋详情抽屉＋定级流转（5 态机）；被基线/用例/缺陷引用时禁删",
        cols=[("需求编号", "reqNo", "id_req", 120), ("标题", "title", "t_req", 280),
              ("优先级", "prio", "prio", 80, "center"), ("定级", "grade", "grade", 70, "center"),
              ("状态", "status", "status_req", 110, "center"), ("提出人", "owner", "user", 100), ("更新", "updated", "dt_recent", 150)],
        actions=["新建需求", "定级流转", "导出"], filters=["状态", "优先级", "提出人"],
        flow=["草稿", "已受理", "已定级", "已规划", "已转开发", "已驳回"],
        stats=[("需求总数", "num_cnt"), ("待定级", "num_cnt"), ("已转开发", "num_cnt")],
        links=[("追溯矩阵", "m19-01-trace"), ("需求基线", "m06-06-requirements-baseline"), ("需求评审", "m06-05-requirements-review")],
        banner="驳回流转必填意见（fail-closed）；被基线/用例/缺陷引用时禁删（FR-M06）；A-A-A：开/403/链带需求 id"),
    "m06-05-requirements-review": dict(
        links=[["需求池", "m06-04-requirements"], ["评审意见", "m06-09-review-comments"]],
    
        purpose="需求评审：评审记录＋结论（驳回必填意见）",
        tabs=["评审记录", "结论", "操作日志"],
        cols=[("评审轮次", "round", "num_cnt", 100, "right"), ("评审人", "reviewer", "user", 110),
              ("结论", "result", "status_case", 110, "center"), ("意见数", "comments", "num_cnt", 100, "right"),
              ("评审时间", "time", "dt_recent", 160)],
        actions=["发起评审", "填写结论"], banner="驳回必填意见（FR-M06）"),
    "m06-06-requirements-baseline": dict(
        purpose="REQ 域基线快照＋变更单入口（fail-closed）；基线后修改留痕可对比",
        tabs=["基线快照", "变更单", "操作日志"],
        cols=[("基线版本", "version", "id_ver", 130), ("快照时间", "time", "dt_recent", 160),
              ("需求数", "count", "num_cnt", 90, "right"), ("状态", "status", "status_generic", 100, "center"),
              ("操作人", "operator", "user", 100)],
        actions=["创建基线", "发起变更单"], banner="基线后修改留痕、可对比；变更单入口 fail-closed；基线快照只读（FR-M06）", links=[("变更单", "m07-05-changes")]),
    "m06-07-design-reviews": dict(
        stats=[["评审总数", "num_cnt"], ["进行中", "num_cnt"], ["已定稿", "num_cnt"]],
        links=[["设计基线", "m06-08-design-baseline"], ["评审意见", "m06-09-review-comments"]],
    
        purpose="设计评审：评审单＋意见抽屉；驳回无意见→前端拦截",
        cols=[("评审单号", "reviewNo", ["DRV-2026-101", "DRV-2026-102", "DRV-2026-103"], 140),
              ("评审对象", "object", "t_doc", 240), ("评审类型", "type", ["设计评审", "技术评审", "安全评审"], 120, "center"),
              ("状态", "status", "status_case", 110, "center"), ("负责人", "owner", "user", 100), ("评审时间", "time", "dt_recent", 150)],
        actions=["发起评审", "意见抽屉", "导出"], filters=["状态"], banner="驳回无意见→前端拦截（FR-M06）"),
    "m06-08-design-baseline": dict(
        links=[["设计评审", "m06-07-design-reviews"], ["需求基线", "m06-06-requirements-baseline"]],
    
        purpose="DSN 域基线状态机（PENDING→APPROVED）＋409 禁改",
        tabs=["基线状态机", "变更差异", "操作日志"],
        cols=[("基线编号", "baselineNo", "id_ver", 130), ("关联设计", "design", "t_doc", 220),
              ("状态", "status", ["PENDING", "APPROVED", "REJECTED"], 120, "center"),
              ("基线时间", "time", "dt_recent", 160), ("操作人", "operator", "user", 100)],
        actions=["提交基线", "审核"], flow=["PENDING", "APPROVED", "REJECTED"], banner="演示口径：PENDING→APPROVED 状态机与 409 呈现；驳回规则真源＝需求 FR-M06 验收点（不在此复述）"),
    "m06-09-review-comments": dict(
        links=[["设计评审", "m06-07-design-reviews"], ["需求评审", "m06-05-requirements-review"]],
    
        purpose="评审意见：只增不删＋resolved 标记（嵌入评审详情的原型独立深链页）",
        tabs=["意见列表", "已解决"],
        cols=[("意见编号", "no", "id_ver", 120), ("提出人", "author", "user", 100),
              ("类型", "type", ["阻塞", "建议", "疑问"], 100, "center"), ("状态", "status", ["待处理", "已解决"], 100, "center"),
              ("提出时间", "time", "dt_recent", 160)],
        actions=["标记已解决"], banner="意见只增不删＋resolved 标记（嵌入态）；历史意见不可物理删除（FR-M06）"),

    # ---- M07 ----
    "m07-01-release-checks": dict(purpose="发布检查单：逐项确认＋放行动作；未全勾禁放行（门禁件）",
                                  links=[("发布单", "m07-02-release-orders"), ("验收单", "m07-03-acceptance")],
                                  banner="演示口径：未全勾时放行禁用呈现；门禁规则真源＝需求 FR-M07 验收点（不在此复述）"),
    "m07-02-release-orders": dict(
        stats=[["发布单", "num_cnt"], ["已放行", "num_cnt"], ["已回滚", "num_cnt"]],
    
        purpose="发布单：状态机＋遗留缺陷清单挂入（消费 M11）",
        cols=[("发布单号", "orderNo", "id_rel", 130), ("版本", "version", ["v2.4.1", "v2.5.0-rc1", "v2.3.7"], 130, "center"),
              ("环境", "env", "env", 110, "center"), ("状态", "status", "status_release", 110, "center"),
              ("遗留缺陷", "leftover", "num_cnt", 100, "right"), ("放行人", "operator", "user", 100), ("放行时间", "time", "dt_recent", 150)],
        actions=["创建发布单", "放行", "驳回"], filters=["状态"],
        links=[("发布检查单", "m07-01-release-checks"), ("遗留清单", "m11-07-defect-legacy")],
        banner="演示口径：finalize 门禁按钮态；规则真源＝需求 FR-M07 验收点（不在此复述）", flow=["检查中", "已放行", "待验收", "已驳回"]),
    "m07-03-acceptance": dict(purpose="验收单：N:M 挂需求＋逐项签收；客户方角色专用视图（登录只见本页）",
                              links=[("验收相关需求", "m06-04-requirements")], banner="外部干系人角色视图：权限裁剪由 M02 权限点兜底；完成/只读规则真源＝需求 FR-M07 验收点（不在此复述）"),
    "m07-04-risks": dict(
        stats=[["开放风险", "num_cnt"], ["高优先级", "prio"], ["已升级", "num_cnt"]],
    
        purpose="风险台账：登记＋升级流（升级为值班事件走 M17）",
        cols=[("风险编号", "riskNo", ["RSK-2026-08", "RSK-2026-11", "RSK-2026-15"], 130),
              ("描述", "title", "t_risk", 240), ("等级", "severity", "severity", 100, "center"),
              ("状态", "status", ["开放", "升级", "关闭"], 100, "center"), ("责任人", "owner", "user", 100),
              ("升级事件", "eventNo", "id_evt", 130)],
        actions=["登记风险", "升级", "关闭"], filters=["等级"],
        links=[("值班事件", "m17-11-events")], banner="演示口径：升级走事件链路（J7）；归档与幂等规则真源＝需求 FR-M26 验收点（不在此复述）"),
    "m07-05-changes": dict(
        purpose="变更单：变更登记＋批退必填意见；未审批禁归档",
        fields=[("变更单号", "changeNo", "id_chg"), ("变更类型", "type", ["配置变更", "架构变更", "数据变更", "流程变更"]),
                ("影响范围", "scope", "t_iter"), ("状态", "status", "status_change"),
                ("申请人", "applicant", "user"), ("申请时间", "created", "dt_recent")],
        actions=["审批", "批退"], flow=["待审批", "已通过", "已批退", "已实施"],
        banner="未审批禁归档；批退必填意见（FR-M26）", links=[("需求基线", "m06-06-requirements-baseline")]),

    # ---- M08 ----
    "m08-01-board": dict(purpose="项目看板：阶段列＋卡片拖拽＋泳道（自定义阶段/归档）",
                         banner="演示口径：拖拽与导入呈现；拒绝边界与汇总规则真源＝需求 FR-M08 验收点（不在此复述）",
                         links=[("卡片详情", "m08-02-board-card"), ("日程", "m08-03-schedule"),
                                ("迭代进度", "m08-08-iterations-progress")]),
    "m08-02-board-card": dict(
        purpose="卡片详情抽屉：评论/活动/工时/关联",
        tabs=["评论", "活动", "工时", "关联"],
        cols=[("卡片", "card", "t_task", 220), ("状态", "status", "status_kanban", 110, "center"),
              ("经办人", "assignee", "user", 100), ("截止", "due", "dt_recent", 150), ("工时（h）", "hours", ("num", 1, 8, ""), 90, "right")],
        actions=["保存", "添加评论"], links=[("用例库", "m10-01-cases"), ("缺陷台账", "m11-01-defects")],
        banner="卡片评论/工时只增不删；关联用例/缺陷双向互见（FR-M08）"),
    "m08-03-schedule": dict(purpose="日程：日历视图＋计划块（复用里程碑/会议）",
                            banner="日程与里程碑/会议同源；会议可关联纪要、改期留痕（FR-M08）",
                            links=[("合同里程碑", "m06-02-charter-milestones"), ("会议与纪要", "m08-06-meetings")]),
    "m08-04-notes": dict(
        stats=[["便签", "num_cnt"], ["今日", "num_add"], ["归档", "num_cnt"]],
        links=[["项目看板", "m08-01-board"], ["画布", "m08-05-canvas"]],
    
        purpose="便签与收纳盒：便签墙＋盒子分组（pm_note，可归类检索）",
        cols=[("便签", "content", "t_note", 240), ("分组", "group", ["迭代 3.2", "个人", "团队"], 130),
              ("颜色", "color", ["黄", "蓝", "绿", "紫"], 90, "center"), ("创建人", "creator", "user", 100),
              ("置顶", "pinned", "yesno", 80, "center"), ("创建时间", "created", "dt_recent", 150)],
        actions=["新建便签", "收纳", "搜索"], filters=["分组"],
        banner="便签与盒子分组仅项目内可见；可归类检索（FR-M08）"),
    "m08-05-canvas": dict(
        stats=[["白板块", "num_cnt"], ["今日", "num_add"], ["归档", "num_cnt"]],
        filters=[("白板状态", "status_kanban")],
        links=[["便签与收纳盒", "m08-04-notes"], ["项目看板", "m08-01-board"]],
    
        purpose="画布：白板只读留存【范围待确认】",
        cols=[("画布", "name", "t_doc", 220), ("最后编辑人", "editor", "user", 110),
              ("最后编辑", "edited", "dt_recent", 160), ("版本", "version", "id_ver", 110), ("状态", "status", ["已留存", "归档"], 100, "center")],
        actions=["查看", "导出"], banner="白板只读留存【范围待确认】；画布内容不承载执行事实（FR-M08）"),
    "m08-06-meetings": dict(
        links=[["工作汇报", "m08-07-daily"], ["项目看板", "m08-01-board"]],
    
        purpose="会议与纪要：会议＋纪要（会议可关联纪要）",
        fields=[("会议主题", "subject", "t_meeting"), ("时间", "time", "dt_recent"),
                ("地点", "place", ["会议室 A-301", "线上 · 腾讯会议", "会议室 B-102"]),
                ("参会人", "attendees", "user"), ("关联纪要", "minutes", "t_doc"),
                ("状态", "status", ["待开会", "已开", "已取消"])],
        actions=["预约会议", "关联纪要", "取消"],
        banner="会议可关联纪要；取消留痕且通知参会人（FR-M08）"),
    "m08-07-daily": dict(
        links=[["会议与纪要", "m08-06-meetings"], ["迭代进度", "m08-08-iterations-progress"]],
    
        purpose="工作汇报：日报/周报填报＋汇总（可沉淀为报告/复盘输入）",
        fields=[("汇报类型", "type", ["日报", "周报"]), ("周期", "cycle", "t_iter"), ("填报人", "reporter", "user"),
                ("工时（h）", "hours", ("num", 1, 8, "")), ("完成事项", "done", "t_task"), ("风险阻塞", "blocker", "t_risk")],
        actions=["查看汇总"], banner="演示口径：日报/周报填报与沉淀入口；汇总规则真源＝需求 FR-M08 验收点（不在此复述）"),
    "m08-08-iterations-progress": dict(
        filters=[("迭代状态", "status_plan")],
    
        purpose="迭代进度：迭代燃尽＋工时登记（合并 lifecycle 迭代工时视图）",
        cols=[("迭代", "name", "t_iter", 150), ("计划工时（h）", "planHours", ("num", 80, 400, ""), 120, "right"),
              ("实际工时（h）", "actualHours", ("num", 60, 420, ""), 120, "right"), ("完成率", "doneRate", "num_pct", 90, "right"),
              ("剩余需求", "leftReq", "num_cnt", 100, "right"), ("缺陷", "defects", "num_cnt", 90, "right"),
              ("状态", "status", "status_generic", 100, "center")],
        actions=["登记工时", "导出"], stats=[("总计划工时", ("num", 800, 1600, "h")), ("总实际工时", ("num", 700, 1500, "h"))],
        links=[("迭代管理", "m01-08-iterations"), ("计划与阶段", "m08-09-plan-phases")],
        banner="演示口径：燃尽与工时呈现；汇总规则真源＝需求 FR-M08 验收点（不在此复述）"),
    "m08-09-plan-phases": dict(
        stats=[["阶段", "num_cnt"], ["进行中", "num_cnt"], ["已完成", "num_cnt"]],
        filters=[("阶段状态", "status_plan")],
        links=[["迭代进度", "m08-08-iterations-progress"], ["项目看板", "m08-01-board"]],
    
        purpose="计划与阶段：阶段计划＋检查项",
        cols=[("阶段", "phase", ["需求", "设计", "开发", "测试", "发布"], 110, "center"),
              ("计划开始", "start", "dt_wide", 120), ("计划结束", "end", "dt_wide", 120),
              ("检查项", "checks", "num_cnt", 90, "right"), ("状态", "status", "status_generic", 110, "center"),
              ("负责人", "owner", "user", 100)],
        actions=["编辑计划", "添加检查项"],
        banner="演示口径：阶段检查项勾选态呈现；证据口径真源＝需求 FR-M08/M09 验收点（不在此复述）"),
    "m08-10-board-share": dict(
        purpose="分享：匿名分享链接（短效可撤令牌，同构 M12 文档令牌）",
        fields=[("分享主题", "subject", "t_iter"), ("令牌", "token", ["shr_9f3a…c2", "shr_71be…0a"]),
                ("有效期", "ttl", ["1 天", "7 天", "30 天"]), ("访问次数", "visits", "num_cnt"),
                ("状态", "status", "status_share"), ("创建人", "creator", "user")],
        actions=["生成链接", "撤销"], links=[("文档分享", "m12-05-doc-share")],
        banner="分享令牌短效可撤；撤销或过期后匿名访问即拒（同 M12 文档令牌口径，FR-M25）"),
}