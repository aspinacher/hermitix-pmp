// verify_plugin_example —— 真机验证 examples/plugin：现场编 DLL → 丢进 plugins/ → 真被加载 → 场景跑出数。
//
// README 写着"能跑"，这句必须验。而且判据必须是**行为**：
// "日志里出现了插件名"不够，那可能只是扫到了文件；要看迭代数真的在涨。
//
// 用法：
//
//	go run ./tools/verify/verify_plugin_example
//
// 前置：gcc（能出 DLL 的 C 编译器，见下方 findGCC 的定位逻辑）。
package main

import (
	"context"
	"fmt"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var (
	loadedRe = regexp.MustCompile(`已加载 \d+ 个协议插件: \[([^\]]*)\]`)
	iterRe   = regexp.MustCompile(`迭代[^\d]*?(\d+)`)
	iterJsRe = regexp.MustCompile(`iterations\D+(\d+)`)
	rateRe   = regexp.MustCompile(`错误率\D+([\d.]+)%`)
)

func main() {
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	echoC := filepath.Join(root, "examples", "plugin", "echo", "echo.c")
	pluginDir := filepath.Join(root, "bin", "plugins")
	echoDLL := filepath.Join(pluginDir, "echo.dll")
	scenario := filepath.Join(root, "examples", "plugin", "scenario.yaml")

	if !exists(exe) {
		fail("找不到 %s，先跑 tools\\build\\build.cmd", exe)
	}
	if !exists(echoC) {
		fail("找不到 %s", echoC)
	}

	gcc := findGCC()
	if gcc == "" {
		fail("找不到 gcc。装一个能出 DLL 的 C 编译器：\n" +
			"  winget install BrechtSanders.WinLibs.POSIX.UCRT --source winget " +
			"--accept-package-agreements --accept-source-agreements --disable-interactivity\n" +
			"（portable 包不进 PATH，本脚本会自动去 WinGet Packages 下翻）")
	}

	// 1. 编译 DLL
	step(1, fmt.Sprintf("编译 echo.dll（%s）", gcc))
	if err := os.MkdirAll(pluginDir, 0o755); err != nil {
		fail("建插件目录失败: %v", err)
	}
	// 先清掉旧的：Windows 上 DLL 被加载过就删不掉，
	// 不清会让"这次到底加载的是哪个"说不清。
	if exists(echoDLL) {
		if err := os.Remove(echoDLL); err != nil {
			fail("删不掉旧 DLL（可能正被加载）: %v", err)
		}
	}

	var outBuf, errBuf strings.Builder
	cc := exec.Command(gcc, "-shared", "-o", echoDLL, echoC)
	cc.Stdout = &outBuf
	cc.Stderr = &errBuf
	if err := cc.Run(); err != nil {
		fmt.Print(outBuf.String())
		fmt.Print(errBuf.String())
		fail("gcc 编译失败（本机若无 gcc，见 README 的安装说明）")
	}
	n := int64(0)
	if st, err := os.Stat(echoDLL); err == nil {
		n = st.Size()
	}
	fmt.Printf("  编译成功，%d 字节\n", n)

	// 2. 跑场景，抓日志
	step(2, "跑场景，看插件是否真被加载")
	out := runEngine(exe, scenario, root, 120*time.Second)
	_ = os.WriteFile(filepath.Join(root, "bin", "plugin-verify.log"), []byte(out), 0o644)

	m := loadedRe.FindStringSubmatch(out)
	if m == nil {
		fmt.Print(tail(out, 3000))
		fail("日志里没有'已加载 N 个协议插件'——插件目录没被扫到")
	}
	loaded := m[1]
	fmt.Printf("  已加载: [%s]\n", loaded)
	if !strings.Contains(loaded, "echo") {
		fail("回声插件没被加载，实得 %q", loaded)
	}

	step(3, "压测是否真的跑出迭代（不是只看日志）")
	// iteration 行的形状随报表版本变，抓任意"迭代"数字即可。
	nums := allInts(iterRe, out)
	if len(nums) == 0 {
		// 兜底：抓最终汇总里的 iterations
		nums = allInts(iterJsRe, out)
	}
	if len(nums) == 0 {
		fmt.Print(tail(out, 3000))
		fail("报表里找不到迭代数——可能压测压根没跑起来")
	}
	total := nums[0]
	for _, v := range nums {
		if v > total {
			total = v
		}
	}
	fmt.Printf("  最大迭代数: %d\n", total)
	if total <= 0 {
		fail("迭代数为 0，压测没真跑")
	}

	step(4, "检查点必须过（这是插件 do() 真的执行了的唯一证据）")
	// plugin-demo.lua 里有 api.check("驱动返回 200", res.status == 200)。
	// 迭代跑了但 check 全失败，仍然可能是插件压根没被调用；
	// 反过来错误率为 0 就说明 check 真的过了——即 res.status 真的是 200。
	rm := rateRe.FindStringSubmatch(out)
	if rm == nil {
		fail("报表里找不到错误率")
	}
	rate, _ := strconv.ParseFloat(rm[1], 64)
	fmt.Printf("  错误率: %s%%\n", rm[1])
	if rate > 0 {
		for _, bad := range []string{"驱动返回 200", "check", "status"} {
			if strings.Contains(out, bad) {
				fmt.Print(tail(out, 3000))
				break
			}
		}
		fail("错误率不为 0：脚本里的 check(res.status == 200) 没全过，" +
			"说明插件的 do() 没返回预期结果")
	}

	fmt.Println("\n=== 通过 ===")
	fmt.Printf("结论: 现场编译 → 丢进 bin/plugins → 真被加载 → 场景跑出 %d 次迭代"+
		" → check(status==200) 全过\n", total)
}

// findGCC 找 gcc，不假设它在 PATH 上。
//
// docs/15 §5.4 记过这个坑：winget 装的是 portable 包，
// WinGet\Links 下没有可执行别名，新开的 shell 里 where gcc 找不到，
// 别据此判断"没装上"。所以这里主动去 WinGet Packages 下翻。
func findGCC() string {
	if p, err := exec.LookPath("gcc"); err == nil {
		return p
	}
	base := filepath.Join(localAppData(), "Microsoft", "WinGet", "Packages")
	st, err := os.Stat(base)
	if err != nil || !st.IsDir() {
		return ""
	}
	found := ""
	_ = filepath.WalkDir(base, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil // 读不了的子树跳过
		}
		if d.IsDir() {
			// logs/temp 纯属安装残留，剪掉省时间
			switch strings.ToLower(d.Name()) {
			case "logs", "temp":
				return filepath.SkipDir
			}
			return nil
		}
		// mingw64\bin 比顶层深一层，浅遍历会漏（同上文档）；
		// 编译器目录习惯叫 bin，其它目录里的 gcc.exe 不是我们要的。
		if d.Name() == "gcc.exe" && filepath.Base(filepath.Dir(path)) == "bin" {
			found = path
			return fs.SkipAll
		}
		return nil
	})
	return found
}

