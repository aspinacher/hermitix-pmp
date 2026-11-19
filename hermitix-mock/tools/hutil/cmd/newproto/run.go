package newproto

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

// Run 入口：带参查一个；不带参查全部六模式（存量基线）。
func Run(args []string) int {
	if len(args) == 0 {
		fmt.Println(usageText)
		fmt.Println("== 无参：查全部六模式（存量基线，加第七协议前跑）==")
		bad := 0
		for _, pr := range allProtocols {
			bad += checkOne(pr)
			fmt.Println()
		}
		ok := len(allProtocols) - bad
		fmt.Printf("汇总: %d/%d 模式接入要素齐全\n", ok, len(allProtocols))
		if bad == 0 {
			return 0
		}
		return 1
	}

	switch args[0] {
	case "-h", "--help", "help":
		// 不吃这个参数就会把它当模式名，报出一堆对着 "--help" 的缺口——误导性极强
		// （Python 侧曾如此：脚本判它 BAD，实际它好得很，只是参数被误解）。
		fmt.Println(usageText)
		return 0
	}
	return checkOne(args[0])
}

const usageText = `新协议接入完整性检查：对照《平台公共/02》§7 的六步清单，核对新增协议的骨架要素
是否齐全（缺哪项指哪项），防止「接入新协议时漏配文件、跑起来才发现」。

用法: hutil newproto <模式名>   # 查一个
      hutil newproto            # 查全部六模式（存量基线）

（<模式名> = --mode= 的取值；映射规则：httpServer → 包 server/http、类 HttpServerStarter）
不修改任何文件，纯只读检查。退出码 0=齐全 / 1=有缺口。`

// checkOne 查一个模式；返回进程退出码。
func checkOne(proto string) int {
	// 名字派生规则（httpServer → 包 server/http、类 HttpServerStarter、引擎 Http…）
	// 全部收在 checks 的 item.path 闭包里，这里不再各自算一遍——早前散着算，
	// 派生规则就散在四处，改一次要记得改全（Python 侧的 "{p}/{P}" 占位符同病）。
	missing := []string{}
	exemptSet := exempt[proto]

	fmt.Printf("== 新协议接入检查: %s ==\n", proto)

	for idx, c := range checks {
		// 免检在前：该协议无此要素，不值得为它报缺口（勿误报）。
		if containsInt(exemptSet, idx+1) {
			fmt.Printf("  [免检] %s（架构豁免：该协议无此要素）\n", c.title)
			continue
		}

		// 聚合规则由该步自己声明（check.mode）：
		//   modeAll —— 每个文件都要满足（6a 入口注册：漏一个宿主该宿主就起不来）
		//   modeAny —— 任一满足即可（6b 测试三层：本仓测试布局本来就是混的，
		//              tcp/mq/proxy 用 engine/<pkg>/，http/war/job 用 server/<pkg>/）
		//
		// 两种规则都来自**实测**，不是偏好：用错任一方向都会误报或漏报。
		okAll := c.mode != modeAny
		anyOk := false
		var missingDesc []string

		for _, it := range c.items {
			p := it.path(proto)
			ok, why := inspectEntry(p, proto)
			if ok {
				anyOk = true
			} else if why != "" {
				// 内容型缺口（缺 MODES 清单 / 缺 switch case）单独报，
				// 比"文件不存在"更具体——那是改法提示。
				missingDesc = append(missingDesc, fmt.Sprintf("%s: %s", c.title, why))
			} else if !existsAny(p) {
				missingDesc = append(missingDesc, fmt.Sprintf("%s: 缺 %s", c.title, it.desc))
			}
		}

		// anyOk 的语义随聚合规则而变，别混：
		//   modeAny -> anyOk == "至少有一项满足" -> 直接用
		//   modeAll -> 需要"全部满足"，故用 nFail==0 而不是 anyOk
		nFail := len(missingDesc)
		satisfied := anyOk
		if okAll {
			satisfied = nFail == 0
		}

		status := "PASS"
		if !satisfied {
			status = "缺口"
			missing = append(missing, missingDesc...)
		}
		fmt.Printf("  [%s] %s\n", status, c.title)
	}

	if len(missing) > 0 {
		fmt.Printf("\n共 %d 处缺口:\n", len(missing))
		sort.Strings(missing)
		for _, m := range missing {
			fmt.Printf("  - %s\n", m)
		}
		fmt.Println("\n对照《平台公共/02》§7 六步清单补齐后重查。")
		return 1
	}
	fmt.Printf("\n%s: 接入要素齐全（对照《平台公共/02》§7）\n", proto)
	return 0
}

// inspectEntry 查一个文件。返回 (满足?, 不满足的原因)。
//
// 两类判据：
//   - 普通文件：存在即可（目录则非空即可）；
//   - 入口注册类：**查内容**——基线入口要有 MODES 清单与 switch case；
//     宿主入口只验 switch case（要求它也有 MODES 是判据错：MODES 是单一事实源，
//     只有基线定义，三个宿主复用）。
func inspectEntry(path, proto string) (bool, string) {
	base := filepath.Base(path)
	isEntry := strings.Contains(base, "HermitixApplication.java")
	if !isEntry {
		return existsAny(path), ""
	}

	raw, err := os.ReadFile(path)
	if err != nil {
		return false, ""
	}
	content := string(raw)
	hasCase := strings.Contains(content, fmt.Sprintf("case %q", proto))
	isBaseline := !strings.Contains(path, filepath.Join("framework"))

	if isBaseline {
		// 基线入口要求 MODES 清单与 switch case **都有**。
		// （MODES 是单一事实源，只有基线定义；三个宿主复用，故宿主只验 case。）
		hasModes := regexpMatchModes(content, proto)
		if hasModes && hasCase {
			return true, ""
		}
		var what []string
		if !hasModes {
			what = append(what, "MODES 清单")
		}
		if !hasCase {
			what = append(what, "switch case 分支")
		}
		return false, fmt.Sprintf("未见 %s %q", strings.Join(what, " 与 "), proto)
	}

	// 宿主入口：只验 switch case
	if hasCase {
		return true, ""
	}
	return false, fmt.Sprintf("未见 switch case %q（宿主入口）", proto)
}
