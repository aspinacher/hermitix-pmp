package cmdutil

import (
	"os"
	"path/filepath"

	"hermitix-kit/internal/project"
)

// loadKitRegistry 定位 kit 根并加载项目注册表(build/run/seed/tools 共用)。
func loadKitRegistry() (string, *project.Registry, error) {
	cwd, _ := os.Getwd()
	exe, _ := os.Executable()
	kitRoot := project.FindKitRoot(cwd, filepath.Dir(exe))
	if kitRoot == "" {
		return "", nil, envErr("找不到 hermitix-kit 根(向上没有 config/projects.yml);请在 kit 仓库内运行,或把二进制放回 kit 目录树")
	}
	reg, err := project.Load(kitRoot)
	if err != nil {
		return "", nil, &exitCodeError{code: 2, err: err}
	}
	return kitRoot, reg, nil
}
