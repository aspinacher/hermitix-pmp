# -*- coding: utf-8 -*-
"""演示数据池 —— 全部为虚构样例，非产品真实数据。
生成器按 (页, 行, 列) 确定性采样；池值形态：
  list/tuple  → 字面值轮训；
  ("id", prefix, start)   → f"{prefix}-{start+row:04d}"；
  ("dt", d0, d1)          → "2026-11-{d:02d} {hh:02d}:{mm:02d}"；
  ("num", lo, hi, unit)   → 确定性数值＋单位。
凡池名以 status_/state_ 开头者渲染为徽标（见 build.badge_class）。
"""

USERS = ["张启明", "李慕白", "王雪", "陈立群", "赵晗", "孙婷", "周远", "吴迪", "郑好", "冯睿", "何欢", "林晚", "杨帆", "黄骏"]
ROLES = ["平台管理员", "项目经理", "测试工程师", "开发工程师", "运维值班", "客户验收方"]
ORGS = ["总部", "交付一部", "交付二部", "质量中心", "共享服务中心"]
PROJECTS = ["智慧园区一期", "零售中台改造", "金融风控平台", "政务数据交换", "电商大促保障", "渠道商城重构"]
SPACES = ["PRJ-2026-014 智慧园区一期", "PRJ-2026-021 零售中台改造", "PRJ-2026-033 金融风控平台"]
MODULES = ["M01 平台壳", "M02 权限", "M03 审计", "M04 通知", "M05 开放集成", "M06 需求", "M07 发布", "M08 计划协作", "M10 用例", "M11 缺陷", "M12 数据知识", "M13 性能", "M14 制品", "M15 调度", "M16 挡板", "M17 运维", "M19 检索"]
ENVS = ["测试环境", "预发环境", "生产环境"]
HTTP = ["GET", "POST", "PUT", "DELETE", "PATCH"]
IPS = ["10.20.3.41", "10.20.3.77", "103.88.21.9", "192.168.7.121", "10.88.5.206"]

