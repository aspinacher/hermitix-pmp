// Package smoke hx seed smoke 的引擎:冒烟命令清单来自 projects.yml 的 smoke 段,
// 每条步骤在真实工作区真跑(非 dry-run),任一步失败整体即失败(蓝本 hx-smoke 语义)。
// 产物依赖用占位符表达:{batch}/{csv}/{fixed} 解析不到时该步跳过并说明原因——
// 与蓝本一致:依赖前序步骤产物,构造时它们还不存在。
package smoke

import (
	"fmt"
	"io"
	"net/http"
	"os"
	stdexec "os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/fileops"
	"hermitix-kit/internal/runner"
)

// ArgCtx 占位符解析上下文。
type ArgCtx struct {
	WS        string // 冒烟工作区绝对路径
	Script    string // {script} 的取值(工作区内的脚本绝对路径)
	OutputDir string // 产出根({batch}/{csv}/{fixed} 在它下面找)
}

// ResolveArg 把单个参数里的占位符换成实际值。
// ok=false 表示含解析不到的产物占位符,调用方整步跳过(reason 说明原因)。
func ResolveArg(arg string, c *ArgCtx) (string, bool, string) {
	out := strings.ReplaceAll(arg, "{ws}", c.WS)
	out = strings.ReplaceAll(out, "{script}", c.Script)
	for _, ph := range []struct {
		name   string
		lookup func() (string, string) // (值, 未命中原因)
	}{
		{"{batch}", func() (string, string) { return newestBatch(c.OutputDir) }},
		{"{csv}", func() (string, string) { return firstFile(c.OutputDir, ".csv") }},
		{"{fixed}", func() (string, string) { return firstFile(c.OutputDir, ".txt") }},
	} {
		if strings.Contains(out, ph.name) {
			v, miss := ph.lookup()
			if miss != "" {
				return "", false, miss
			}
			out = strings.ReplaceAll(out, ph.name, v)
		}
	}
	return out, true, ""
}

// newestBatch 产出根下最新的含 manifest.json 的批次目录——以落盘清单为准,
// 不解析 run 的人读输出(那是会随措辞漂移的契约,蓝本 demo 的同款教训)。
func newestBatch(outputRoot string) (string, string) {
	var batches []string
	_ = filepath.Walk(outputRoot, func(p string, fi os.FileInfo, err error) error {
		if err == nil && !fi.IsDir() && fi.Name() == "manifest.json" {
			batches = append(batches, filepath.Dir(p))
		}
		return nil
	})
	if len(batches) == 0 {
		return "", "前序 run 未产出批次目录(没有 manifest.json)"
	}
	sort.Slice(batches, func(i, j int) bool { return mtime(batches[i]).After(mtime(batches[j])) })
	return batches[0], ""
}

func firstFile(outputRoot, suffix string) (string, string) {
	found := ""
	_ = filepath.Walk(outputRoot, func(p string, fi os.FileInfo, err error) error {
		if err == nil && !fi.IsDir() && strings.HasSuffix(p, suffix) {
			found = p
			return filepath.SkipAll
		}
		return nil
	})
	if found == "" {
		return "", fmt.Sprintf("前序 run 未产出 *%s 样例", suffix)
	}
	return found, ""
}

func mtime(p string) time.Time {
	fi, err := os.Stat(p)
	if err != nil {
		return time.Time{}
	}
	return fi.ModTime()
}

func resolveArgs(args []string, c *ArgCtx) ([]string, bool, string) {
	out := make([]string, 0, len(args))
	for _, a := range args {
		v, ok, reason := ResolveArg(a, c)
		if !ok {
			return nil, false, reason
		}
		out = append(out, v)
	}
	return out, true, ""
}

// Deps 冒烟引擎依赖。
type Deps struct {
	Runner   *runner.Runner
	ProjRoot string
	Verbose  bool
	LogDir   string // kit 的 .tmp/,serve 步骤日志落这里
}

// Result 冒烟统计。
type Result struct {
	Passed, Failed, Skipped int
}

const (
	statusPass = "pass"
	statusFail = "fail"
	statusSkip = "skip"
)

