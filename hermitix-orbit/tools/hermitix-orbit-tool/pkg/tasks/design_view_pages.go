package tasks

import (
	"os"
	"path/filepath"
	"regexp"

	"hermitix-orbit/tool/pkg/report"
)

// dvPage 是「页面原型」的一页：标题 + 若干「区块框」（把 04_页面设计 的 ASCII 布局
// 翻译成结构化数据，前端据此渲染**真实布局**，而不是一堆按钮挤在一起）。
type dvProtoPage struct {
	Title  string
	Route  string
	Groups []dvPageGroup // 一页可有多屏（如页签）
}
type dvPageGroup struct {
	// Kind 决定渲染骨架：stats(统计卡行) / list(表格) / three(三栏) / drawer(主+侧)
	// tabs(页签) / board(看板列) / canvas(画布) / form(表单) / banner(横幅)
	Kind  string
	Head  string   // 区块头（页签名/面板名）
	Tabs  []string // tabs 的页签
	Cols  []string // board 的列头 / list 的列头 / three 的三栏标题
	Cells []string // board 的每列卡片；list 的样例行；three 的每栏内容；form 的每项
	Note  string   // 附注
}

// 从 04_页面设计.md 提取页面标题；区块结构由本函数手工映射（比解析 ASCII 更可靠，
// ASCII 框是给人看的示意，数据化布局是给浏览器渲染的最终形态——两者分开维护，各不迁就）。
func loadPagePrototypes(designDir string) []dvProtoPage {
	data, err := os.ReadFile(filepath.Join(designDir, "04_页面设计.md"))
	if err != nil {
		return nil
	}
	proto := pagePrototypes()
	if n := len(rePageTitle.FindAllString(string(data), -1)); n != len(proto) {
		// 文档与渲染数据漂移——不静默：报告出来（页面原型是设计正文，两处必须对得上）
		report.Info("页面设计文档有 %d 页，渲染数据有 %d 页——请对齐（04_页面设计.md ↔ design_view_pages.go）", n, len(proto))
	}
	return proto
}

