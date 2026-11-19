package containerperf

import (
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
)

// Run CLI 入口。
func Run(args []string) int {
	c := &cfg{
		delays:    []int{0, 50, 100, 200, 500},
		levels:    []int{64, 256, 512, 1024, 2048, 4096},
		duration:  10,
		warmup:    2,
		repeats:   1,
		probeSecs: 10,
		cpus:      "4",
		memory:    "8g",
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
			usage()
			return 0
		case a == "--delay-ms":
			v, _ := next()
			lv, err := parseIntList(v, "--delay-ms")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.delays = lv
		case hasPrefix(a, "--delay-ms="):
			lv, err := parseIntList(cut(a, "--delay-ms="), "--delay-ms")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.delays = lv
		case a == "--concurrency" || a == "-c":
			v, _ := next()
			lv, err := parseIntList(v, "--concurrency")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.levels = lv
		case hasPrefix(a, "--concurrency=") || hasPrefix(a, "-c="):
			v := cut(a, "--concurrency=")
			if len(v) == len(a) {
				v = cut(a, "-c=")
			}
			lv, err := parseIntList(v, "--concurrency")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.levels = lv
		case a == "--duration" || a == "-d":
			v, _ := next()
			f, err := mustFloat(v, "--duration")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.duration = f
		case hasPrefix(a, "--duration=") || hasPrefix(a, "-d="):
			v := cut(a, "--duration=")
			if len(v) == len(a) {
				v = cut(a, "-d=")
			}
			f, err := mustFloat(v, "--duration")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.duration = f
		case a == "--warmup" || a == "-w":
			v, _ := next()
			f, err := mustFloat(v, "--warmup")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.warmup = f
		case hasPrefix(a, "--warmup=") || hasPrefix(a, "-w="):
			v := cut(a, "--warmup=")
			if len(v) == len(a) {
				v = cut(a, "-w=")
			}
			f, err := mustFloat(v, "--warmup")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.warmup = f
		case a == "--repeats":
			v, _ := next()
			n, err := mustInt(v, "--repeats")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.repeats = n
		case hasPrefix(a, "--repeats="):
			n, err := mustInt(cut(a, "--repeats="), "--repeats")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.repeats = n
		case a == "--server-probe-seconds":
			v, _ := next()
			f, err := mustFloat(v, "--server-probe-seconds")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.probeSecs = f
		case hasPrefix(a, "--server-probe-seconds="):
			f, err := mustFloat(cut(a, "--server-probe-seconds="), "--server-probe-seconds")
			if err != nil {
				fmt.Fprintln(os.Stderr, err)
				return 2
			}
			c.probeSecs = f
		case a == "--cpus":
			v, _ := next()
			c.cpus = v
		case hasPrefix(a, "--cpus="):
			c.cpus = cut(a, "--cpus=")
		case a == "--memory":
			v, _ := next()
			c.memory = v
		case hasPrefix(a, "--memory="):
			c.memory = cut(a, "--memory=")
		case a == "--target":
			v, _ := next()
			target = v
		case hasPrefix(a, "--target="):
			target = cut(a, "--target=")
		case a == "--keep":
			c.keep = true
		default:
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		}
	}

	if target != "java" && target != "go" {
		fmt.Fprintf(os.Stderr, "--target 仅支持 java / go，得到 %s\n（**无 rust**：本环境产不出 linux 二进制，见 --help）\n", target)
		return 2
	}
	if len(c.delays) == 0 || len(c.levels) == 0 {
		fmt.Fprintln(os.Stderr, "--delay-ms 与 --concurrency 都至少要给一个值")
		return 2
	}

	cpus, memory = c.cpus, c.memory

	// **--target go 在 main 上结构性不可用**：lang-go 源码随三条语言实现一起在
	// \`preview/multi-lang\` 分支（main 只保留仓库根 Maven 工程）。
	if target == "go" {
		if _, err := os.Stat(filepath.Join("impl", "go")); err != nil {
			fmt.Fprintf(os.Stderr,
				"--target go 需要 impl/go，但 main 上只保留仓库根 Maven 工程（三条语言实现在 preview/multi-lang 分支）。\n"+
					"请切到该分支再跑：git checkout preview/multi-lang && hutil container-perf --target go\n"+
					"（main 上可用：--target java）\n")
			return exitNotApplicable
		}
		activePath = goPingPath
	}

	// jar 路径：glob 找（版本号会变，别写死——Python 版曾硬编码 0.1.1，升版后找不到 jar）
	jarGlob := filepath.Join("impl", "java", "target", "hermitix-*.jar")
	jarPath = resolveJar(jarGlob)
	if jarPath == "" {
		fmt.Printf("未找到 fat jar: %s\n请先 hutil build clean 再 hutil build package（两个子命令，连写会报错）\n", jarGlob)
		return 1
	}

	// Docker 必须可用
	if rc, _ := dockerRun("docker", "info", "--format", "{{.ServerVersion}}"); rc != 0 {
		fmt.Println("Docker 不可用")
		return 1
	}

	exe, err := buildLoadclient(filepath.Join("tools", "loadclient"))
	if err != nil {
		fmt.Println(err)
		return 1
	}

	root := rootDir()
	overlayDir := filepath.Join(".tmp", "container-perf")
	if err := os.MkdirAll(overlayDir, 0o755); err != nil {
		fmt.Println("建临时目录失败:", err)
		return 1
	}
	overlayYAML := filepath.Join(overlayDir, "application-httpServer.yaml")

	cores := runtime.NumCPU()
	fmt.Println("== 容器化压测 ==")
	fmt.Printf("   服务端: %sC / %s 容器 (%s)\n", cpus, memory, image)
	fmt.Printf("   客户端: 宿主 %d 核 (loadclient, 非 GIL)\n", cores)
	fmt.Printf("   延时档 %v | 并发档 %v\n", c.delays, c.levels)
	fmt.Println("   每档另用服务端 /metrics 交叉验证")

	removeContainer()
	var rows []row
	defer func() {
		if c.keep {
			fmt.Printf("容器已保留: docker logs %s ; docker rm -f %s\n", container, container)
			return
		}
		removeContainer()
	}()

	for idx, delay := range c.delays {
		if c.keep && idx > 0 {
			fmt.Println("（--keep 已保留容器，仅跑第一档；要跑全档请去掉 --keep）")
			break
		}
		if err := writeFile(overlayYAML,
			"hermitix:\n  httpServer:\n    responseDelayMs: "+strconv.Itoa(delay)+"\n"); err != nil {
			fmt.Println("写 overlay 失败:", err)
			return 1
		}

		var starter func(string) (bool, error)
		if target == "go" {
			starter = startGoAdapter(root, overlayDir)
		} else {
			starter = func(o string) (bool, error) { return startJava(o, "") }
		}
		ok, err := starter(overlayYAML)
		if err != nil {
			fmt.Println("延时", delay, "ms: 容器启动失败:", err)
			removeContainer()
			continue
		}
		if !ok {
			fmt.Printf("延时 %dms: 容器内服务未就绪，跳过\n", delay)
			removeContainer()
			continue
		}
		if !verifyDelay(delay, 6) {
			fmt.Printf("延时 %dms: 容器内延时未生效（探测请求耗时不够），跳过本档\n", delay)
			removeContainer()
			continue
		}

		fmt.Printf("-- 延时 %dms %s\n", delay, dash(46))
		fmt.Printf("%8s %13s %13s %9s %10s\n", "并发", "客户端r/s", "服务端r/s", "p50", "传输错误")
		var cleanBest, allBest float64
		for _, cc := range c.levels {
			r := bestOf(exe, cc, c.duration, c.warmup, c.repeats)
			if r == nil {
				continue
			}
			srv := "n/a"
			if r.hasSrv {
				srv = fmt.Sprintf("%.1f", r.srvRate)
			}
			fmt.Printf("%8d %13.1f %13s %8.0fms %10d\n",
				cc, r.tps, srv, float64(r.p50)/1000.0, r.errors)
			eff := rateOf(r)
			if eff > allBest {
				allBest = eff
			}
			if r.errors == 0 && eff > cleanBest {
				cleanBest = eff
			}
		}
		rows = append(rows, row{delay: delay, clean: cleanBest, all: allBest})
		fmt.Printf("  => 零错误最高 %.0f r/s | 含错误最高 %.0f r/s\n\n", cleanBest, allBest)

		if !c.keep {
			removeContainer()
		}
	}

	printSummary(rows, c)
	return 0
}