# ---- 标题/名称类（文本列，逼真感来源） ----
T_REQ = ["登录支持企业微信扫码", "订单查询接口统一分页规范", "报表导出字段可配置", "结算周期对账自动化", "风险名单实时刷新", "消息中心已读未读拆分", "存档数据冷热分层", "大促限流预案落地"]
T_DEF = ["导出大数据量时前端假死", "SSO 回调偶发 502", "看板拖拽后卡片顺序错乱", "倒计时结束未回收取值", "追溯矩阵缺口高亮漏行", "转单抽屉证据附件丢失", "Webhook 重试无退避", "审核意见必填校验可绕过"]
T_CASE = ["微信扫码登录成功路径", "订单分页参数边界", "导出 10 万行不超时", "越权访问项目空间被拒", "挡板交易组热加载生效", "取值池租约到期自动回收", "缺陷关闭留验证记录", "基线后修改留痕可对比"]
T_SCN = ["下单主链路 500 并发", "支付回调峰值 1200 TPS", "报表导出混合场景", "搜索接口稳定性 8 小时", "登录压测渐进式加压", "库存扣减防超卖", "秒杀开售瞬时流量", "对账批处理长稳"]
T_DOC = ["《接口规范-订单域》", "《部署拓扑说明》", "《测试策略 v3》", "《数据字典-结算》", "《应急预案-支付》", "《验收标准-园区》", "《容量评估报告》", "《变更操作手册》"]
T_KNOW = ["JMeter  beanshell 踩坑集", "挡板六协议速查", "K8s 常见 OOM 定位", "Redis 热 key 处理", "对账差异排查五步法", "SSO 断言校验要点", "压测数据脱敏规范", "灰度回滚检查单"]
T_DATA = ["会员基础数据 10 万", "订单流水-近半年", "商品类目全量", "风控名单样本", "地址库标准版", "营销券批次", "库存快照-双十一", "结算单-历史归档"]
T_RPT = ["智慧园区一期压测报告", "零售中台改造-容量评估", "金融风控平台-稳定性报告", "政务数据交换-性能基线", "电商大促保障-峰值报告", "渠道商城重构-回归报告", "支付回调-专项报告", "登录链路-全链路报告"]
T_NODE = ["exec-node-01", "exec-node-02", "exec-node-07", "exec-node-12", "exec-node-prod-03", "exec-node-lab-09", "exec-node-lab-11", "exec-node-edge-05"]
T_ENGINE = ["jmeter-5.6.3", "jmeter-5.5", "cypress-13.7", "playwright-1.44", "自研执行器-2.4.1", "locust-2.24"]
T_POOL = ["通用资源池-华北", "压测专用池-A", "GPU 资源池", "边缘节点池", "开发调试池", "生产只读池"]
T_PIPE = ["nightly-build", "release-gate", "smoke-api", "data-reconcile", "chaos-drill", "perf-baseline"]
T_RES = ["deployment/nginx-gw", "service/order-api", "configmap/app-conf", "statefulset/mysql-main", "cronjob/reconcile", "daemonset/log-agent"]
T_TASK = ["执行 SCN-5502 下单主链路", "回填 CASE-3301 执行结果", "拉取 jmeter-5.6.3 安装包", "对账 exec 节点装机版本", "预热资源池通用资源池-华北", "清理过期制品缓存"]
T_EVENT = ["支付成功率突降告警", "节点 exec-node-07 失联", "挡板实例响应超时", "对账差异超过阈值", "磁盘使用率 91%", "证书 7 天内过期", "消息投递连续失败", "Jira 同步触发限流"]
T_CHAOS = ["订单服务 Pod 随机杀死", "支付网络延迟注入 300ms", "MySQL 主从切换演练", "Redis 缓存击穿模拟", "网关限流阈值验证", "磁盘 IO 毛刺注入"]
T_DIAG = ["支付超时自动诊断", "CPU 飙高排查建议", "连接池耗尽定位", "慢查询归因规则", "GC 频繁告警分析", "磁盘满应急处置"]
T_SURVEY = ["大促保障满意度调研", "平台易用性问卷-11 月", "发布流程体验调查", "新员工上手反馈", "运维值班体验调研"]
T_API = ["order-sync-client", "bi-report-client", "partner-open-client", "monitor-probe-client", "mobile-backend-client", "data-etl-client"]
T_WHK = ["订单状态变更推送", "缺陷创建通知", "发布放行广播", "值班事件分派", "报告生成完成推送"]
T_PLAN = ["智慧园区一期测试计划", "零售中台回归计划", "金融风控-全量回归", "政务交换-联调计划", "大促保障-压测计划", "渠道重构-冒烟集"]
T_ITER = ["Sprint 2026-47", "Sprint 2026-48", "迭代 3.2", "迭代 3.3", "MileStone-双十一", "里程碑-M2"]
T_MEETING = ["双周迭代评审", "发布评审会", "缺陷复盘会", "架构方案评审", "客户月度沟通会", "风险升级研讨会"]
T_CHAN = ["企业邮件网关", "钉钉告警群", "Webhook-监控平台", "短信通道-阿里云", "站内消息中心"]
T_TPL = ["性能报告标准模板", "容量评估模板", "稳定性报告模板", "验收测试报告模板", "缺陷统计分析模板"]
T_SPEC = ["自动化-JMeter 脚本规格", "前端-Cypress 规格", "安全-越权扫描规格", "自动化-Playwright 规格", "前端-视觉回归规格", "安全-SQL 注入核查规格"]
T_CAT = ["功能缺陷", "性能缺陷", "界面缺陷", "兼容性缺陷", "安全缺陷", "数据缺陷"]
T_MILESTONE = ["需求基线确认", "设计评审通过", "测试准入", "性能达标", "上线放行", "验收签收"]
T_STAKE = ["甲方项目经理-王建国", "技术负责人-刘敏", "业务方-陈晨", "运维接口人-李锋", "质量接口人-周琳", "安全合规-赵婧"]
T_CHANGE = ["结算规则调整变更", "数据库扩容变更", "网关域名切换变更", "缓存策略调整变更", "定时任务窗口变更"]
T_RISK = ["第三方接口交付延迟", "压测环境资源不足", "核心开发人员变动", "需求范围蔓延风险", "验收环境造数准备不足"]
T_SLI = ["支付成功率≥99.9%", "P99 延迟≤200ms", "错误率≤0.1%", "吞吐≥800TPS", "对账差异笔数=0"]
T_VERIFY = ["成功率跌破阈值即演练失败", "延迟劣化超 20% 触发回滚", "错误率突增自动熔断验证", "指标恢复窗口内视为验证通过"]
T_RADIUS = ["单 Pod", "单服务", "单可用区", "单集群", "单 Region"]
T_ABORT = ["成功率跌破阈值自动中止", "演练窗口到期强制回滚", "爆炸半径越界即中止", "人工一键中止回滚"]
T_TRIGGER = ["手动执行", "定时每晚", "定时每周", "事件触发", "手动＋事件"]
T_FLAKY = ["稳定", "观察中", "连续失败", "已隔离"]
T_NOTE = ["联调注意幂等键", "回滚先摘流量", "对账以流水号为准", "压测前关监控告警", "证书 12 月过期"]
T_INTERP = ["python3.11", "node-18", "openjdk-17", "jmeter-5.6", "shell-core"]
T_DEVTYPE = ["物理机", "虚拟机", "容器 Pod", "K8s 节点", "网络设备", "存储设备"]