// pagePrototypes 是布局数据的**单一事实源**（与 04_页面设计.md 的 ASCII 一一对应；
// 若两处不一致，以本函数为准修文档——可渲染的形状才是设计）。
func pagePrototypes() []dvProtoPage {
	return []dvProtoPage{
		{
			Title: "概览首页", Route: "/home",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"早上好，张工", "快速开始：我想测一个接口 →"}},
				{Kind: "stats", Cells: []string{"我的待办|12", "待验证缺陷|3", "进行中执行|2", "本周汇报|1"}},
				{Kind: "list", Head: "最近访问", Cols: []string{"名称", "类型", "打开"},
					Cells: []string{"登录基准 · 性能|性能|→", "转账链路压测报告|性能|→", "注册功能用例|功能|→"}},
				{Kind: "list", Head: "项目健康（当前项目）", Cols: []string{"域", "用例/场景", "通过率", "本周执行"},
					Cells: []string{"功能|1,204|91%|36", "性能|37|—|156", "自动化|89|84%|12", "缺陷|—|open 45|+12"}},
			},
		},
		{
			Title: "用例列表（四段·同构）", Route: "/perf/cases",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"测试场景", "+ 新建场景 | ⌕ 检索 | ⧉ 列设置"}},
				{Kind: "list", Head: "共 1,204 条 · 筛选:进行中 ✕ 迭代=Q4 ✕",
					Cols: []string{"▸", "名称", "压力", "更新", "负责人", "操作"},
					Cells: []string{
						"▸|登录基准|500并发|10-20|张工|详情 执行 ⋯",
						"⇩|└ 线程组3:登录/下单/查询 · 池:压测池A · JMeter5.6|||｜",
						"▸|转账链路|300并发|10-19|李工|详情 执行 ⋯",
						"▸|查询历史|—|10-18|张工|详情 执行 ⋯"}},
				{Kind: "note", Note: "主行 5 列；▸ 展开次信息；批量勾选后顶部出现 [执行所选][移入迭代][删除]；每页 20 · 上限 100 · 数据更新于 10:32"},
			},
		},
		{
			Title: "场景编辑器（性能 › 用例详情）", Route: "/perf/cases/1024",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"登录基准 · 性能场景", "▶ 立即执行 | 保存 | ⋯"}},
				{Kind: "three",
					Cols: []string{"配置大纲", "JMX 元件树", "编辑面板"},
					Cells: []string{
						"脚本(3) 登录.jmx ●|线程组(3) ☑登录300 ☑下单150 ☐查询50|压力配置 恒定·300并发·持续10min|高级/变量|监控(2)|资源池/引擎",
						"TestPlan├ 🧵登录(300) ☑├ 🧵下单(150) ☑└ 🧵查询(50) ☐",
						"选中:登录线程组|线程数 300|RampUp 30s|持续 10min|错误处理:继续"}},
				{Kind: "note", Note: "版本切换=改指针不落新版本（S-18）；左=锚点滚动 中=树 右=上下文编辑"},
			},
		},
		{
			Title: "执行详情（进行中）", Route: "/perf/executions/156",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"压测执行 #156 · 登录基准 · 进行中", "⏹ 停止"}},
				{Kind: "progress", Note: "68% · 正在压测：下单链路 · TPS 1,240 · 平均RT 312ms · 错误率 0.4%"},
				{Kind: "tabs", Tabs: []string{"曲线", "采样明细", "执行机", "日志"},
					Cells: []string{"TPS/RT 实时曲线（SSE，10s 粒度）", "label/samples/错误率/RT(P50/P95)", "节点/并发/负载", "执行日志尾部"}},
				{Kind: "note", Note: "完成后横幅「查看报告→」；失败横幅 [一键转缺陷]（预填环境+复现步骤）"},
			},
		},
		{
			Title: "报告详情", Route: "/perf/reports/156",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"压测报告 #156 · 登录基准 · ✅ 达标", "导出 zip | 归档 | 评审"}},
				{Kind: "stats", Cells: []string{"总样本|184,200", "TPS|1,240", "平均RT|312ms", "P95RT|890ms", "错误率|0.4%", "结论|通过"}},
				{Kind: "tabs", Tabs: []string{"概览", "曲线", "采样明细", "错误清单", "执行机", "调优报告"},
					Cells: []string{"指标卡+结论建议", "TPS/RT/并发三联图", "逐场景明细", "按错误类型聚合 →[转缺陷]", "执行机视角", "调优记录"}},
			},
		},
		{
			Title: "缺陷详情（五区）", Route: "/defects/1024",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"#BUG-1024 登录接口超时", "流转 ▾ | 保存"}},
				{Kind: "three", Cols: []string{"主区", "主区", "流转历史"},
					Cells: []string{
						"①基本信息(严重度/优先级/负责人/迭代/环境/版本) ②复现步骤(Markdown)",
						"③附件(任意格式,拖拽) ④关联(用例/执行/需求+外部链接)",
						"NEW→ASSIGNED→FIXING … 每步带评论"}},
				{Kind: "note", Note: "[流转] 弹出：目标状态+评论；拒绝流转时评论必填"},
			},
		},
		{
			Title: "看板", Route: "/board",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"看板", "列视图|卡片流 | ⌕筛选 | 导入 | 导出 | 分享"}},
				{Kind: "board",
					Cols:  []string{"待处理(4)", "进行中(2)", "待验证(1)", "已完成(12)"},
					Cells: []string{"登录超时|高|张工|perf|,会话丢失|高|李工|perf|", "压测池扩容|中|王工|ops|", "报表对齐|中|张工|fn|", "…历史 12 张"}},
				{Kind: "note", Note: "卡片=key/标题/负责人/标签；拖拽（乐观锁）；SSE 多人实时；点开=侧滑抽屉（描述/评论@提及/工时/关联/动态）"},
			},
		},
		{
			Title: "执行机（含引擎包）", Route: "/executors",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"执行机", "+ 注册节点"}},
				{Kind: "list", Head: "节点",
					Cols: []string{"节点", "状态", "并发", "负载", "最后心跳"},
					Cells: []string{"agent-1|🟢在线|1/4|23%|10:32:05", "agent-2|🔴离线|—|—|33小时前 ⚠"}},
				{Kind: "list", Head: "引擎安装包",
					Cols: []string{"包", "版本", "操作"},
					Cells: []string{"JMeter|5.6|上传 下载 删除", "JDK|17|上传 下载 删除"}},
				{Kind: "note", Note: "心跳超时自动🔴（S-36）；引擎包页（S-34）"},
			},
		},
		{
			Title: "运维中心（编排画布）", Route: "/ops",
			Groups: []dvPageGroup{
				{Kind: "tabs", Tabs: []string{"流水编排", "动作资产", "执行资源", "制品资产"},
					Cells: []string{"画布+运行记录", "起停/检查/命令模板", "机器", "上传/下发/下载"}},
				{Kind: "canvas", Head: "部署压测环境 · ▶ 运行",
					Cells: []string{"拉包", "停服", "起服", "健康检查"}},
				{Kind: "note", Note: "点节点=右侧面板（目标/参数/失败策略）；运行记录抽屉每步状态+输出；远程步骤 agent 收敛（认领带锁 S-35）"},
			},
		},
		{
			Title: "项目切换器（页头弹层）", Route: "（页头）",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"个人网银 · 性能测试 ▾", "⌕ 按项目名/系统名/编码检索… ⌘K"}},
				{Kind: "list", Head: "我参与的（38）",
					Cols: []string{"项目", "当前类型", "状态"},
					Cells: []string{"个人网银 · 性能测试|性能|[当前]", "手机银行 · 功能测试|功能|"}},
				{Kind: "note", Note: "全部项目(12,984)→整页检索；类型快捷切换在第二行；MINE 优先（workspace.switcher.mode 可配）"},
			},
		},
		{
			Title: "基础配置（类型化控件）", Route: "/settings/config",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"平台管理", "组织 | 平台配置 | 运营 | 自述 · ⌕ 搜索配置项"}},
				{Kind: "form", Head: "左页签：缺陷|看板|文档|…|性能|通知|存储|安全",
					Cells: []string{
						"缺陷.严重程度选项|[致命,严重,一般,提示]|枚举多值 ✎",
						"列表.每页默认|(20)|数字步进",
						"编辑器.引擎|(Vditor ▾)|下拉",
						"存储.后端|(inherit ▾)|下拉 ⓘ即时生效",
						"界面.错误提示|◉通知中心 ○内联 ○静默|单选组"}},
				{Kind: "note", Note: "每项：键名/当前值/类型化控件/说明/即时生效标注（修“文本驱动必配错”）"},
			},
		},
		{
			Title: "计划 › 流程视图（银行六阶段并入）", Route: "/perf/plans/88",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"Q4 压测计划 · 流程视图", "▶ 立即执行 | ⏱ 定时 | 🔗 hook"}},
				{Kind: "stages", Cols: []string{"规划 ✓", "准备 ✓", "调试 ●", "执行 ○", "报告 ○", "归档 ○"}},
				{Kind: "list", Head: "阶段产物（调试）",
					Cols: []string{"产物", "状态", "操作"},
					Cells: []string{"脚本调试|✓ 完成|查看", "脚本评审|● 评审中(意见×3)|去评审", "环境确认|☐|去确认", "数据准备确认|☐|去确认"}},
				{Kind: "note", Note: "⛔ 阶段门：脚本确认全绿+环境确认 才可进入执行（policy GATE）；按类型启用（性能默认开）"},
			},
		},
		{
			Title: "功能 › 用例列表（同构对照）", Route: "/fn/cases",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"功能用例", "+ 新建用例 | 导入 | 列设置"}},
				{Kind: "list", Head: "共 1,204 条 · 每页 20 · 上限 100",
					Cols: []string{"编号", "名称", "模块", "步骤数", "更新", "操作"},
					Cells: []string{
						"FN-2041|网银登录-正常|登录|5|10-20|详情 执行 ⋯",
						"FN-2040|转账-超额拦截|转账|3|10-19|详情 执行 ⋯",
						"FN-2039|查询-多条件组合|查询|7|10-19|详情 执行 ⋯"}},
				{Kind: "note", Note: "与「性能 › 用例」**同一套壳**，只有形态列不同（此处=步骤数，性能=压力）——这就是「同构四段」的证据。批量勾选后出现 [执行所选][移入计划][删除]"},
			},
		},
		{
			Title: "执行列表", Route: "/perf/executions",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"压测执行", "⌕ 检索 | ▾状态 | ▾场景"}},
				{Kind: "list", Head: "共 156 条（状态不硬编码）",
					Cols: []string{"运行", "场景", "触发", "状态", "开始", "耗时", "操作"},
					Cells: []string{
						"#156|登录基准|手动|进行中|10:31|8m|停止",
						"#155|转账链路|定时|成功|09:10|10m|报告",
						"#154|登录基准|手动|失败|昨天|2m|报告 转缺陷"}},
				{Kind: "note", Note: "失败行**一键转缺陷**（预填环境+复现步骤）；远程执行要等 agent 收敛（S-28 / S-35）"},
			},
		},
		{
			Title: "项目文档（项目资产示例）", Route: "/docs",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"项目文档", "+ 新建文档 | 分享 | 回收站"}},
				{Kind: "three", Cols: []string{"文档树（每级皆文档）", "正文编辑", "属性"},
					Cells: []string{
						"▾ 测试方案|  ├ 性能方案|  └ 功能方案|▾ 测试报告|  └ 10月报告",
						"# 10月压测报告|（Markdown 编辑器，引擎可切：普通文本框 / Vditor / Milkdown）",
						"类型: 文档|标签: 性能, 压测|分享: 已开（匿名只读）|作者: 张工"}},
				{Kind: "note", Note: "项目资产域的代表页；会议 / 日程 / 知识 / 汇报 / 分析同属此域（各自列表 + 详情）"},
			},
		},
		{
			Title: "缺陷列表（跨类型）", Route: "/defects",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"缺陷（跨类型）", "+ 新建缺陷 | 统计"}},
				{Kind: "stats", Cells: []string{"未关闭|45", "本周新增|12", "本周关闭|9", "平均时长|3.2天"}},
				{Kind: "list", Head: "共 312 条 · 「只看本人」行过滤可开",
					Cols: []string{"编号", "标题", "类型", "严重度", "状态", "负责人", "更新"},
					Cells: []string{
						"BUG-1024|登录接口超时|性能|高|处理中|张工|10-20",
						"BUG-1023|账单单据错位|功能|中|待验证|李工|10-20",
						"BUG-1022|报表导出为空|前端|低|已关闭|王工|10-18"}},
				{Kind: "note", Note: "类型只是**打标**（缺陷跨类型）；行过滤走 `defect.assignee_id`（S-26 口径修正）"},
			},
		},
		{
			Title: "布局设计器（S-58）", Route: "/settings/layout",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"布局设计器", "⌕按角色/项目预览 ▾ | 恢复出厂 | 另存为方案 | 导出JSON"}},
				{Kind: "three", Cols: []string{"可用菜单（拖入画布）", "画布（所见即所得）", "属性"},
					Cells: []string{
						"▾ 当前类型|  用例|  计划|  执行|  结果|▾ 跨类型",
						"┌ 顶栏：品牌 [项目▾][搜索⌘K] 🔔 ⚙ 👤 ┐|├ 左栏：类型▸四段树 ┤|画布与线上同一渲染器|调的即所得的",
						"文案 [缺陷]|图标 [Bug ▾]|分组 [跨类型 ▾]|顺序 ( 2 )|显隐 [✓]|作用域 [平台 ▾]|默认 [✓]",
					}},
				{Kind: "note", Note: "布局＝数据（LayoutScheme，见 09_布局配置）：改完先**预览**再**另存为方案**；每作用域（平台/角色/项目/个人）一个默认"},
			},
		},
		{
			Title: "首日路径（三击出结果）", Route: "/home",
			Groups: []dvPageGroup{
				{Kind: "banner", Cells: []string{"我想测一个接口", "① 贴 URL | ② 多少人 [200] | ③ 现在就跑 ▾"}},
				{Kind: "progress", Note: "首次压测 · 已选执行机 → 正装 JMeter 5.6.3 → 正跑 200 人/30 分钟 → 还剩 12 分钟"},
				{Kind: "form", Head: "等待页人话（内部状态 → 用户能懂的话）",
					Cells: []string{
						"没有可用执行机|「已排队（前面还有 2 个）」|不是「暂无可认领的执行」",
						"引擎未装|「正在装 JMeter 5.6.3（约 1 分钟）」|download 真实进度",
						"RUNNING 无 progress|「正在跑」；卡住则提示|区分没数据与卡死",
						"progress 停 N 分钟|「可能掉线——[换一台重跑]」|给动作不只给状态",
						"错误率超阈值|「12% 失败，最常见：连接超时 ↓」|给原因"},
				},
				{Kind: "note", Note: "结论一句话 + 不达标给**下一步建议**（P95 超标→先看最慢三个接口）；开关 onboarding.mode（S-46）"},
			},
		},
	}
}

var rePageTitle = regexp.MustCompile(`(?m)^## 页`)
