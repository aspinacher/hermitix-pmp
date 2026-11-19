// Package exec 外部工具定位与子进程执行。
// 内核提炼自 hermitix-seed tools 的 internal/buildutil(已实测验证):
// JDK/Maven 定位规则、退出码透传、UTF-8 输出——去掉 seed 专属假设后通用化。
package exec

import (
	"fmt"
	"os"
	stdexec "os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
)

// ExeName 按平台补 .exe:Windows 上 java.exe,其它平台原样。
func ExeName(base string) string {
	if runtime.GOOS == "windows" {
		return base + ".exe"
	}
	return base
}

// HomeDir 取用户主目录;取不到时退回空串,让调用方报「找不到」而不是 panic。
func HomeDir() string {
	if h, err := os.UserHomeDir(); err == nil {
		return h
	}
	return ""
}

// FindJdk25 定位 JDK 25,顺序:
//  1. 环境变量 HX_JDK25(必须是含 bin/java 的目录);
//  2. ~/.jdks 下名字含 "25" 且带 bin/java 的目录(按名排序取首个,结果稳定)。
//
// 不扫 PATH:PATH 上的 java 往往是别的版本(本机 JAVA_HOME 就指向 GraalVM 17,
// 直接用会因 release=25 编译失败——seed 蓝本的实测教训)。
func FindJdk25() (string, error) {
	if p := os.Getenv("HX_JDK25"); p != "" && hasJavaBin(p) {
		return p, nil
	}
	base := filepath.Join(HomeDir(), ".jdks")
	entries, err := os.ReadDir(base)
	if err != nil {
		return "", fmt.Errorf("未找到 JDK 25:~/.jdks 不可读(%v);可用环境变量 HX_JDK25 指定", err)
	}
	var dirs []string
	for _, e := range entries {
		if e.IsDir() {
			dirs = append(dirs, e.Name())
		}
	}
	// 候选全部收集后稳定排序;名字以 jdk-25 开头的发行版(如 Temurin jdk-25.0.5+8)
	// 优先于其他含 25 的目录(如 graalvm-ce-25.0.2)——两者都是 JDK 25,取更"正"的。
	sort.Strings(dirs)
	var fallback string
	for _, name := range dirs {
		if !strings.Contains(name, "25") {
			continue
		}
		d := filepath.Join(base, name)
		if !hasJavaBin(d) {
			continue
		}
		if strings.HasPrefix(name, "jdk-25") {
			return d, nil
		}
		if fallback == "" {
			fallback = d
		}
	}
	if fallback != "" {
		return fallback, nil
	}
	return "", fmt.Errorf("未找到 JDK 25:~/.jdks 下没有名字含 25 且带 bin/java 的目录;可用环境变量 HX_JDK25 指定")
}

func hasJavaBin(dir string) bool {
	_, err := os.Stat(filepath.Join(dir, "bin", ExeName("java")))
	return err == nil
}

// FindMvn 定位 Maven 启动脚本,顺序:
//  1. 环境变量 HX_MAVEN(必须存在);
//  2. ~/.m2/wrapper/dists 下包装器解包出的 mvn(层级随版本变化,用 Glob);
//  3. PATH 上的 mvn/mvn.cmd 兜底。
//
// 多个候选取排序首个,保证可复现。
func FindMvn() (string, error) {
	if p := os.Getenv("HX_MAVEN"); p != "" {
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return p, nil
		}
	}
	base := filepath.Join(HomeDir(), ".m2", "wrapper", "dists")
	patterns := []string{
		filepath.Join(base, "*", "*", "*", "bin", "mvn.cmd"),
		filepath.Join(base, "*", "*", "*", "bin", "mvn"),
		filepath.Join(base, "*", "*", "bin", "mvn.cmd"),
		filepath.Join(base, "*", "*", "bin", "mvn"),
	}
	for _, pat := range patterns {
		matches, err := filepath.Glob(pat)
		if err != nil {
			continue
		}
		if len(matches) > 0 {
			sort.Strings(matches)
			return matches[0], nil
		}
	}
	// wrapper dists 没有 → PATH 兜底(本机另有安装时直接可用)
	for _, name := range []string{"mvn.cmd", "mvn"} {
		if p, err := stdexec.LookPath(name); err == nil {
			return p, nil
		}
	}
	return "", fmt.Errorf("未找到 Maven(HX_MAVEN 未设;~/.m2/wrapper/dists 与 PATH 上都没有 mvn)")
}

// LookTool 从 PATH 定位普通工具(go/cargo/git)。
func LookTool(name string) (string, error) {
	p, err := stdexec.LookPath(name)
	if err != nil {
		return "", fmt.Errorf("PATH 上找不到 %s:请先安装,或把它的 bin 目录加进 PATH", name)
	}
	return p, nil
}
