package loadtest

import (
	"fmt"
	"os"
)

// config 命令行配置。
type config struct {
	target      string
	levels      []int
	duration    float64
	warmup      float64
	port        int
	path        string
	metricsPort int
	processes   int
	client      string
	noBoot      bool
	langThreads int
	serverArgs  []string
	delayMs     int
	jitterMs    int
}

const metricsPortDefault = 19999

// parseArgs 解析命令行；返回 (nil, errHelp) 表示用户要看帮助。
func parseArgs(args []string) (*config, error) {
	cfg := &config{
		target:      "http",
		duration:    10,
		warmup:      2,
		metricsPort: metricsPortDefault,
		processes:   1,
		client:      "go",
	}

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
		case a == "-h" || a == "--help":
			return nil, errHelp
		case a == "--target":
			v, _ := next()
			cfg.target = v
		case matchFlag(a, "--target="):
			cfg.target = strip(a, "--target=")
		case a == "--concurrency" || a == "-c":
			v, _ := next()
			lv, err := parseLevels(v)
			if err != nil {
				return nil, err
			}
			cfg.levels = lv
		case matchFlag(a, "--concurrency=") || matchFlag(a, "-c="):
			v := strip(a, "--concurrency=")
			if len(v) == len(a) {
				v = strip(a, "-c=")
			}
			lv, err := parseLevels(v)
			if err != nil {
				return nil, err
			}
			cfg.levels = lv
		case a == "--duration" || a == "-d":
			v, _ := next()
			f, err := parseFloatStrict(v, "--duration")
			if err != nil {
				return nil, err
			}
			cfg.duration = f
		case matchFlag(a, "--duration=") || matchFlag(a, "-d="):
			v := strip(a, "--duration=")
			if len(v) == len(a) {
				v = strip(a, "-d=")
			}
			f, err := parseFloatStrict(v, "--duration")
			if err != nil {
				return nil, err
			}
			cfg.duration = f
		case a == "--warmup" || a == "-w":
			v, _ := next()
			f, err := parseFloatStrict(v, "--warmup")
			if err != nil {
				return nil, err
			}
			cfg.warmup = f
		case matchFlag(a, "--warmup=") || matchFlag(a, "-w="):
			v := strip(a, "--warmup=")
			if len(v) == len(a) {
				v = strip(a, "-w=")
			}
			f, err := parseFloatStrict(v, "--warmup")
			if err != nil {
				return nil, err
			}
			cfg.warmup = f
		case a == "--port" || a == "-p":
			v, _ := next()
			n, err := parseIntStrict(v, "--port")
			if err != nil {
				return nil, err
			}
			cfg.port = n
		case matchFlag(a, "--port=") || matchFlag(a, "-p="):
			v := strip(a, "--port=")
			if len(v) == len(a) {
				v = strip(a, "-p=")
			}
			n, err := parseIntStrict(v, "--port")
			if err != nil {
				return nil, err
			}
			cfg.port = n
		case a == "--path":
			v, _ := next()
			cfg.path = v
		case matchFlag(a, "--path="):
			cfg.path = strip(a, "--path=")
		case a == "--metrics-port":
			v, _ := next()
			n, err := parseIntStrict(v, "--metrics-port")
			if err != nil {
				return nil, err
			}
			cfg.metricsPort = n
		case matchFlag(a, "--metrics-port="):
			n, err := parseIntStrict(strip(a, "--metrics-port="), "--metrics-port")
			if err != nil {
				return nil, err
			}
			cfg.metricsPort = n
		case a == "--processes" || a == "-P":
			v, _ := next()
			n, err := parseIntStrict(v, "--processes")
			if err != nil {
				return nil, err
			}
			cfg.processes = n
		case matchFlag(a, "--processes=") || matchFlag(a, "-P="):
			v := strip(a, "--processes=")
			if len(v) == len(a) {
				v = strip(a, "-P=")
			}
			n, err := parseIntStrict(v, "--processes")
			if err != nil {
				return nil, err
			}
			cfg.processes = n
		case a == "--client":
			v, _ := next()
			cfg.client = v
		case matchFlag(a, "--client="):
			cfg.client = strip(a, "--client=")
		case a == "--no-boot":
			cfg.noBoot = true
		case a == "--lang-threads":
			v, _ := next()
			n, err := parseIntStrict(v, "--lang-threads")
			if err != nil {
				return nil, err
			}
			cfg.langThreads = n
		case matchFlag(a, "--lang-threads="):
			n, err := parseIntStrict(strip(a, "--lang-threads="), "--lang-threads")
			if err != nil {
				return nil, err
			}
			cfg.langThreads = n
		case a == "--server-arg":
			v, _ := next()
			cfg.serverArgs = append(cfg.serverArgs, v)
		case matchFlag(a, "--server-arg="):
			cfg.serverArgs = append(cfg.serverArgs, strip(a, "--server-arg="))
		case a == "--response-delay-ms":
			v, _ := next()
			n, err := parseIntStrict(v, "--response-delay-ms")
			if err != nil {
				return nil, err
			}
			cfg.delayMs = n
		case matchFlag(a, "--response-delay-ms="):
			n, err := parseIntStrict(strip(a, "--response-delay-ms="), "--response-delay-ms")
			if err != nil {
				return nil, err
			}
			cfg.delayMs = n
		case a == "--delay-jitter-ms":
			v, _ := next()
			n, err := parseIntStrict(v, "--delay-jitter-ms")
			if err != nil {
				return nil, err
			}
			cfg.jitterMs = n
		case matchFlag(a, "--delay-jitter-ms="):
			n, err := parseIntStrict(strip(a, "--delay-jitter-ms="), "--delay-jitter-ms")
			if err != nil {
				return nil, err
			}
			cfg.jitterMs = n
		default:
			return nil, fmt.Errorf("未知参数: %s", a)
		}
	}

	// 目标合法性
	switch cfg.target {
	case "http", "tcp", "mq", "lang-go", "lang-rust":
	default:
		return nil, fmt.Errorf("--target 仅支持 http / tcp / mq / lang-go / lang-rust，得到 %s", cfg.target)
	}
	switch cfg.client {
	case "python", "go":
	default:
		return nil, fmt.Errorf("--client 仅支持 python / go，得到 %s", cfg.client)
	}
	if len(cfg.levels) == 0 {
		cfg.levels = []int{32} // 与 Python 版一致的默认并发
	}
	if cfg.processes < 1 {
		return nil, fmt.Errorf("--processes 至少为 1")
	}
	return cfg, nil
}