// runEngine 跑一次引擎并合并 stdout/stderr；超时当场失败。
func runEngine(exe, scenario, root string, timeout time.Duration) string {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, exe, "run", scenario)
	cmd.Dir = root
	var stdout, stderr strings.Builder
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	err := cmd.Run()
	if ctx.Err() == context.DeadlineExceeded {
		fail("场景 %d 秒内没跑完", int(timeout.Seconds()))
	}
	_ = err // 非零退出码不影响本脚本判定：判据是日志内容与迭代数
	return stdout.String() + stderr.String()
}

// allInts 抓正则第一个捕获组的全部整数。
func allInts(re *regexp.Regexp, s string) []int {
	var out []int
	for _, m := range re.FindAllStringSubmatch(s, -1) {
		if v, err := strconv.Atoi(m[1]); err == nil {
			out = append(out, v)
		}
	}
	return out
}

func step(n int, msg string) {
	fmt.Printf("\n=== %d. %s ===\n", n, msg)
}

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

func localAppData() string {
	return os.Getenv("LOCALAPPDATA")
}

// tail 取最后 n 个**字符**（按 rune 切，避免把中文切出乱码）。
func tail(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[len(r)-n:])
}

// fail 打印失败原因并以 1 退出——校验脚本的退出码就是 CI 的判定依据。
func fail(format string, args ...any) {
	fmt.Printf("\n!!! 失败: "+format+"\n", args...)
	os.Exit(1)
}

// repoRoot 向上找 go.mod，与 build 工具同一规则——脚本挪位置不指错根。
func repoRoot() string {
	dir, _ := os.Getwd()
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fmt.Printf("!!! 向上找不到 go.mod(从 %s)\n", dir)
			os.Exit(1)
		}
		dir = parent
	}
}