# ---- 状态机池（徽标渲染） ----
POOLS = {
    "status_generic": ["已启用", "已停用"],
    "status_req": ["草稿", "已受理", "已定级", "已规划", "已转开发", "已驳回"],
    "status_defect": ["待确认", "修复中", "待验证", "已关闭", "已驳回"],
    "status_case": ["DRAFT", "IN_REVIEW", "PASS", "REJECT"],
    "status_mock": ["CREATED", "RUNNING", "STOPPED"],
    "status_node": ["ONLINE", "MAINTENANCE", "OFFLINE", "DEGRADED"],
    "status_plan": ["DRAFT", "ACTIVE", "ARCHIVED"],
    "status_release": ["检查中", "已放行", "已驳回", "待验收"],
    "status_change": ["待审批", "已通过", "已批退", "已实施"],
    "status_task": ["排队中", "执行中", "成功", "失败", "已回队列"],
    "status_event": ["待处理", "处理中", "已解决", "已关闭"],
    "status_survey": ["编辑中", "已发布", "已回收"],
    "status_kanban": ["待处理", "进行中", "待验证", "已完成"],
    "status_pipeline": ["成功", "失败", "运行中", "未触发"],
    "status_share": ["有效", "已撤销", "已过期"],
    "status_doc": ["最新版", "历史版"],
    "prio": ["P0", "P1", "P2", "P3"],
    "severity": ["致命", "严重", "一般", "提示"],
    "priority_cn": ["高", "中", "低"],
    "grade": ["S", "A", "B", "C"],
    "yesno": ["是", "否"],
    "env": ENVS,
    "http": HTTP,
    "user": USERS,
    "role": ROLES,
    "org": ORGS,
    "project": PROJECTS,
    "space": SPACES,
    "module": MODULES,
    "ip": IPS,
    "dur": [("num", 120, 980, "ms")],
    "users": USERS, "t_req": T_REQ, "t_def": T_DEF, "t_case": T_CASE, "t_scn": T_SCN,
    "t_doc": T_DOC, "t_know": T_KNOW, "t_data": T_DATA, "t_rpt": T_RPT, "t_node": T_NODE,
    "t_engine": T_ENGINE, "t_pool": T_POOL, "t_pipe": T_PIPE, "t_res": T_RES, "t_task": T_TASK,
    "t_event": T_EVENT, "t_chaos": T_CHAOS, "t_diag": T_DIAG, "t_survey": T_SURVEY, "t_api": T_API,
    "t_whk": T_WHK, "t_plan": T_PLAN, "t_iter": T_ITER, "t_meeting": T_MEETING, "t_chan": T_CHAN,
    "t_tpl": T_TPL, "t_spec": T_SPEC, "t_cat": T_CAT, "t_milestone": T_MILESTONE,
    "t_stake": T_STAKE, "t_change": T_CHANGE, "t_risk": T_RISK, "t_note": T_NOTE,
    "t_interp": T_INTERP, "t_devtype": T_DEVTYPE,
    "t_sli": T_SLI, "t_verify": T_VERIFY, "t_radius": T_RADIUS, "t_abort": T_ABORT,
    "t_trigger": T_TRIGGER, "t_flaky": T_FLAKY,
    "id_req": ("id", "REQ", 1042), "id_def": ("id", "DEF", 2087), "id_case": ("id", "CASE", 3301),
    "id_scn": ("id", "SCN", 5502), "id_dat": ("id", "DAT", 6603), "id_doc": ("id", "DOC", 7701),
    "id_know": ("id", "KNW", 8801), "id_rpt": ("id", "RPT", 9901), "id_nod": ("id", "NOD", 1102),
    "id_tsk": ("id", "TSK", 2203), "id_mok": ("id", "MOK", 3304), "id_evt": ("id", "EVT", 4405),
    "id_rel": ("id", "REL", 5506), "id_chg": ("id", "CHG", 6607), "id_api": ("id", "API", 7708),
    "id_whk": ("id", "WHK", 8809), "id_srv": ("id", "SRV", 9910), "id_pln": ("id", "PLN", 1104),
    "id_pip": ("id", "PIP", 2205), "id_res": ("id", "RES", 3306), "id_int": ("id", "INT", 4407),
    "id_dev": ("id", "DEV", 5508), "id_chs": ("id", "CHS", 6609), "id_tpl": ("id", "TPL", 7710),
    "id_cat": ("id", "CAT", 8811), "id_stk": ("id", "STK", 9912), "id_mtn": ("id", "MTN", 1013),
    "id_relchk": ("id", "RCHK", 1114), "id_acc": ("id", "ACC", 1215), "id_usr": ("id", "USR", 1316),
    "id_ord": ("id", "ORD", 1417), "id_share": ("id", "SHR", 1518), "id_ver": ("id", "VER", 1619),
    "dt_recent": ("dt", 20, 27), "dt_today": ("dt", 27, 27), "dt_wide": ("dt", 1, 27),
    "num_cnt": ("num", 3, 260, ""), "num_pct": ("num", 12, 99, "%"),
    # 2026-12-06 增补：增量专用池（今日/本周新增/在线等小数值，恒小于总量卡 num_cnt——治「本周新增 173 > 场景总数 62」类语义互斥矛盾）
    "num_add": ("num", 3, 18, ""), "num_ms": ("num", 40, 3200, "ms"),
    "num_sec": ("num", 8, 59, "s"), "num_mb": ("num", 1, 860, "MB"), "num_tps": ("num", 80, 1800, "TPS"),
    "lease": ("num", 5, 45, "s"),
}

