package mvn

import (
	"os"
	"path/filepath"

	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/paths"
)

// Join 拼接仓库内路径（封装 filepath.Join，调用点省一个 import）。
func Join(elem ...string) string { return filepath.Join(elem...) }

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

// JavaBinPath 定位 java 可执行文件（导出版：run 子命令起挡板进程要用）。
//
// 收口到 internal/jdk（最新 ~/.jdks 优先 -> PATH -> 裸 "java"）。
func JavaBinPath() string { return jdk.JavaBin() }

// JavaHome 供 run 子命令写进子进程 env（与可执行文件同源，避免"找到了 java 却没 JAVA_HOME"）。
func JavaHome() string { return jdk.Home() }

var _ = paths.JavaDir
