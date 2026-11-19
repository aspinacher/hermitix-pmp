package tasks

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"

	"hermitix-orbit/tool/pkg/config"
)

// link_memory：把本机 Claude Code 的项目记忆目录联接到仓库 .claude/memory/（T-20 切片 3 迁 Go）。
//
// 记忆已入库在 .claude/memory/，但会话自动读的是用户目录那份——两份互不相干时
// 「记忆已入库」就只是躺在仓库里。做成 Junction/符号链接 = 同一份文件、两处可见，
// 不需要任何同步脚本。可逆：删掉联接即可（不删仓库文件）。
type linkMemoryTask struct{}

func (linkMemoryTask) Run(opts []config.Option) error { return runLinkMemory(nil) }
func (linkMemoryTask) RunWith(opts []config.Option, args []string) error { return runLinkMemory(args) }
func (linkMemoryTask) Desc() string { return "把本机项目记忆目录联接到仓库 .claude/memory/（--check 只查）" }

func init() { Register("link_memory", linkMemoryTask{}) }

// localMemoryDir 本机 Claude Code 的项目记忆目录（HERMITIX_MEMORY_DIR 可覆盖）。
func localMemoryDir() string {
	if v := os.Getenv("HERMITIX_MEMORY_DIR"); v != "" {
		return v
	}
	home, _ := os.UserHomeDir()
	// Claude Code 按项目路径建目录；Windows 上盘符冒号会被换成横杠。
	return filepath.Join(home, ".claude", "projects", "D--workspace-project-hermitix-orbit", "memory")
}

// isJunctionTo 判 path 是否解析到 target（Junction/符号链接在 EvalSymlinks 下都会解析成目标）。
func isJunctionTo(target, path string) bool {
	if _, err := os.Stat(path); err != nil {
		return false
	}
	resolvedTarget, err1 := filepath.EvalSymlinks(target)
	resolvedPath, err2 := filepath.EvalSymlinks(path)
	if err1 != nil || err2 != nil {
		return false
	}
	return resolvedTarget == resolvedPath
}

func runLinkMemory(args []string) error {
	checkOnly := false
	for _, a := range args {
		if a == "--check" {
			checkOnly = true
		}
	}
	root := RepoRoot()
	repoDir := filepath.Join(root, ".claude", "memory")
	local := localMemoryDir()
	fmt.Println("仓库记忆目录 :", repoDir)
	fmt.Println("本机记忆目录 :", local)

	if st, err := os.Stat(repoDir); err != nil || !st.IsDir() {
		fmt.Println("[!] 仓库里没有 .claude/memory/（记忆没入库？）")
		return fmt.Errorf("仓库记忆目录不存在")
	}

	if isJunctionTo(repoDir, local) {
		fmt.Println("[OK] 已是联接（同一份文件、两处可见）——无需处理")
		return nil
	}
	if checkOnly {
		fmt.Println("[!] 不是联接（模型读不到仓库那份记忆）")
		return fmt.Errorf("本机记忆目录不是联接")
	}

	// 已有真实目录 ⇒ 不能直接删（那是本机已有的记忆，可能没入库）
	if entries, err := os.ReadDir(local); err == nil && len(entries) > 0 {
		fmt.Println("[!] 本机目录里已有文件，先并到仓库再联接：")
		fmt.Println("  1) 把本机那份复制进 .claude/memory/（同名以仓库为准，不覆盖）")
		fmt.Println("  2) 删掉本机目录，再重跑本命令")
		return fmt.Errorf("本机记忆目录非空，先并入仓库")
	}

	if err := os.MkdirAll(filepath.Dir(local), 0o755); err != nil {
		return err
	}
	if _, err := os.Lstat(local); err == nil {
		if err := os.Remove(local); err != nil {
			return err
		}
	}
	if runtime.GOOS == "windows" {
		cmd := exec.Command("cmd", "/c", "mklink", "/J", local, repoDir)
		out, err := cmd.CombinedOutput()
		if err != nil {
			fmt.Println("[!] 建联接失败:", string(out))
			return err
		}
	} else {
		if err := os.Symlink(repoDir, local); err != nil {
			return err
		}
	}
	fmt.Println("[OK] 已联接：", local, "->", repoDir)
	fmt.Println("  记忆从此随仓库走：换机器 clone 完跑一次本命令即可。")
	return nil
}