// row 一档延时的汇总。
type row struct {
	delay int
	clean float64
	all   float64
}

func printSummary(rows []row, c *cfg) {
	fmt.Println("== 汇总（容器，优先服务端口径）==")
	fmt.Printf("%8s %16s %16s %14s\n", "延时", "零错误最高", "含错误最高", "每并发产出")
	for _, r := range rows {
		per := 0.0
		if len(c.levels) > 0 && c.levels[len(c.levels)-1] > 0 {
			per = r.all / float64(c.levels[len(c.levels)-1])
		}
		fmt.Printf("%7dms %16.0f %16.0f %14.2f\n", r.delay, r.clean, r.all, per)
	}
}

func writeFile(path, content string) error {
	return os.WriteFile(path, []byte(content), 0o644)
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

func hasPrefix(s, prefix string) bool { return len(s) >= len(prefix) && s[:len(prefix)] == prefix }

func cut(s, prefix string) string {
	if len(s) > len(prefix) {
		return s[len(prefix):]
	}
	return ""
}

func parseIntList(s, name string) ([]int, error) {
	var out []int
	for _, part := range splitOn(s, ",") {
		if part == "" {
			continue
		}
		n, err := strconv.Atoi(part)
		if err != nil {
			return nil, fmt.Errorf("%s 含非整数: %s", name, part)
		}
		out = append(out, n)
	}
	return out, nil
}

func splitOn(s, sep string) []string {
	var out []string
	cur := ""
	for _, r := range s {
		if string(r) == sep {
			out = append(out, cur)
			cur = ""
			continue
		}
		cur += string(r)
	}
	return append(out, cur)
}

func dash(n int) string {
	s := ""
	for i := 0; i < n; i++ {
		s += "-"
	}
	return s
}

func usage() {
	fmt.Println("用法: hutil container-perf [选项]")
	fmt.Println()
	fmt.Println("  --delay-ms 0,50,100,200,500   延时档（ms）")
	fmt.Println("  -c, --concurrency 64,256,...   并发档")
	fmt.Println("  -d, --duration SEC             每并发级测量时长（默认 10）")
	fmt.Println("  -w, --warmup SEC               每级预热（默认 2）")
	fmt.Println("  --repeats N                    每档重复次数取最优（**判收益至少给 3**：本机单次抖动可达 2.2 倍）")
	fmt.Println("  --cpus N / --memory MEM        容器规格（规格扫描用）")
	fmt.Println("  --target java|go               被测实现（无 rust，见下）")
	fmt.Println("  --keep                         跑完不拆容器")
	fmt.Println()
	fmt.Println("**无 rust**：本环境产不出 linux 二进制（三条路已试尽）：")
	fmt.Println("  ① 宿主 rustup 装 linux target —— 内网镜像缺 rust-std（404）；")
	fmt.Println("  ② 挂宿主 registry 进 rust:1-slim 容器 --offline 构建 —— 解析失败；")
	fmt.Println("  ③ 容器内联网 —— 无外网。补 Rust 列需 crates.io 可达或现成二进制。")
}
