// Package e2esmoke 端到端冒烟：**真起进程**（fat jar）验证六种协议挡板运行时
// 「装配链」整体可用——HermitixApplication → Starter → Bootstrap → Handler → 脚本引擎。
//
// 从 `tools/dev/e2e_smoke.py` 迁来。
//
// 与单测/集成测试（EmbeddedChannel 或进程内起端口）互补：这里走**真实可执行产物 +
// 真实 --mode 入口**，覆盖各 Starter/入口这些「单测不好覆盖的装配胶水」。
//
// 用法：
//
//	hutil e2e-smoke        # 跑 HTTP + MQ + TCP + JOB + WAR + PROXY + FILE + MQTT 八项
//
// 前置：先 `hutil build clean` 再 `hutil build package` 打 fat jar。
//
// ## 三条必须保留的设计（都来自实测教训）
//
//  1. **start 里就拦端口占用**：端口被占时旧进程仍在服务——wait_port 会**立刻**返回
//     true，随后断言读到的全是旧进程的响应，于是测试"通过"、验的却不是本次 jar。
//     这类假阳性比启动失败更难查。宁可早失败，不要拿别人的服务骗自己。
//  2. **返回 None 而不抛异常**（Go 侧：记一项 FAIL 并 return）：调用方顺序跑各 check、
//     无 try 包裹，抛异常会中断整个流程、后面几个模式全不测——比现状更糟。
//  3. **等日志而非等端口**：首次扫描注册路由在另一线程，端口先通、路由后注册
//     （实测窗口数百毫秒）——直接发请求会撞「路由未就绪」的启动竞态。
package e2esmoke

import (
	"fmt"
	"os"
	"time"
)

// result 一项检查。
type result struct {
	name string
	ok   bool
	info string
}

// 端口常量（与 Python 版一致；注释说明其来源，便于将来核对）。
const (
	httpPort    = 11000 // hermitix.httpServer.port
	mqPort      = 16161 // hermitix.mqServer.port（避开 Windows 动态端口区间）
	tcpEchoPort = 10002 // scripts/tcpServer/echo（fixed-header）
	metricsPort = 19999 // hermitix.metrics.port（八模式共用）
	warPort     = 18000 // warServer basePort 递增的起点
	proxyPort   = 11100 // hermitix.proxyServer.port
	upstream1   = 11101 // 本地假上游（仅冒烟用）
	upstream2   = 11102 // 第二个假上游：验证拦截脚本分流
	filePort    = 12000 // hermitix.fileServer.port（M14a，HTTP 文件端点）
	mqttPort    = 1883  // hermitix.mqttServer.port（M11，MQTT 标准端口）
)

// timeout 各等待环节的超时（按 Python 版的实测值，别凭感觉改）。
const (
	waitPortDefault = 25 * time.Second
	waitPortLong    = 40 * time.Second // WAR 部署慢（内嵌 Tomcat）
	waitLogDefault  = 15 * time.Second
	waitLogJob      = 6 * time.Second // JOB 标志正常 ~1.1s 出现；给 6s 够且失败路径不白等 15s
)

// logPath .tmp/e2e-<mode>.log（固定名、覆盖式——CLAUDE.md 的 .tmp 约定）。
func logPath(mode string) string {
	return fmt.Sprintf(".tmp/e2e-%s.log", mode)
}

// mustJar 找不到 fat jar 时给前置提示并返回 error（调用方据此退出）。
func mustJar() (string, bool) {
	jar := fatJar()
	if !fileExists(jar) {
		fmt.Printf("未找到 fat jar: %s\n", jar)
		fmt.Println("请先: hutil build clean  再  hutil build package")
		return "", false
	}
	return jar, true
}

// fileExists 小工具（各包自己有一份，避免为一个小函数建公共包）。
func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
