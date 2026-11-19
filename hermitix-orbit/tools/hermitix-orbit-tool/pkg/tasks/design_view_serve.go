package tasks

import (
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"

	"hermitix-orbit/tool/pkg/report"
)

// 本文件是 design_view 的「部署 / 服务 / 钩子」部分，与渲染主流程分开，
// 免得主文件超 500 行，也让「渲染」与「部署」两类职责各在一处。

// serveDesignDir 只读静态服务（**在容器里跑**；不渲染，只发 dir 下的文件）。
// 之所以不复用应用镜像的静态托管：应用的静态根只有一个（classpath static 或外部目录），
// 要加第二个路径得动内核代码；这里用一个最小容器 + 挂载，彼此不打扰。
func serveDesignDir(dir, addr string) error {
	abs, err := filepath.Abs(dir)
	if err != nil {
		abs = dir
	}
	if _, err := os.Stat(abs); err != nil {
		return fmt.Errorf("目录不存在：%s", abs)
	}
	report.Info("方案视图已就绪：http://localhost%s/（目录 %s）", addr, abs)
	return http.ListenAndServe(addr, http.FileServer(http.Dir(abs)))
}

// deployDesignView = 交叉编译 linux 版 → （尽力）装 post-commit 钩子 → 起 design 服务。
func deployDesignView(root string) error {
	if err := crossBuildLinux(root); err != nil {
		return err
	}
	if err := installDesignHook(root); err != nil {
		report.Info("post-commit 钩子未安装（不影响服务）：%s", err)
	}
	if err := dockerDesignUp(root); err != nil {
		return err
	}
	report.Info("方案视图容器已启动：http://localhost:%s/ （design profile；改方案后重新 design_view 即刷新）", designPort())
	return nil
}

func designPort() string {
	if v := os.Getenv("DESIGN_PORT"); v != "" {
		return v
	}
	return "8090"
}

// resolveGo 找 Go 工具链：HERMITIX_GO > PATH（见 CLAUDE.md 第 26 条：Go 默认不在 PATH）。
func resolveGo() string {
	if v := os.Getenv("HERMITIX_GO"); v != "" {
		return v
	}
	if p, err := exec.LookPath("go"); err == nil {
		return p
	}
	return ""
}

// crossBuildLinux 交叉编译出静态 linux 版（CGO 关 → 能在 oraclelinux 里直接跑）。
func crossBuildLinux(root string) error {
	goBin := resolveGo()
	if goBin == "" {
		return fmt.Errorf("未找到 go——请把 Go 加进 PATH，或设 HERMITIX_GO 指向 go 可执行文件（CLAUDE.md 第 26 条：Go 在 C:/Users/aspinacher/sdk/go1.27.1/bin）")
	}
	out := filepath.Join(root, "target", "design-view", "hermitix-orbit-tool-linux")
	if err := os.MkdirAll(filepath.Dir(out), 0o755); err != nil {
		return err
	}
	cmd := exec.Command(goBin, "build", "-o", out, "./cmd/hermitix-orbit-tool")
	cmd.Dir = filepath.Join(root, "tools", "hermitix-orbit-tool")
	cmd.Env = append(os.Environ(), "GOOS=linux", "GOARCH=amd64", "CGO_ENABLED=0")
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	report.Info("交叉编译 linux 版 → %s", out)
	return cmd.Run()
}

// dockerDesignUp 起 design 服务（profile=design，deploy 不受影响）。
func dockerDesignUp(root string) error {
	cName, cBase := composeCommand()
	cArgs := append(cBase, "--profile", "design", "up", "-d", "design")
	cmd := exec.Command(cName, cArgs...)
	cmd.Dir = root
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	return cmd.Run()
}

// installDesignHook 把版本化的 .githooks/post-commit 装到 .git/hooks/。
// **不改 git config**（不动 core.hooksPath）——直接放文件，避免改用户的 git 设置。
func installDesignHook(root string) error {
	data, err := os.ReadFile(filepath.Join(root, ".githooks", "post-commit"))
	if err != nil {
		return err
	}
	dst := filepath.Join(root, ".git", "hooks", "post-commit")
	return os.WriteFile(dst, data, 0o755)
}
