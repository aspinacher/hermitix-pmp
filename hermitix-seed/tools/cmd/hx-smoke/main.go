// hx-smoke：一次跑完全部 CLI 顶级命令，输出通过/失败表。
//
// 存在理由：README 的「冒烟」一节曾是 bash/Python 时代的一次性脚本
// （out=$(… timeout …) + PYTHONIOENCODING），既违反「不直连 shell」的项目约定，
// 又会随命令增删腐烂。本工具把「所有 CLI 命令都能跑」变成一条可重复命令：
//
//	hx-smoke            # 跑全部（含 serve 起停探测）
//	hx-smoke -v         # 同步透传每条子进程输出（默认静默只报退出码）
//
// 任一步失败即退出码 1。步骤用闭包惰性求值——后几步依赖前几步的产物
// （批次目录/样例 CSV），构造时它们还不存在。
package main

import (
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

type step struct {
	name       string
	run        func() int
	expectZero bool
	skip       func() string
}

func main() {
	verbose := false
	for _, a := range os.Args[1:] {
		if a == "-v" || a == "--verbose" {
			verbose = true
		}
	}

	root := buildutil.RepoRoot()
	if root == "" {
		buildutil.Die("未找到仓库根目录（向上找不到 pom.xml）")
	}
	hx := filepath.Join(root, "tools", "bin", buildutil.ExeName("hx"))
	if _, err := os.Stat(hx); err != nil {
		buildutil.Die("未找到 tools/bin/hx（先在 tools 下 go build ./cmd/hx）")
	}
	ws := filepath.Join(root, "target", "smoke-ws")
	if err := os.RemoveAll(ws); err != nil {
		buildutil.Die("清理冒烟工作区失败：%v", err)
	}
	// 前置防呆：jar 比源码旧就先打包——否则冒烟验的是旧代码
	// （CLAUDE.md 坑 9 的同款风险，hx-stamp 专职比对时间戳）
	ensureFreshJar(verbose, root)
	script := filepath.Join(ws, "scripts", "客户造数.groovy")
	outputRoot := filepath.Join(ws, "output")

	run := func(args ...string) int {
		return inherit(verbose, append([]string{hx}, args...), root)
	}
	// demo 产出工作区后才有脚本；后续步骤惰性取产物
	batch := func() string { return latestBatch(outputRoot) }
	sampleCsv := func() string { return firstCsv(outputRoot) }
	sampleFixed := func() string { return firstFixed(outputRoot) }

	steps := []step{
		{"demo", func() int { return run("demo", ws) }, true, nil},
		{"run", func() int { return run("run", script, "-w", ws) }, true, nil},
		{"preview", func() int { return run("preview", script, "-n", "2", "-w", ws) }, true, nil},
		{"check", func() int { return run("check", script, "-w", ws) }, true, nil},
		{"verify", func() int { return run("verify", batch()) }, true,
			func() string { return skipIf(batch() == "", "run 未产出批次目录") }},
		{"replay", func() int { return run("replay", batch(), "-w", ws) }, true,
			func() string { return skipIf(batch() == "", "run 未产出批次目录") }},
		{"infer", func() int {
			return run("infer", sampleCsv(), "-o", filepath.Join(ws, "draft.groovy"))
		}, true, func() string { return skipIf(sampleCsv() == "", "run 未产出 CSV 样例") }},
		// diff 自动判别样例类型：定长按字节偏移比、分隔 CSV 按列比（2026-11-14 起）
		{"diff", func() int { return run("diff", sampleFixed(), script, "-w", ws) }, true,
			func() string { return skipIf(sampleFixed() == "", "run 未产出定长样例") }},
		{"param get", func() int {
			return run("param", "get", script, "客户", "custNo")
		}, true, nil},
		{"param set", func() int {
			return run("param", "set", script, "客户", "custNo", "width", "6")
		}, true, nil},
		{"plugin list", func() int { return run("plugin", "list", "-w", ws) }, true, nil},
		{"node list", func() int { return run("node", "list") }, true, nil},
		{"serve", func() int { return serveSmoke(ws) }, true, nil},
	}

	passed, failed := 0, 0
	for _, s := range steps {
		if s.skip != nil {
			if reason := s.skip(); reason != "" {
				fmt.Printf("  [跳过] %-12s %s\n", s.name, reason)
				continue
			}
		}
		code := s.run()
		ok := (code == 0) == s.expectZero
		if ok {
			passed++
			fmt.Printf("  [通过] %-12s (退出码 %d)\n", s.name, code)
		} else {
			failed++
			fmt.Printf("  [失败] %-12s (退出码 %d，期望 %s)\n", s.name, code, expectText(s.expectZero))
		}
	}

	fmt.Printf("\n冒烟结果：通过 %d，失败 %d\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
	fmt.Println("全部 CLI 顶级命令在真实工作区跑通。")
}

/** jar 陈旧（或不存在）则重新打包：冒烟必须验当前源码（坑 9 的防呆内建）。 */
func ensureFreshJar(verbose bool, root string) {
	bin := filepath.Join(root, "tools", "bin")
	stamp := filepath.Join(bin, buildutil.ExeName("hx-stamp"))
	if _, err := os.Stat(stamp); err != nil {
		return // 没构建 hx-stamp 就不做这道检查（不冒然打包）
	}
	if inherit(verbose, []string{stamp}, root) == 0 {
		return
	}
	mvn := filepath.Join(bin, buildutil.ExeName("hx-mvn"))
	if code := inherit(verbose, []string{mvn, "-o", "-q", "-DskipTests", "package"}, root); code != 0 {
		buildutil.Die("jar 过期但重新打包失败（退出码 %d）——冒烟拒绝验旧代码", code)
	}
}

func skipIf(cond bool, reason string) string {
	if cond {
		return reason
	}
	return ""
}

func expectText(zero bool) string {
	if zero {
		return "0"
	}
	return "非 0"
}

/** 找 output 下最新的批次目录（批次名 20261113_034751_B… 字典序即时间序）。 */
func latestBatch(outputRoot string) string {
	entries, err := os.ReadDir(outputRoot)
	if err != nil {
		return ""
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		if e.IsDir() {
			names = append(names, e.Name())
		}
	}
	if len(names) == 0 {
		return ""
	}
	sort.Strings(names)
	return filepath.Join(outputRoot, names[len(names)-1])
}

func firstCsv(outputRoot string) string {
	found := ""
	_ = filepath.Walk(outputRoot, func(p string, info os.FileInfo, err error) error {
		if err == nil && !info.IsDir() && strings.HasSuffix(p, ".csv") {
			found = p
			return filepath.SkipAll
		}
		return nil
	})
	return found
}

/** 定长样例（diff 的形态比对目前只对定长输出实现，见 cli/Main 的 diff）。 */
func firstFixed(outputRoot string) string {
	found := ""
	_ = filepath.Walk(outputRoot, func(p string, info os.FileInfo, err error) error {
		if err == nil && !info.IsDir() && strings.HasSuffix(p, ".txt") {
			found = p
			return filepath.SkipAll
		}
		return nil
	})
	return found
}

/** inherit 转发（与 hx-run 的 RunForward 同口径：不吞输出、退出码透传）；
 *  默认把子进程输出丢进 devnull，-v 时原样透传。 */
func inherit(verbose bool, cmd []string, cwd string) int {
	if !verbose {
		if devnull, err := os.OpenFile(os.DevNull, os.O_WRONLY, 0); err == nil {
			defer devnull.Close()
			stdout, stderr := os.Stdout, os.Stderr
			os.Stdout, os.Stderr = devnull, devnull
			defer func() { os.Stdout, os.Stderr = stdout, stderr }()
		}
	}
	c := exec.Command(cmd[0], cmd[1:]...)
	c.Dir = cwd
	c.Stdout = os.Stdout
	c.Stderr = os.Stderr
	if err := c.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(os.Stderr, "启动失败：%v\n", err)
		return 127
	}
	return 0
}

/** serve 单列：起真实端口探 /api/health 再关闭（长驻进程不能 inherit 等待）。 */
func serveSmoke(ws string) int {
	root := buildutil.RepoRoot()
	port := 18077
	cmd := exec.Command(filepath.Join(root, "tools", "bin", buildutil.ExeName("hx-run")),
		"serve", "-w", ws, "-p", fmt.Sprint(port))
	cmd.Dir = root
	if err := cmd.Start(); err != nil {
		fmt.Printf("  [失败] serve 启动（%v）\n", err)
		return 127
	}
	defer func() {
		_ = cmd.Process.Kill()
		_, _ = cmd.Process.Wait()
	}()
	client := &http.Client{Timeout: 2 * time.Second}
	for i := 0; i < 20; i++ {
		resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d/api/health", port))
		if err == nil {
			body, _ := io.ReadAll(resp.Body)
			resp.Body.Close()
			fmt.Printf("  （/api/health → %s）\n", strings.TrimSpace(string(body)))
			return 0
		}
		time.Sleep(500 * time.Millisecond)
	}
	return 1
}