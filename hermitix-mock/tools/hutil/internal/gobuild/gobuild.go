package gobuild

import (
	"os"
	"runtime"
)

// Go 构建命令的**内存护栏**。
//
// ## 为什么需要它
//
// `go test ./...` / `go build` 默认按**全部核数**并行编译，每个包的编译器进程
// 峰值几百 MB ~ 1GB。核多 + 同时跑 Maven/jlink 时，机器没有余量 ⇒
// Go 编译器 `fatal error: out of memory` **自杀** ⇒ 子进程异常退出 ⇒
// 上层（DSH 的 Job runner）在清理子进程时二次崩溃。
//
// **实测（本机）**：32GB 物理内存、16 核，Docker 占 8.6GB（可用仅 9GB），
// 并行 `go test ./...` 直接 OOM；限并发后稳定。
//
// ## 策略
//
// 1. **限包级并行**：`-p=N`（默认 2）——编译器并发数直接决定峰值内存；
// 2. **限编译并行**：`GOMAXPROCS=N`（同上）——单个包的内部并行度也吃内存；
// 3. **不缓存跨调用**：`GOCACHE` 沿用默认（缓存命中不占峰值内存）。
//
// 想要更快可显式调 `HERMITSIM_GO_PARALLELISM`（但那是在拿内存换速度）。

// Parallelism 返回本次构建允许的并行度（默认 2；环境变量可覆盖）。
func Parallelism() int {
	if v := os.Getenv("HERMITSIM_GO_PARALLELISM"); v != "" {
		if n := atoi(v); n > 0 {
			return n
		}
	}
	return 2
}

// atoi 极简字符串转整数（避免为一个参数引入 strconv 的 import 噪音）。
func atoi(s string) int {
	n := 0
	for _, c := range s {
		if c < '0' || c > '9' {
			return 0
		}
		n = n*10 + int(c-'0')
		if n > 256 {
			return 0
		}
	}
	return n
}

// Env 返回带**限并发环境变量**的环境（追加到 os.Environ 之后）。
//
// 用法：cmd := exec.Command("go", "test", "./..."); cmd.Env = gobuild.Env()
func Env() []string {
	p := Parallelism()
	env := os.Environ()
	env = append(env,
		"GOFLAGS=-p="+itoa(p),
		"GOMAXPROCS="+itoa(p),
	)
	return env
}

// itoa 极简整数转字符串。
func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var buf [8]byte
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	return string(buf[i:])
}

// GoTestArgs 返回 `go test` 的标准参数（限并发 + 明确超时）。
//
// **超时是第二道护栏**：编译器卡住时（如等待网络）不至于无限期占着内存与进程槽。
func GoTestArgs(extra ...string) []string {
	args := []string{"test", "-timeout", "10m"}
	args = append(args, extra...)
	return args
}

// GoBuildArgs 返回 `go build` 的标准参数。
func GoBuildArgs(extra ...string) []string {
	args := []string{"build"}
	args = append(args, extra...)
	return args
}

// CPUs 报告逻辑核数（供诊断输出用）。
func CPUs() int { return runtime.NumCPU() }
