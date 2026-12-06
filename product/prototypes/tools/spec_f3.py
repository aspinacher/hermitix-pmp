# -*- coding: utf-8 -*-
"""spec_f3.py —— M09 测试计划／M10 用例与规格／M11 缺陷／M16 挡板联调域 24 页 EXTRA 规格（文件分卷按域组织）。
2026-12-03 用户修正后呈现层为平级模块模型（render.py _module_defs）：M10 按测试类型分卡
（功能测试＋自动化/前端/安全/精准规格页）、M16→「挡板联调」与测试类型平级；M09/M11（测试管理）
不占门户首屏，经侧边栏平级模块组与全量清单访问。

页面事实 authority＝docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；
页面名/路由/动作/要点/A-A-A 一律照录 19 域册 §五（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）；
FR 验收口径＝需求文档同编号 FR「验收标准」列原文。
池引用仅限 product/prototypes/tools/pools.py 之 POOLS 池名或
("id",前缀,起始)/("dt",d0,d1)/("num",lo,hi,unit) 元组形态。
"""

EXTRA = {

    # ================= M09 测试计划（2） =================
    "m09-01-plans": dict(
        links=[["计划执行跟踪", "m09-02-plans-executions"], ["用例库", "m10-01-cases"]],
    
        purpose="测试计划制订页：计划 CRUD＋范围挂载（用例/迭代）＋状态机（草稿→激活→归档），承载 plan 读写面。",
        fields=[
            ("计划名称", "planName", "t_plan", "required"),
            ("关联迭代", "iteration", "t_iter"),
            ("计划状态", "status", "status_plan", "required"),
            ("开始日期", "startDate", ("dt", 1, 27), "required"),
            ("结束日期", "endDate", ("dt", 1, 27)),
            ("挂载用例", "caseRef", "id_case"),
            ("范围说明", "scopeNote", "t_note", "optional"),
        ],
        actions=["新增计划", "挂载用例", "范围移除"],
        flow=["草稿", "已激活", "已归档"],
        banner="计划范围为用例/迭代两类挂载；hook 入站触发走幂等键 token+planId；无执行证据的完成态置灰禁显示（FR-M09）",
        n=8,
    ),
    "m09-02-plans-executions": dict(
        links=[["测试计划", "m09-01-plans"], ["执行记录", "m13-05-executions"]],
    
        purpose="计划执行跟踪页：执行记录＋排期/实际偏差视图＋hook 触发日志，执行完成事件供报告中心与看板消费。",
        cols=[
            ("执行编号", "execNo", "id_pln", 100, "center"),
            ("计划名称", "planName", "t_plan", None, "left"),
            ("关联迭代", "iteration", "t_iter", 120, "center"),
            ("Hook 触发", "viaHook", "yesno", 90, "center"),
            ("触发时间", "triggeredAt", "dt_recent", 150, "center"),
            ("执行结果", "result", "status_task", 100, "center"),
            ("用例执行数", "caseCount", "num_cnt", 100, "center"),
            ("排期偏差", "deviation", ("num", 0, 7, "天"), 100, "center"),
        ],
        actions=["重新执行", "查看 Hook 日志", "导出执行记录"],
        filters=["执行结果", "关联迭代", "Hook 触发"],
        stats=[("执行总数", "num_cnt"), ("成功率", "num_pct")],
        banner="执行完成事件供报告中心与看板消费；排期偏差按实际记录计算、无证据不置完成（FR-M09）",
        n=10,
    ),

    # ================= M10 用例与规格（10） =================
    "m10-01-cases": dict(
        purpose="用例库：列表默认按评审状态分组＋详情抽屉，步骤 seq 结构化编辑器（case-steps 公共件）；批量向导与行内「一键转缺陷」为 P0 主操作（persona §4.1 功能测试高频人群）。",
        links=[
            ("规格总览", "m10-09-specs-overview"),
            ("一键转缺陷", "m11-03-defect-convert"),
            ("批量进出向导", "m10-10-cases-batch"),
        ],
        banner="禁删与版本回溯规则真源＝需求 FR-M10 验收点（不在此复述）；打开/403/链带 case id",
    ),
    "m10-02-case-steps": dict(
        links=[["用例库", "m10-01-cases"], ["规格总览", "m10-09-specs-overview"]],
    
        purpose="用例步骤嵌入用例详情：步骤序＋预期＋前置，重复 seq 前端拦截；编辑器为跨模块公共件。",
        tabs=["步骤列表", "前置条件", "预期结果"],
        cols=[
            ("步骤序号", "seq", ("num", 1, 20, ""), 90, "center"),
            ("步骤名称", "stepName", "t_case", None, "left"),
            ("操作描述", "operation", "t_note", None, "left"),
            ("预期结果", "expected", "t_req", None, "left"),
            ("前置条件", "precondition", "t_note", None, "left"),
            ("所属用例", "caseNo", "id_case", 110, "center"),
        ],
        actions=["新增步骤", "拖拽排序", "保存"],
        filters=["所属用例"],
        banner="同用例内步骤 seq 唯一，重复提交由前端拦截（后端断言兜底）；执行记录可反查用例版本（FR-M10）",
        n=10,
    ),
    "m10-03-case-review": dict(
        links=[["用例库", "m10-01-cases"], ["用例版本", "m10-04-case-versions"]],
    
        purpose="用例评审 tab：DRAFT→IN_REVIEW→PASS/REJECT 全流转，评审结论驱动用例状态（新增升格页）。",
        tabs=["评审记录", "评审结论"],
        cols=[
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("用例标题", "title", "t_case", None, "left"),
            ("评审状态", "status", "status_case", 110, "center"),
            ("评审人", "reviewer", "user", 90, "center"),
            ("评审时间", "reviewedAt", "dt_recent", 150, "center"),
            ("评审结论", "conclusion", "status_case", 100, "center"),
        ],
        actions=["提交评审", "评审通过", "评审驳回"],
        filters=["评审状态", "评审人"],
        flow=["DRAFT", "IN_REVIEW", "PASS", "REJECT"],
        banner="驳回必须填写评审意见（同 M06 评审拦截口径）；评审结论驱动用例状态（FR-M10）",
        n=8,
    ),
    "m10-04-case-versions": dict(
        links=[["用例库", "m10-01-cases"], ["用例评审", "m10-03-case-review"]],
    
        purpose="用例版本 tab：版本 diff＋恢复留痕，diff 视图公共件同源渲染（同 M12 文档版本）。",
        tabs=["版本列表", "差异对比", "恢复留痕"],
        cols=[
            ("版本号", "version", "id_ver", 110, "center"),
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("版本说明", "note", "t_doc", None, "left"),
            ("修改人", "modifiedBy", "user", 90, "center"),
            ("修改时间", "modifiedAt", "dt_recent", 150, "center"),
            ("版本状态", "status", "status_doc", 100, "center"),
        ],
        actions=["版本恢复", "查看差异", "导出版本"],
        filters=["修改人", "版本状态"],
        banner="diff 视图公共件同源渲染（同 M12 文档版本）；历史版本可回溯、恢复留痕（FR-M10）",
        n=8,
    ),
    "m10-05-case-coverage": dict(
        purpose="用例详情覆盖关联面板：挂同项目 APPROVED 需求，缺链定版 fail-closed 对话框且无关闭开关。",
        tabs=["已挂需求", "覆盖缺口"],
        cols=[
            ("需求编号", "reqNo", "id_req", 110, "center"),
            ("需求标题", "title", "t_req", None, "left"),
            ("需求状态", "status", "status_req", 110, "center"),
            ("关联用例", "caseNo", "id_case", 110, "center"),
            ("覆盖确认", "confirmed", "yesno", 90, "center"),
            ("关联时间", "linkedAt", "dt_recent", 150, "center"),
        ],
        actions=["挂载需求", "解除关联"],
        filters=["需求状态", "覆盖确认"],
        links=[("需求池", "m06-04-requirements")],
        banner="缺链定版：fail-closed 对话框弹出且无关闭开关（M06 宿主公共件）；覆盖关联双向互见（FR-M10/FR-M19）",
        n=8,
    ),
    "m10-06-spec-automation": dict(
        links=[["规格总览", "m10-09-specs-overview"], ["执行记录", "m13-05-executions"]],
    
        purpose="自动化规格 tab：框架/仓库路径/入口表单＋脚本上传（file_key），execution_kind 机器规格后端裁定；触发方式（手动/定时/事件）与 flaky 识别隔离、重试策略留痕（FR-M21）。",
        tabs=["自动化配置", "脚本附件"],
        cols=[
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("规格名称", "specName", "t_spec", None, "left"),
            ("框架", "framework", "t_engine", 120, "center"),
            ("触发方式", "trigger", "t_trigger", 110, "center"),
            ("flaky 状态", "flaky", "t_flaky", 110, "center"),
            ("重试上限", "retry", "num_cnt", 100, "center"),
            ("仓库路径", "repoPath", "t_doc", None, "left"),
            ("入口", "entry", "t_pipe", 110, "center"),
            ("机器规格", "execKind", "t_engine", 100, "center"),
        ],
        actions=["保存配置", "上传脚本", "移出脚本", "标记 flaky 隔离", "配置重试策略"],
        banner="execution_kind 唯一机器规格由后端裁定；同 kind 二次提交 upsert（UI 提示「已存在将更新」）；隔离与重试规则真源＝需求 FR-M21 验收点（不在此复述）",
        n=8,
    ),
    "m10-07-spec-frontend": dict(
        links=[["规格总览", "m10-09-specs-overview"], ["精准测试", "m10-11-precision"]],
    
        purpose="前端规格 tab：浏览器/页面路径/视口三要素表单，合并自 spec-frontend 插件页。",
        tabs=["前端配置", "视口预览"],
        cols=[
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("规格名称", "specName", "t_spec", None, "left"),
            ("浏览器", "browser", "t_engine", 110, "center"),
            ("页面路径", "pagePath", "t_doc", None, "left"),
            ("视口宽度", "viewport", ("num", 320, 1920, "px"), 110, "center"),
            ("机器规格", "execKind", "t_engine", 100, "center"),
        ],
        actions=["保存配置", "页面预览"],
        banner="浏览器/页面路径/视口三要素维护；视觉基线可管理、比对结果可追溯（FR-M22）",
        n=8,
    ),
    "m10-08-spec-security": dict(
        links=[["规格总览", "m10-09-specs-overview"], ["缺陷台账", "m11-01-defects"]],
    
        purpose="安全规格 tab：风险等级/检查项/依据标准，合并自 spec-security 插件页；执行证据附件管理与结果可追溯（FR-M23）。",
        tabs=["安全检查项", "依据标准"],
        cols=[
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("检查项", "checkItem", "t_spec", None, "left"),
            ("风险等级", "riskLevel", "severity", 100, "center"),
            ("依据标准", "standard", "t_doc", None, "left"),
            ("核查结果", "result", "status_case", 100, "center"),
            ("证据附件", "evidence", "num_cnt", 100, "center"),
        ],
        actions=["保存配置", "上传证据", "导出核查报告"],
        filters=["风险等级", "核查结果"],
        banner="核查结果须挂证据附件方可留痕；导出核查报告含证据清单，无证据不合规",
        n=8,
    ),
    "m10-09-specs-overview": dict(
        stats=[["规格总数", "num_cnt"], ["自动化", "num_cnt"], ["前端", "num_cnt"]],
        links=[["用例库", "m10-01-cases"], ["批量进出", "m10-10-cases-batch"]],
    
        purpose="规格总览：自动化/前端/安全三类规格跨用例汇总视图，按 kind 筛选，聚合 G2/G3/G4。",
        cols=[
            ("规格编号", "specNo", ("id", "SPC", 9911), 100, "center"),
            ("规格名称", "specName", "t_spec", None, "left"),
            ("所属用例", "caseNo", "id_case", 110, "center"),
            ("框架/浏览器", "engine", "t_engine", 120, "center"),
            ("状态", "status", "status_case", 100, "center"),
            ("更新时间", "updatedAt", "dt_recent", 150, "center"),
        ],
        actions=["查看详情", "导出规格清单"],
        filters=[("规格类型", "t_spec"), "所属用例", "状态"],
        banner="三类规格共用同一登记口径；反查与证据追溯规则真源＝需求 FR-M21/M22/M23 验收点（不在此复述）",
        n=10,
    ),
    "m10-10-cases-batch": dict(
        links=[["用例库", "m10-01-cases"], ["规格总览", "m10-09-specs-overview"]],
    
        purpose="用例批量进出向导：模板下载＋导入导出＋失败行报告，用例页公共入口（G1 衍生）。",
        fields=[
            ("选择模板", "template", "t_tpl", "required"),
            ("导入文件", "importFile", "id_doc", "required"),
            ("导入范围", "scope", "t_plan"),
            ("关联迭代", "iteration", "t_iter"),
            ("是否覆盖同名用例", "overwrite", "yesno"),
            ("失败行报告", "report", "id_rpt", "readonly"),
        ],
        actions=["开始导入", "下载模板", "导出结果"],
        banner="导入失败行将以失败行报告形式输出，可修正后重导；导入导出口径一致（FR-M10）",
        n=8,
    ),
    "m10-11-precision": dict(
        purpose="精准测试覆盖映射（FR-M24 横切新增）：用例↔代码覆盖双向映射，按变更影响向各执行域推荐最小用例集并记录采纳结果；无映射数据不生成推荐。",
        tabs=["覆盖映射", "推荐最小集"],
        flow=["草稿", "已生成", "已采纳", "已驳回", "已过期"],
        stats=[("覆盖模块", "num_cnt"), ("已映射用例", "num_cnt"), ("推荐集大小", "num_cnt"), ("采纳率", "num_pct")],
        empty="暂无映射数据——无映射数据不生成推荐（fail-closed）",
        cols=[
            ("用例编号", "caseNo", "id_case", 110, "center"),
            ("用例名称", "caseName", "t_case", None, "left"),
            ("覆盖模块", "module", "module", 130, "left"),
            ("覆盖基线", "baseline", "t_doc", None, "left"),
            ("关联变更", "changeRef", "t_change", None, "left"),
            ("推荐用例数", "recCount", "num_cnt", 100, "center"),
            ("采纳结果", "adopted", "status_case", 100, "center"),
        ],
        actions=["生成推荐集", "标记采纳", "标记驳回", "查看推荐理由"],
        filters=["关联变更", "采纳结果"],
        links=[("用例池", "m10-01-cases"), ("关联层", "m19-01-trace")],
        banner="fail-closed：无映射数据不生成推荐；推荐理由可展开（可解释），漏测可归因；不虚构推荐",
        n=10,
    ),

    # ================= M11 缺陷（7） =================
    "m11-01-defects": dict(
        purpose="缺陷台账：列表＋详情抽屉，状态机待确认→修复中→待验证→关闭，转缺陷与遗留清单的汇总源。",
        cols=[
            ("缺陷编号", "defNo", "id_def", 100, "center"),
            ("标题", "title", "t_def", None, "left"),
            ("状态", "status", "status_defect", 100, "center"),
            ("严重度", "severity", "severity", 90, "center"),
            ("类型", "category", "t_cat", 110, "center"),
            ("责任人", "assignee", "user", 90, "center"),
            ("发现日期", "foundAt", "dt_recent", 140, "center"),
        ],
        actions=["新建缺陷", "一键转缺陷", "导出台账"],
        filters=["状态", "严重度", "类型"],
        flow=["待确认", "修复中", "待验证", "已关闭", "已驳回"],
        stats=[("缺陷总数", "num_cnt"), ("未关闭", "num_cnt"), ("待验证", "num_cnt")],
        links=[("类型配置", "m11-06-defect-categories"), ("缺陷统计", "m11-05-defect-stats"),
               ("缺陷流转", "m11-02-defect-flow")],
        banner="行内一键转缺陷入口前置（演示主操作）；关闭留痕与统计一致性规则真源＝需求 FR-M11 验收点（不在此复述）",
        n=12,
    ),
    "m11-02-defect-flow": dict(
        links=[["缺陷台账", "m11-01-defects"], ["一键转缺陷", "m11-03-defect-convert"]],
    
        purpose="缺陷流转：详情内流转条，流转＋驳回必填意见＋附件，非法跃迁 409（M10_STATE_ILLEGAL）拦截。",
        tabs=["流转记录", "驳回意见", "附件证据"],
        cols=[
            ("流转编号", "transNo", ("id", "TRN", 9011), 100, "center"),
            ("缺陷编号", "defNo", "id_def", 100, "center"),
            ("原状态", "fromState", "status_defect", 100, "center"),
            ("新状态", "toState", "status_defect", 100, "center"),
            ("处理人", "operator", "user", 90, "center"),
            ("流转时间", "transedAt", "dt_recent", 150, "center"),
            ("附件数", "attachments", "num_cnt", 90, "center"),
        ],
        actions=["发起流转", "上传附件"],
        banner="驳回意见 NOT NULL：驳回态必须填写意见方可提交；非法跃迁 409（M10_STATE_ILLEGAL）拦截（FR-M11）",
        n=8,
    ),
    "m11-03-defect-convert": dict(
        purpose="一键转缺陷：来源页动作（用例执行/值班事件），从执行失败/事件预填＋带现场证据（截图/日志 file_key）。",
        links=[("缺陷台账", "m11-01-defects")],
        banner="转单抽屉为跨模块公共件（M11 登记，M15 值班事件页同款挂载）；转换保留来源线索（FR-M11）",
    ),
    "m11-04-defect-links": dict(
        links=[["缺陷台账", "m11-01-defects"], ["追溯矩阵", "m19-01-trace"]],
    
        purpose="缺陷关联：详情关联面板，挂需求/用例/发布单，双向互见；跨模块目标禁 DB FK、应用层校验＋孤儿扫描。",
        tabs=["已挂需求", "已挂用例", "已挂发布单"],
        cols=[
            ("关联编号", "linkNo", ("id", "LNK", 7712), 100, "center"),
            ("关联类型", "targetType", "module", 110, "center"),
            ("目标编号", "targetNo", "id_req", 110, "center"),
            ("缺陷编号", "defNo", "id_def", 100, "center"),
            ("双向互见", "bidirectional", "yesno", 90, "center"),
            ("关联时间", "linkedAt", "dt_recent", 150, "center"),
        ],
        actions=["新建关联", "解除关联"],
        filters=["关联类型", "双向互见"],
        banner="双向关联一致；跨模块目标禁 DB FK、应用层校验＋孤儿扫描（FR-M11/FR-M19）",
        n=8,
    ),
    "m11-05-defect-stats": dict(
        links=[["缺陷台账", "m11-01-defects"], ["类型配置", "m11-06-defect-categories"]],
    
        purpose="缺陷统计：按状态/类型/严重度图表（复用报告域图表件，M12/M14 同源）。",
        cols=[
            ("缺陷类型", "category", "t_cat", 110, "center"),
            ("缺陷数量", "count", "num_cnt", 100, "center"),
            ("未关闭数", "openCount", "num_cnt", 100, "center"),
            ("严重度占比", "ratio", "num_pct", 110, "center"),
            ("环比变化", "change", "num_pct", 100, "center"),
            ("统计周期", "period", "dt_wide", 140, "center"),
        ],
        actions=["导出统计报表", "切换维度"],
        filters=[("状态", "status_defect"), ("严重度", "severity"), ("时间范围", "dt_wide")],
        stats=[("缺陷总数", "num_cnt"), ("未关闭", "num_cnt"), ("严重缺陷", "num_cnt")],
        banner="图表复用报告域公共件（M12/M14 同源）；统计一致性规则真源＝需求 FR-M11 验收点（不在此复述）",
        n=8,
    ),
    "m11-06-defect-categories": dict(
        links=[["缺陷统计", "m11-05-defect-stats"], ["缺陷台账", "m11-01-defects"]],
    
        purpose="缺陷类型配置：类型 CRUD（defect_category），名称唯一（uk_名称），台账筛选值来源。",
        fields=[
            ("类型名称", "name", "t_cat", "required"),
            ("类型编码", "code", "id_cat", "readonly"),
            ("默认严重度", "severity", "severity"),
            ("排序", "order", ("num", 1, 20, "")),
            ("启用状态", "status", "status_generic"),
        ],
        actions=["新建类型", "删除"],
        banner="类型名称唯一；删除被台账引用的类型将被后端拦截；筛选值来源单一（FR-M11）",
        n=6,
    ),
    "m11-07-defect-legacy": dict(
        stats=[["遗留缺陷", "num_cnt"], ["严重", "severity"], ["待验证", "num_cnt"]],
    
        purpose="遗留清单：某发布版本未关闭缺陷聚合，发布单挂入视图（M1 衍生），随发布单归档。",
        cols=[
            ("发布版本", "releaseNo", "id_rel", 110, "center"),
            ("缺陷编号", "defNo", "id_def", 100, "center"),
            ("标题", "title", "t_def", None, "left"),
            ("状态", "status", "status_defect", 100, "center"),
            ("严重度", "severity", "severity", 90, "center"),
            ("挂入时间", "attachedAt", "dt_recent", 150, "center"),
            ("遗留原因", "reason", "t_note", None, "left"),
        ],
        actions=["导出发布单", "转跟踪缺陷"],
        filters=["发布版本", "严重度"],
        links=[("缺陷台账", "m11-01-defects")],
        banner="未关闭缺陷按发布版本聚合挂入，作为放行评估输入；随发布单归档只读（FR-M11）",
        n=10,
    ),

    # ================= M16 挡板联调（4） =================
    "m16-01-mock-instances": dict(
        stats=[["实例总数", "num_cnt"], ["运行中", "num_cnt"], ["离线", "num_cnt"]],
    
        purpose="挡板实例：实例 CRUD＋status/dispatched，重复启动 409（M14_INSTANCE_ALREADY_RUNNING）拦截。",
        cols=[
            ("实例编号", "instanceNo", "id_mok", 110, "center"),
            ("实例名称", "name", "t_res", None, "left"),
            ("运行状态", "status", "status_mock", 100, "center"),
            ("下发状态", "dispatched", "status_task", 100, "center"),
            ("关联环境", "env", "env", 110, "center"),
            ("交易组", "package", "t_api", 120, "center"),
            ("规则数", "ruleCount", "num_cnt", 90, "center"),
            ("负责人", "owner", "user", 90, "center"),
        ],
        actions=["新建实例", "启动", "停止", "下发"],
        filters=["运行状态", "下发状态", "关联环境"],
        banner="重复启动返回 409 M14_INSTANCE_ALREADY_RUNNING；下发走 m14→m13 事件，UI 呈现「下发中」；支持无平台及常驻 MySQL/Redis 时按批准形态离线启动（FR-M16）",
        links=[("运行态", "m16-04-mock-runtimes")],
        n=10,
    ),
    "m16-02-mock-rules": dict(
        links=[["挡板实例", "m16-01-mock-instances"], ["交易组", "m16-03-mock-package"]],
    
        purpose="挡板规则：实例详情 rules tab，规则 CRUD（{instanceId}/rules 4），匹配条件＋响应体。",
        tabs=["规则列表", "匹配条件", "响应体"],
        cols=[
            ("规则编号", "ruleNo", ("id", "RUL", 5509), 100, "center"),
            ("所属实例", "instanceNo", "id_mok", 110, "center"),
            ("匹配条件", "condition", "t_note", None, "left"),
            ("响应体", "response", "t_doc", None, "left"),
            ("规则状态", "status", "status_generic", 100, "center"),
            ("更新时间", "updatedAt", "dt_recent", 150, "center"),
        ],
        actions=["新建规则", "编辑", "删除"],
        filters=["所属实例", "规则状态"],
        banner="规则可预验证；匹配条件与响应体保存留痕（FR-M16）",
        n=8,
    ),
    "m16-03-mock-package": dict(
        links=[["挡板实例", "m16-01-mock-instances"], ["挡板规则", "m16-02-mock-rules"]],
    
        purpose="交易组：实例详情 package tab，package GET＋conf GET/PUT，fail-hold：保存失败保留原配置。",
        tabs=["交易组配置", "配置操作记录"],
        cols=[
            ("交易组编号", "pkgNo", ("id", "PKG", 6610), 100, "center"),
            ("所属实例", "instanceNo", "id_mok", 110, "center"),
            ("交易名称", "tradeName", "t_res", None, "left"),
            ("配置版本", "confVer", "id_ver", 110, "center"),
            ("保存结果", "result", "status_pipeline", 100, "center"),
            ("更新时间", "updatedAt", "dt_recent", 150, "center"),
        ],
        actions=["保存配置", "重置配置"],
        filters=["所属实例", "保存结果"],
        banner="fail-hold：保存失败保留原配置，不清空交易组；热加载失败回退原配置（FR-M16）",
        n=8,
    ),
    "m16-04-mock-runtimes": dict(
        purpose="挡板运行态：mock-runtimes 只读监控，2s 轮询，实例/健康/最近活动快照。",
        links=[("挡板实例", "m16-01-mock-instances"), ("挡板规则", "m16-02-mock-rules")],
        cols=[
            ("实例编号", "instanceNo", "id_mok", 110, "center"),
            ("实例名称", "name", "t_res", None, "left"),
            ("健康状态", "health", "status_node", 100, "center"),
            ("最近活动", "lastActivity", "dt_recent", 150, "center"),
            ("请求吞吐", "throughput", "num_tps", 100, "center"),
            ("响应耗时", "latency", "num_ms", 110, "center"),
            ("内存占用", "memory", "num_mb", 100, "center"),
        ],
        actions=["导出快照", "刷新"],
        filters=["健康状态", "实例名称"],
        stats=[("在线实例", "num_cnt"), ("告警实例", "num_cnt")],
        banner="只读监控视图（2s 轮询）；实例下发作为制品/任务走 m14→m13 事件；运行态与实例页一致（FR-M16）",
        n=10,
    ),
}