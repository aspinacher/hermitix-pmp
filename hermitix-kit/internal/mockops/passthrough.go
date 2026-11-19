package mockops

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/exec"
)

// HutilExe hutil 构建产物路径(mock/.tmp/hutil.exe,蓝本 README「方式二」的同一约定)。
func (e *Env) HutilExe() string {
	return filepath.Join(e.tmpDir(), "hutil"+exeSuffix())
}

// EnsureHutil 确保 hutil 二进制在且不过期:缺失或源码比产物新就 go build
// (hutil 零第三方依赖,构建秒级)。没有这一步,透传会在 hutil 首用时莫名「找不到命令」。
func (e *Env) EnsureHutil() error {
	exe := e.HutilExe()
	srcDir := filepath.Join(e.Root, "tools", "hutil")
	if fileExists(exe) {
		if fi, err := os.Stat(exe); err == nil {
			if newest := newestGoModTime(srcDir); !newest.After(fi.ModTime()) {
				return nil // 产物比全部源码新,直接用
			}
		}
	}
	goBin, err := exec.LookTool("go")
	if err != nil {
		return err
	}
	if !fileExists(filepath.Join(srcDir, "go.mod")) {
		return fmt.Errorf("找不到 hutil 源码(%s)——透传动作依赖 mock 仓的 tools/hutil", filepath.ToSlash(srcDir))
	}
	logPath := filepath.Join(e.KitRoot, ".tmp",
		fmt.Sprintf("mock-hutil-build-%s.log", time.Now().Format("20060102-150405")))
	argv := []string{goBin, "build", "-o", exe, "."}
	fmt.Printf("构建 hutil(透传依赖):%s\n  日志:%s\n", strings.Join(argv, " "), filepath.ToSlash(logPath))
	code, err := exec.RunLogged(argv, srcDir, nil, logPath)
	if err != nil {
		return err
	}
	if code != 0 {
		return fmt.Errorf("hutil 构建失败(退出码 %d),日志:%s", code, filepath.ToSlash(logPath))
	}
	return nil
}

// newestGoModTime tools/hutil 下全部 .go 源文件的最新修改时间(过期判定用)。
func newestGoModTime(dir string) time.Time {
	var best time.Time
	_ = filepath.Walk(dir, func(p string, fi os.FileInfo, err error) error {
		if err != nil || fi == nil || fi.IsDir() || !strings.HasSuffix(p, ".go") {
			return nil
		}
		if fi.ModTime().After(best) {
			best = fi.ModTime()
		}
		return nil
	})
	return best
}

// Passthrough 低频动作配置化透传:tool=hutil → 确保产物后直调;cmd → 任意命令直调。
// 工作目录 = mock 根(hutil 按 CWD 推仓库根,必须在根上跑);extra 附加在固定参数之后;
// 日志落 kit .tmp/;退出码原样返回(调用方决定 hx 的退出码)。
func (e *Env) Passthrough(a *config.ActionDef, extra []string) (int, error) {
	var argv []string
	switch {
	case a.Tool == "hutil":
		if err := e.EnsureHutil(); err != nil {
			return -1, err
		}
		argv = append([]string{e.HutilExe()}, a.Args...)
	case len(a.Cmd) > 0:
		argv = append([]string{}, a.Cmd...)
	default:
		return -1, fmt.Errorf("动作 %s 既没有 tool 也没有 cmd(检查 config/projects.yml 的 actions 段)", a.Name)
	}
	argv = append(argv, extra...)
	logPath := filepath.Join(e.KitRoot, ".tmp",
		fmt.Sprintf("mock-%s-%s.log", a.Name, time.Now().Format("20060102-150405")))
	fmt.Printf("▶ 透传动作 %s:%s\n  工作目录:%s\n  日志:%s\n", a.Name, strings.Join(argv, " "), filepath.ToSlash(e.Root), filepath.ToSlash(logPath))
	return exec.RunLogged(argv, e.Root, nil, logPath)
}