# 徽标配色：显式优先，否则按关键词推断
BADGE_EXPLICIT = {
    "PASS": "success", "成功": "success", "已放行": "success", "ONLINE": "success", "RUNNING": "success",
    "已关闭": "info", "已启用": "success", "有效": "success", "已解决": "success", "已完成": "success",
    "ACTIVE": "success", "已通过": "success", "已实施": "success", "STOPPED": "info", "CREATED": "info",
    "ARCHIVED": "info", "草稿": "info", "DRAFT": "info", "最新版": "info", "历史版": "info",
    "待确认": "warning", "处理中": "warning", "修复中": "warning", "待验证": "warning", "待处理": "warning",
    "排队中": "warning", "执行中": "warning", "运行中": "warning", "未触发": "info", "MAINTENANCE": "warning",
    "DEGRADED": "warning", "IN_REVIEW": "warning", "编辑中": "warning", "检查中": "warning",
    "已发布": "success", "待审批": "warning", "待验收": "warning", "进行中": "warning",
    # 需求流转四态（2026-12-06 补：status_req 池原恒灰，需求受理→定级→规划→转开发递进着色）
    "已受理": "info", "已定级": "processing", "已规划": "warning", "已转开发": "success",
    "失败": "danger", "已驳回": "danger", "REJECT": "danger", "OFFLINE": "danger", "已回队列": "warning",
    "已批退": "danger", "已撤销": "danger", "已过期": "danger", "已停用": "info", "已回收": "info",
}