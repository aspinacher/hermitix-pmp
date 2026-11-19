package loadtest

import (
	"fmt"
	"os"
	"os/exec"
)

// Run CLI 入口。
//
// 目前实现 **http / tcp / mq** 三个 Java target，压的是**已在跑的实例**
// （用 --no-boot；自动起服务尚未迁移）。
// lang-go / lang-rust：Python 版在 main 上必崩（impl/go 不存在 → traceback），
// 本实现改为**明确指路 + exit 3**（与 check_lang 的既有约定一致）。
func Run(args []string) int {
	cfg, err := parseArgs(args)
	if err == errHelp {
		usage()
		return 0
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		usage()
		return 2
	}

	// lang-* 在 main 上结构性不可用
	if isLangTarget(cfg.target) && !langImplMissing(cfg.target) {
		return exitNotApplicable
	}

	if !cfg.noBoot {
		fmt.Println("自动起服务尚未迁移：请先起实例，再用 --no-boot 压它；")
		fmt.Println("（python -m tools.run httpServer，或保持 Python 版 load_test。）")
		return 1
	}

	driverTarget := cfg.target
	if isLangTarget(driverTarget) {
		driverTarget = "http"
	}
	port := cfg.port
	if port == 0 {
		port = defaultPort[cfg.target]
	}
	path := cfg.path
	if path == "" {
		switch {
		case isLangTarget(cfg.target):
			path = langHTTPPath
		case driverTarget == "http":
			path = defaultHTTPPath
		}
	}

	fmt.Printf("== 挡板负载测试 ==  target=%s  port=%d  (%s)\n",
		cfg.target, port, describeTarget(driverTarget, path))
	fmt.Printf("   并发=%v  进程=%d  预热=%gs/级  测量=%gs/级\n",
		cfg.levels, cfg.processes, cfg.warmup, cfg.duration)

	var rows []row
	for _, c := range cfg.levels {
		if cfg.warmup > 0 {
			runPhase(driverTarget, port, path, c, cfg.warmup)
		}
		var before int
		var hasBefore, hasAfter bool
		var after int
		if !cfg.noBoot {
			before, hasBefore = metricsTotal(cfg.metricsPort)
		}
		pr := runPhase(driverTarget, port, path, c, cfg.duration)
		if !cfg.noBoot {
			after, hasAfter = metricsTotal(cfg.metricsPort)
		}

		r := row{c: c, s: summarize(pr)}
		el := r.s.elapsed.Seconds()
		if hasBefore && hasAfter && el > 0 {
			r.serverTPS = float64(after-before) / el
			r.hasServer = true
		}
		rows = append(rows, r)
	}

	printRows(rows, cfg)
	return 0
}

func isLangTarget(t string) bool {
	return len(t) > 5 && t[:5] == "lang-"
}

func describeTarget(driverTarget, path string) string {
	switch driverTarget {
	case "http":
		return path
	case "mq":
		return mqDestination
	default:
		return "echo"
	}
}

func printRows(rows []row, cfg *config) {
	fmt.Println()
	if len(rows) == 1 {
		r := rows[0]
		errRate := 0.0
		if r.s.n+r.s.errors > 0 {
			errRate = float64(r.s.errors) / float64(r.s.n+r.s.errors) * 100
		}
		fmt.Printf("  客户端：%d 次  |  %.1f req/s  |  错误 %d (%.2f%%)  用时 %.2fs\n",
			r.s.n, r.s.tps, r.s.errors, errRate, r.s.elapsed.Seconds())
		if r.s.n > 0 {
			fmt.Printf("  延迟：  p50 %s  p90 %s  p99 %s  min %s  max %s  avg %s\n",
				ms(r.s.p50), ms(r.s.p90), ms(r.s.p99), ms(r.s.min), ms(r.s.max), ms(r.s.avg))
		}
		if r.hasServer {
			fmt.Printf("  服务端：/metrics 计数增量  →  %.1f req/s（服务端视角，比客户端可信）\n", r.serverTPS)
		} else if !cfg.noBoot {
			fmt.Println("  服务端：/metrics 不可读（监控端口未开？），跳过交叉核对")
		}
		return
	}

	fmt.Printf("  %6s %14s %14s %9s %9s %7s\n", "并发", "客户端 req/s", "服务端 req/s", "p50", "p99", "错误")
	for _, r := range rows {
		st := "—"
		if r.hasServer {
			st = fmt.Sprintf("%.1f", r.serverTPS)
		}
		fmt.Printf("  %6d %14.1f %14s %9s %9s %7d\n",
			r.c, r.s.tps, st, ms(r.s.p50), ms(r.s.p99), r.s.errors)
	}
	fmt.Println("  看服务端 req/s 一列：走平或下降即该实例的吞吐拐点（再往上加并发只增延迟）。")
}

var _ = exec.Command
