// Package newproto 新协议接入完整性检查。
//
// 从 `tools/dev/check_new_protocol.py` 迁来：对照《平台公共/02》§7 的六步清单，
// 核对新增 <proto> 协议的骨架要素是否齐全（缺哪项指哪项）。
//
// 用法:
//
//	newproto <模式名>   # 查一个（现有协议应全绿，作自检）
//	newproto           # 不带参查全部六模式（存量基线；加第七协议前跑）
//
// 纯只读，不修改任何文件。退出码 0=齐全 / 1=有缺口。
package newproto

import (
	"hermitix/hutil/internal/paths"
)

// ALL_PROTOCOLS 全部九模式（与 HermitixApplication.MODES 同步）。无参跑查的顺序固定，输出才稳定可比对。
var allProtocols = []string{
	"httpServer", "tcpServer", "mqServer", "warServer", "jobServer", "proxyServer", "kafkaServer", "mqttServer", "fileServer",
}

// srcRoot / testRoot / resDir 源码树位置。
var (
	srcRoot = paths.Join(paths.SrcMainJava, "com", "bb_docs", "hermitix")
	testDir = paths.Join(paths.SrcTestJava, "com", "bb_docs", "hermitix")
	resDir  = paths.SrcMainResource
)

// check 一步核对：标题 + 该步要查的文件（描述, 路径生成器）。
// 用生成器而非字符串模板：Go 侧用函数比 Python 的 "{p}/{P}Starter" 占位符替换
// 更不易错（占位符漏替换会静默查错路径， Python 侧那里曾是个隐患）。
type check struct {
	title string
	items []item
	// mode 该步的聚合规则——**不是所有步都同一套**，这是本次迁移实测抓到的关键点：
	//
	//   modeAll：该步列出的**每一个**文件都要满足。
	//            用于 6a 入口注册：基线 + 三宿主漏一个，该宿主下启动即失败
	//            用于 6a 入口注册：基线 + 宿主漏一个，该宿主下启动即失败
	//            导致状态 PASS、明细有缺口、exit 1 三者自相矛盾。
	//   modeAny：该步列出的文件**任一**满足即可。
	//            用于 6b 测试三层：本仓测试布局本来就是混的——tcp/mq/proxy 把引擎
	//            路由单测放 engine/<pkg>/，而 http/war/job 全放 server/<pkg>/。
	//            路由单测放 engine/<pkg>/，而 http/war/job 全放 mock/server/<pkg>/。
	//            实测跑出 3/6 而基线是 6/6）。
	mode aggMode
}

// aggMode 聚合规则。
type aggMode int

const (
	modeAll aggMode = iota // 全部满足（默认零值，最严格）
	modeAny                // 任一满足
)

type item struct {
	desc string
	path func(proto string) string // proto = httpServer
}

var checks = []check{
	{title: "1. Starter（继承基类，声明 profile/脚本目录/引擎）", items: []item{
		{"mock/server/{pkg}/{P}Starter.java", func(pr string) string {
			return paths.Join(srcRoot, "mock", "server", pkg(pr), upper(pr)+"Starter.java")
		}},
	}},
	{title: "2. Bootstrap（configurePipeline 装编解码器与 Handler）", items: []item{
		{"mock/server/{pkg}/{P}Bootstrap.java", func(pr string) string {
			return paths.Join(srcRoot, "mock", "server", pkg(pr), upper(pr)+"Bootstrap.java")
		}},
	}},
	{title: "3. Handler（匹配→组装上下文→execute→写回）", items: []item{
		{"mock/server/{pkg}/{P}Handler.java", func(pr string) string {
			return paths.Join(srcRoot, "mock", "server", pkg(pr), upper(pr)+"Handler.java")
		}},
	}},
	{title: "4. 引擎（实现三抽象方法 createTransaction/isRouteConflict/describeRoute）", items: []item{
		{"mock/server/engine/{pkg}/{PG}GroovyScriptEngine.java", func(pr string) string {
			return paths.Join(srcRoot, "mock", "server", "engine", pkg(pr),
				upper(pkg(pr))+"GroovyScriptEngine.java")
		}},
	}},
	{title: "5. 配置文件 application-{proto}.yaml", items: []item{
		{"application-{proto}.yaml", func(pr string) string {
			return paths.Join(resDir, "application-"+pr+".yaml")
		}},
	}},
	// 6a 入口注册：**三个入口文件都要满足**（基线 + 两宿主）。
	// 早先用「任一满足即 PASS」，导致宿主漏注册时状态 PASS、明细却有缺口、
	// 最终 exit 1——三者自相矛盾（实测复现过）。现改为全部满足。
	{title: "6a. 入口注册（--mode switch；基线 + 两宿主各一份）", items: []item{
		{"HermitixApplication.java（基线：MODES 清单 + switch case）", func(string) string {
			return paths.Join(srcRoot, "HermitixApplication.java")
		}},
		{"framework/micronaut 宿主入口 switch", func(string) string {
			return paths.Join(paths.JavaDir, "framework", "micronaut", "src", "main", "java",
				"com", "bb_docs", "hermitix", "boot", "MicronautHermitixApplication.java")
		}},
		{"framework/quarkus 宿主入口 switch", func(string) string {
			return paths.Join(paths.JavaDir, "framework", "quarkus", "src", "main", "java",
				"com", "bb_docs", "hermitix", "boot", "QuarkusHermitixApplication.java")
		}},
	}},
	{title: "6b. 测试三层（引擎路由单测 / pipeline 单测 / 真实端口集成）", items: []item{
		{"src/test/.../engine/{pkg}/ 引擎路由单测", func(pr string) string {
			return paths.Join(testDir, "mock", "server", "engine", pkg(pr))
		}},
		{"src/test/.../mock/server/{pkg}/ pipeline 与集成测试", func(pr string) string {
			return paths.Join(testDir, "mock", "server", pkg(pr))
		}},
	}, mode: modeAny},
}

// exempt 架构豁免：非 Netty 协议没有 Bootstrap/Handler/自建引擎，按实际形态免检。
//
// key = 模式名，value = 免检的步骤号（1-based，与 checks 下标对应）。
var exempt = map[string][]int{
	"jobServer":   {2, 3},    // 纯调度器：createBootstrap 为 lambda，无 Netty pipeline
	"warServer":   {2, 3, 4}, // 内嵌 Tomcat：无 Netty Bootstrap/Handler；引擎用 NullScriptEngine
	"kafkaServer": {4},       // 协议层挡板：无 Groovy 引擎（引擎返回 null）——与 warServer 同口径
	"mqttServer":  {4},       // 协议层挡板：同上（M11）
	"fileServer":  {4},       // 协议层挡板：同上（M14a）
}
