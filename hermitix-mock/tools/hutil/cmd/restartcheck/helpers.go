package restartcheck

import (
	"os"
	"os/exec"
	"path/filepath"
	"runtime"

	"hermitix/hutil/internal/paths"
)

func root() string   { return paths.Root }
func tmpDir() string { return paths.TmpDir }
func scriptsDir() string {
	return paths.ScriptsDir
}

func fatJar() string { return paths.FatJarPath() }

// javaBin 定位 java（与 e2e_smoke 同顺序：硬编码本机 JDK → PATH → 裸名）。
func javaBin() string {
	home := filepath.Join(javaHome(), "bin", "java.exe")
	if runtime.GOOS != "windows" {
		home = filepath.Join(javaHome(), "bin", "java")
	}
	if fileExists(home) {
		return home
	}
	if p, err := exec.LookPath("java"); err == nil {
		return p
	}
	return "java"
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