// Run 执行项目冒烟:清空工作区 → 装配 → 产物新鲜防呆 → 逐条真跑 → serve 探活。
func Run(proj *config.Project, cfg *config.SmokeConfig, d Deps) (Result, error) {
	var res Result
	ws := filepath.Join(d.ProjRoot, filepath.FromSlash(cfg.Workspace))
	if err := os.RemoveAll(ws); err != nil {
		return res, fmt.Errorf("清理冒烟工作区失败:%w", err)
	}
	if err := os.MkdirAll(ws, 0o755); err != nil {
		return res, fmt.Errorf("建冒烟工作区失败:%w", err)
	}
	for i, s := range cfg.Setup {
		from := filepath.Join(d.ProjRoot, filepath.FromSlash(s.From))
		to := filepath.Join(ws, filepath.FromSlash(s.To))
		if err := fileops.Copy(from, to); err != nil {
			return res, fmt.Errorf("装配 %d 失败:%w", i+1, err)
		}
		fmt.Printf("  [装配] %s → %s\n", filepath.ToSlash(s.From), filepath.ToSlash(s.To))
	}

	targetName := cfg.Target
	if targetName == "" {
		targetName = "cli"
	}
	rt, err := runner.TargetFor(proj, targetName)
	if err != nil {
		return res, err
	}
	// 前置防呆(蓝本 ensureFreshJar):产物过期/缺失先重建——冒烟拒绝验旧代码
	if stamp := runner.Stamp(d.ProjRoot); stamp.Stale {
		fmt.Println("  [防呆] " + stamp.Reason + ",先重新构建(冒烟拒绝验旧产物)…")
		plan, err := d.Runner.Plan(proj, rt, nil, runner.Options{Build: true})
		if err != nil {
			return res, err
		}
		code, err := d.Runner.ExecuteTo(plan, consoleWriter(d.Verbose))
		if err != nil {
			return res, err
		}
		if code != 0 {
			return res, fmt.Errorf("重新构建失败(退出码 %d)——冒烟拒绝验旧产物,日志见 .tmp/", code)
		}
	}

	ctx := &ArgCtx{
		WS:        ws,
		Script:    filepath.Join(ws, filepath.FromSlash(cfg.Script)),
		OutputDir: filepath.Join(ws, filepath.FromSlash(cfg.Output)),
	}
	console := consoleWriter(d.Verbose)
	for _, step := range cfg.Steps {
		args, ok, reason := resolveArgs(step.Args, ctx)
		if !ok {
			res.Skipped++
			fmt.Printf("  [跳过] %-12s %s\n", step.Name, reason)
			continue
		}
		plan, err := d.Runner.Plan(proj, rt, args, runner.Options{})
		if err != nil {
			return res, err
		}
		code, err := d.Runner.ExecuteTo(plan, console)
		if err != nil {
			return res, err
		}
		if code == 0 {
			res.Passed++
			fmt.Printf("  [通过] %-12s (退出码 0)\n", step.Name)
		} else {
			res.Failed++
			fmt.Printf("  [失败] %-12s (退出码 %d,日志 %s)\n", step.Name, code, filepath.ToSlash(plan.LogPath))
		}
	}
	if cfg.Serve != nil {
		switch st, err := runServe(proj, cfg.Serve, ctx, d); {
		case err != nil:
			return res, err
		case st == statusSkip:
			res.Skipped++
		case st == statusPass:
			res.Passed++
			fmt.Printf("  [通过] %-12s (健康端点可达)\n", "serve")
		default:
			res.Failed++
			fmt.Printf("  [失败] %-12s (健康端点 %s 不达)\n", "serve", cfg.Serve.Health)
		}
	}
	return res, nil
}

// runServe 起真实服务,探健康端点,再杀掉(长驻进程不能像普通步骤那样等待)。
func runServe(proj *config.Project, sv *config.SmokeServe, ctx *ArgCtx, d Deps) (string, error) {
	targetName := sv.Target
	if targetName == "" {
		targetName = "serve"
	}
	rt, err := runner.TargetFor(proj, targetName)
	if err != nil {
		return "", err
	}
	args, ok, reason := resolveArgs(sv.Args, ctx)
	if !ok {
		fmt.Printf("  [跳过] %-12s %s\n", "serve", reason)
		return statusSkip, nil
	}
	plan, err := d.Runner.Plan(proj, rt, args, runner.Options{})
	if err != nil {
		return "", err
	}
	argv, err := plan.FinalArgv()
	if err != nil {
		return "", err
	}
	if err := os.MkdirAll(d.LogDir, 0o755); err != nil {
		return "", err
	}
	logPath := filepath.Join(d.LogDir, "smoke-serve.log")
	logFile, err := os.Create(logPath)
	if err != nil {
		return "", fmt.Errorf("建 serve 日志失败:%w", err)
	}
	defer logFile.Close()
	var w io.Writer = logFile
	if d.Verbose {
		w = io.MultiWriter(os.Stdout, logFile)
	}
	cmd := stdexec.Command(argv[0], argv[1:]...)
	cmd.Dir = plan.Dir
	cmd.Env = plan.Env
	cmd.Stdout = w
	cmd.Stderr = w
	if err := cmd.Start(); err != nil {
		fmt.Printf("  (serve 启动失败:%v,日志 %s)\n", err, filepath.ToSlash(logPath))
		return statusFail, nil
	}
	defer func() {
		_ = cmd.Process.Kill()
		_, _ = cmd.Process.Wait()
	}()
	client := &http.Client{Timeout: 2 * time.Second}
	url := fmt.Sprintf("http://127.0.0.1:%d%s", sv.Port, sv.Health)
	for i := 0; i < 20; i++ {
		resp, err := client.Get(url)
		if err == nil {
			body, _ := io.ReadAll(resp.Body)
			resp.Body.Close()
			fmt.Printf("  (%s → %s)\n", sv.Health, strings.TrimSpace(string(body)))
			return statusPass, nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	fmt.Printf("  (健康端点 %s 20 次探测均失败,日志 %s)\n", url, filepath.ToSlash(logPath))
	return statusFail, nil
}

func consoleWriter(verbose bool) io.Writer {
	if verbose {
		return os.Stdout
	}
	return io.Discard
}
