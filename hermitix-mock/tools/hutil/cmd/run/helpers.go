package run

import "os"

// fileExists 路径存在且是普通文件（目录不算——fat jar 是个文件）。
func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
