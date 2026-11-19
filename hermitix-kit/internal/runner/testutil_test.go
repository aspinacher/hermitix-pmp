package runner

import (
	"hermitix-kit/internal/config"
	"hermitix-kit/internal/project"
)

// newTestRegistry 构造只含阈值的最小注册表(单测用,不读文件)。
func newTestRegistry(threshold int) *projectRegistry {
	root := &config.Root{MemThresholdMB: threshold}
	return project.NewRegistry(root)
}

// mustReg 测试便捷:断言不出错地拿注册表。
func mustReg(threshold int) *projectRegistry {
	return newTestRegistry(threshold)
}

type projectRegistry = project.Registry
