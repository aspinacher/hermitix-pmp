// Package containerperf 在 4C8G 容器里起挡板，从宿主压测 —— 量「真实部署规格」下的
// 延时/吞吐上限。
//
// 从 `tools/dev/container_perf.py` 迁来。
//
// ## 为什么需要它
//
// 同机压测（服务端与客户端抢同一批核）会把**压测机的极限**误当成服务端极限。
// 实例：500ms 档在 20 核开发机上只测到 1024 TPS——那只是「512 并发 ÷ 0.5s」的算术结果，
// 并发一往上堆（2048）客户端就报 24 万传输错误、p50 飙到 4.3 秒。
// 而服务端 `/metrics` 显示：那 10 秒里它实收了 4.6 万次请求，**远未到顶**。
//
// 本工具把**服务端关进 4C8G 容器**、**压测客户端留在宿主**，于是：
//   - 客户端有充足 CPU 堆并发，能真的把服务端压到饱和；
//   - 4C8G 是银行容器常见规格，数字比开发机更接近真实部署；
//   - 每档都用**服务端自己的计数器**交叉验证（客户端崩了它才是裁判）。
//
// ## 两个必踩的坑（都在这文件里处理了）
//
//  1. **git-bash 会把 `/opt/...` 改写成 `C:/Program Files/Git/opt/...`**：
//     docker 的 `-w`/挂载点全是绝对路径，必须设 `MSYS_NO_PATHCONV=1` /
//     `MSYS2_ARG_CONV_EXCL=*`，且 `-v` 的宿主路径用 **Windows 风格**（`D:\...`）。
//     Go 的 exec 不经 shell，本就不触发该改写——但这两个环境变量仍然要设，
//     因为我们要 `docker` 的**子进程**（curl 等）行为与 Python 版完全一致。
//  2. **`scripts` 不能只读挂载**：引擎要往里写 `.unpacked/`（运行期 CWD 契约）。
//     故改为挂一份到别处、启动时 `cp -r` 进工作目录。
//
// ## 用法
//
//	hutil container-perf --delay-ms 500            # 单档扫并发
//	hutil container-perf --delay-ms 0,50,100,200,500
//	hutil container-perf --keep                    # 跑完不拆容器
//
// 前提：Docker 可用、本地有 `eclipse-temurin:17-jdk`、fat jar 已打好。
// 容器内**不编译**，挂宿主的同一份 jar。
package containerperf

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
)

// 常量（与 Python 版一致）。
const (
	host         = "127.0.0.1"
	image        = "eclipse-temurin:17-jdk"
	goImage      = "oraclelinux:9-slim"
	container    = "hermitix-perf"
	httpPort     = 11000
	metricsPort  = 19999
	javaPingPath = "/api/groupA/ping" // Java 档：Groovy 样例组
	goPingPath   = "/api/ping"        // Go 档：Lua 夹具
)

// 可被 --cpus/--memory 覆盖（规格扫描用）。
var (
	cpus       = "4"
	memory     = "8g"
	jarPath    string // 从 pom 读版本，别硬编码（曾写死 0.1.1，升版后工具直接找不到 jar）
	scratch    string // 运行期临时目录（.tmp/container-perf），便于测试注入
	target     = "java"
	activePath = javaPingPath
)

// dockerEnv 构造 docker 命令用的环境。
//
// **必须关掉 git-bash 的路径改写**：否则 `-w /opt/...` 会变成
// `C:/Program Files/Git/opt/...`（Python 版为此专门加了这两个变量）。
func dockerEnv() []string {
	env := os.Environ()
	env = append(env,
		"MSYS_NO_PATHCONV=1",
		"MSYS2_ARG_CONV_EXCL=*",
	)
	return env
}

// dockerRun 跑一条 docker 命令，返回 (退出码, 输出)。
func dockerRun(args ...string) (int, string) {
	cmd := exec.Command(args[0], args[1:]...)
	cmd.Env = dockerEnv()
	out, err := cmd.CombinedOutput()
	if err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode(), string(out)
		}
		// 起不来（docker 不在 PATH 等）
		return -1, string(out) + err.Error()
	}
	return 0, string(out)
}

// winPath 把仓库路径转成 Docker Desktop 的 -v 认的**绝对 Windows 风格**路径。
//
// **两个条件都要满足，缺一不可**（本会话两次实测踩到）：
//  1. 必须是**绝对路径**——Docker 明确拒绝相对路径：
//     "impl\java\...jar includes invalid characters for a local volume name"；
//  2. 分隔符必须是**反斜杠**——Docker Desktop 的卷挂载不认 `/d/...`，
//     且 git-bash 会把 `/opt/...` 改写成 `C:/Program Files/Git/opt/...`。
//
// ⚠ **别用 `filepath.ToSlash`**：那正好把反斜杠转成正斜杠，是反的方向
// （我第一版"修绝对路径"时顺手写了它，被测试当场抓住）。
func winPath(p string) string {
	if !filepath.IsAbs(p) {
		p = filepath.Join(rootDir(), p)
	}
	return strings.ReplaceAll(filepath.Clean(p), "/", "\\")
}

func rootDir() string {
	wd, err := os.Getwd()
	if err != nil {
		return "."
	}
	return wd
}

func joinPath(elem ...string) string { return filepath.Join(elem...) }

func atoiOr(s string, def int) int {
	if n, err := strconv.Atoi(strings.TrimSpace(s)); err == nil {
		return n
	}
	return def
}

func mustInt(s, name string) (int, error) {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil {
		return 0, fmt.Errorf("%s 参数不是整数: %s", name, s)
	}
	return n, nil
}

func mustFloat(s, name string) (float64, error) {
	f, err := strconv.ParseFloat(strings.TrimSpace(s), 64)
	if err != nil {
		return 0, fmt.Errorf("%s 参数不是数字: %s", name, s)
	}
	return f, nil
}

// exitNotApplicable = 3：与 check_lang 同一约定（本分支不适用）。
const exitNotApplicable = 3

// resolveJar 按 glob 找 fat jar（版本号会变，别写死）。
func resolveJar(glob string) string {
	ms, err := filepath.Glob(glob)
	if err != nil || len(ms) == 0 {
		return ""
	}
	return ms[0]
}
