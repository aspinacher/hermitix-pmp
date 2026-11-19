package capacity

import (
	"fmt"
	"os"
	"strings"
)

// Run 入口。
func Run(args []string) int {
	var tps float64 = -1
	delayMs := -1
	jitterMs := 0
	impl := "java"
	scope := "split"
	spec := ""
	selfCheck := false

	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() (string, bool) {
			if i+1 < len(args) {
				i++
				return args[i], true
			}
			return "", false
		}
		switch {
		case a == "--self-check":
			selfCheck = true
		case a == "-h" || a == "--help":
			usage()
			return 0
		case a == "--tps" || a == "--delay-ms" || a == "--jitter-ms":
			v, ok := next()
			if !ok {
				fmt.Fprintf(os.Stderr, "%s 需要一个值\n", a)
				return 2
			}
			n, err := atoiStrict(v)
			if err != nil {
				fmt.Fprintf(os.Stderr, "%s 参数不是整数: %s\n", a, v)
				return 2
			}
			switch a {
			case "--tps":
				tps = float64(n)
			case "--delay-ms":
				delayMs = n
			case "--jitter-ms":
				jitterMs = n
			}
		case strings.HasPrefix(a, "--tps="):
			v, err := parseFloatStrict(trim(a, "--tps="))
			if err != nil {
				fmt.Fprintf(os.Stderr, "--tps 参数不是数字: %s\n", trim(a, "--tps="))
				return 2
			}
			tps = v
		case strings.HasPrefix(a, "--delay-ms="):
			v, err := atoiStrict(trim(a, "--delay-ms="))
			if err != nil {
				fmt.Fprintf(os.Stderr, "--delay-ms 参数不是整数\n")
				return 2
			}
			delayMs = v
		case strings.HasPrefix(a, "--jitter-ms="):
			v, err := atoiStrict(trim(a, "--jitter-ms="))
			if err != nil {
				fmt.Fprintf(os.Stderr, "--jitter-ms 参数不是整数\n")
				return 2
			}
			jitterMs = v
		case a == "--impl":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--impl 需要一个值")
				return 2
			}
			impl = v
		case strings.HasPrefix(a, "--impl="):
			impl = trim(a, "--impl=")
		case a == "--scope":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--scope 需要一个值")
				return 2
			}
			scope = v
		case strings.HasPrefix(a, "--scope="):
			scope = trim(a, "--scope=")
		case strings.HasPrefix(a, "--spec="):
			spec = trim(a, "--spec=")
		case a == "--spec":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--spec 需要一个值")
				return 2
			}
			spec = v
		default:
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		}
	}

	if selfCheck {
		return SelfCheck(os.Stdout)
	}

	if tps < 0 || delayMs < 0 {
		fmt.Println("必须给 --tps 与 --delay-ms（或用 --self-check）")
		return 1
	}
	if tps <= 0 || delayMs < 0 {
		fmt.Println("tps 须 > 0，delay-ms 须 >= 0")
		return 1
	}

	overhead, ok := overheadFor(scope, impl)
	if !ok {
		fmt.Printf("未知口径/实现: %s/%s（scope ∈ split|samebox，impl ∈ java|go）\n", scope, impl)
		return 2
	}

	conc, err := ConcurrencyFor(tps, delayMs, jitterMs, scope, impl)
	if err != nil {
		fmt.Println(err)
		return 1
	}
	perReq := PerRequestMs(delayMs, jitterMs, overhead)

	fmt.Println("== 并发反推（Little 定律，已实测标定）==")
	fmt.Printf("   目标 TPS      : %.0f req/s\n", tps)
	if jitterMs > 0 {
		fmt.Printf("   响应延时      : %dms + 抖动 [0,%d]ms（均值 +%.1fms）\n",
			delayMs, jitterMs, float64(jitterMs)/2.0)
	} else {
		fmt.Printf("   响应延时      : %dms\n", delayMs)
	}
	fmt.Printf("   每请求开销    : %dms（%s 口径 / %s 实现）\n", overhead, scope, impl)
	fmt.Printf("   ⇒ 有效单请求  : %.1fms\n", perReq)
	fmt.Printf("   ⇒ 所需并发    : %.0f\n", conc)
	if jitterMs > 0 {
		lo := tps * float64(delayMs+overhead) / 1000.0
		hi := tps * float64(delayMs+jitterMs+overhead) / 1000.0
		fmt.Printf("      （jitter 使并发需求在 %.0f ~ %.0f 间波动，取中值 %.0f）\n", lo, hi, conc)
	}

	ceiling := serverCeiling[impl]
	if tps > ceiling {
		fmt.Printf("\n   ⚠ 目标 TPS 超过单实例 4C8G 的服务端实测上限（%.0f）——\n", ceiling)
		fmt.Println("     需要多实例/扩规格，或确认对端能接受更低 TPS。")
	} else {
		fmt.Printf("\n   ✓ 目标 TPS 在单实例 4C8G 服务端能力内（上限 %.0f，用掉 %.0f%%）。\n",
			ceiling, tps/ceiling*100)
	}

	fmt.Println("\n   注：本工具答的是**客户端并发**；服务端能撑多少看它自己的规格。")
	if spec != "" {
		fmt.Printf("   规格备注：%s\n", spec)
	}
	return 0
}

func usage() {
	fmt.Println("用法: hutil capacity --tps N --delay-ms N [选项]")
	fmt.Println()
	fmt.Println("  --tps N          目标 TPS（每秒请求数）")
	fmt.Println("  --delay-ms N     每响应延时基准（ms）")
	fmt.Println("  --jitter-ms N    延时抖动上界（ms）；>0 则实际延时在 [base, base+jitter] 均匀分布")
	fmt.Println("  --impl java|go   被测实现（仅 samebox 口径下影响开销取值），默认 java")
	fmt.Println("  --scope split|samebox  压测口径；split=客户端独享机器（默认，开销约 1ms），")
	fmt.Println("                   samebox=客户端与服务端同机（开销约 10ms，老口径）")
	fmt.Println("  --spec 备注      服务端规格备注（仅输出文案，不参与计算）")
	fmt.Println("  --self-check     用《04》§3.4 的实测数据对拍计算口径（回归护栏），随后退出")
	fmt.Println()
	fmt.Println("本工具答的是**客户端并发**；服务端能撑多少看它自己的规格（4C8G 约 87~90k）。")
}