func matchFlag(a, flag string) bool { return len(a) >= len(flag) && a[:len(flag)] == flag }

func strip(a, flag string) string {
	if len(a) > len(flag) {
		return a[len(flag):]
	}
	return ""
}

func usage() {
	fmt.Println("用法: hutil load-test [选项]")
	fmt.Println()
	fmt.Println("目标与并发:")
	fmt.Println("  --target http|tcp|mq|lang-go|lang-rust   被测目标（默认 http）")
	fmt.Println("  -c, --concurrency 8,16,32                并发连接；逗号分隔做**并发扫描**找拐平点")
	fmt.Println("  -d, --duration SEC   每并发级测量时长（默认 10）")
	fmt.Println("  -w, --warmup SEC     每级预热时长（默认 2）")
	fmt.Println()
	fmt.Println("实例与口径:")
	fmt.Println("  -p, --port N         被测端口（默认按 target）")
	fmt.Println("  --metrics-port N     服务端 /metrics 端口（默认 19999）")
	fmt.Println("  --path P             HTTP 路径（默认 http→/api/groupA/ping；lang-*→/api/ping）")
	fmt.Println("  -P, --processes N    客户端进程数（>1 摊并发；**Go 客户端才需要**）")
	fmt.Println("  --client go          Go 客户端（tools/loadclient，非 GIL，压到服务端上限）")
	fmt.Println("  --no-boot            不自动起服务，打已在跑的实例")
	fmt.Println()
	fmt.Println("  --lang-threads N     仅 lang-*：写进配置的 scriptThreads")
	fmt.Println("  --server-arg=-Dk=v   透传给被测服务 JVM 的参数（可重复）")
	fmt.Println("  --response-delay-ms N / --delay-jitter-ms N   被测实例的全局响应延时（pacing）")
	fmt.Println()
	fmt.Println("示例:")
	fmt.Println("  hutil load-test --target http --client go --concurrency 8,16,32,64")
	fmt.Println("  hutil load-test --target tcp --concurrency 64")
	fmt.Println("  hutil load-test --target http --response-delay-ms 100 --client go")
	fmt.Println()
	fmt.Println("口径：服务端 /metrics 计数差 ÷ 真实墙钟 = **服务端视角**，比客户端计数可信。")
	fmt.Println("     Go 客户端可真正压到服务端饱和，暴露服务端上限。")
}

var _ = os.Exit
