// hermitix-seed 辅助脚本的公共部分：定位 JDK 25 与 Maven、统一 UTF-8、执行子进程。
//
// 这些脚本替代了原来的 Python 版 tools/*.py（见 CLAUDE.md「构建与命令」）。
// 之所以用 Go：一次编译出无依赖的单文件可执行程序，团队里没装 Python 的同学
// 也能跑；且 Windows 下不会因 codepage 把中文日志打成乱码。
//
// 三条硬约束（改这里前必读）：
//  1. 输出一律 UTF-8。Windows 控制台默认 GBK，必须在启动时把标准流设成 UTF-8。
//  2. 找不到 JDK 25 / Maven 时返回码 2 并说清缺什么，不能悄悄退 0。
//  3. 这些脚本只做「定位 + 转发」，不掺业务逻辑——业务都在 Java 侧。
package buildutil

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
)

// ExeName 按平台补 .exe：Windows 上 java.exe / mvn.cmd，其它平台原样。
func ExeName(base string) string {
	if runtime.GOOS == "windows" {
		return base + ".exe"
	}
	return base
}

// FindJdk25 在 ~/.jdks 下找名字含 25 且有 bin/java 的目录。
//
// 只认 ~/.jdks 而不扫 PATH：本机 JAVA_HOME 指向 GraalVM 17，直接用会因
// release=25 编译失败（见 CLAUDE.md）。按名字排序保证多个候选时结果稳定。
func FindJdk25() string {
	base := filepath.Join(HomeDir(), ".jdks")
	entries, err := os.ReadDir(base)
	if err != nil {
		return ""
	}
	var dirs []string
	for _, e := range entries {
		if e.IsDir() {
			dirs = append(dirs, e.Name())
		}
	}
	sort.Strings(dirs)
	for _, name := range dirs {
		if !strings.Contains(name, "25") {
			continue
		}
		d := filepath.Join(base, name)
		if _, err := os.Stat(filepath.Join(d, "bin", ExeName("java"))); err == nil {
			return d
		}
	}
	return ""
}

// FindMvn 在 ~/.m2/wrapper/dists 下找 Maven 包装器解包出的启动脚本。
//
// 目录层级随包装器版本变化（apache-maven-<ver>-bin/<hash>/bin/mvn*），
// 所以用 Glob 而不是固定层数。多个候选同样按路径排序取第一个，保证可复现。
func FindMvn() string {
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
			return matches[0]
		}
	}
	return ""
}

// HomeDir 取用户主目录；取不到时退回空串，让调用方报「找不到」而不是 panic。
func HomeDir() string {
	if h, err := os.UserHomeDir(); err == nil {
		return h
	}
	return ""
}

// ForceUtf8 在 Windows 上把标准流切成 UTF-8。
//
// Windows 控制台默认用本地代码页（中文机器上是 GBK/936），任何非 ASCII 输出都会
// 变成乱码——本项目日志规定中文，跑构建时满屏乱码会让人误判成工具坏了。
// Setenv 必须在任何输出之前调用，否则前几行已经是乱码。
func ForceUtf8() {
	if runtime.GOOS != "windows" {
		return
	}
	// Go 运行时在 init 阶段读这两个变量来决定标准流编码。
	_ = os.Setenv("GOOUTPUT_ASCII", "0")
	// Windows 专属：让 os.Stdout/os.Stderr 用 UTF-16 写控制台。
	SetConsoleUtf8()
}

// RunForward 执行子命令并原样转发退出码，stdout/stderr 直连当前进程。
//
// 退出码必须透传：调用方（脚本、CI）靠它判断成败，包一层吞掉码是最坑的。
func RunForward(cmd []string, cwd string, env []string) int {
	c := exec.Command(cmd[0], cmd[1:]...)
	c.Dir = cwd
	c.Env = env
	c.Stdout = os.Stdout
	c.Stderr = os.Stderr
	c.Stdin = os.Stdin
	if err := c.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(os.Stderr, "执行失败：%s: %v\n", strings.Join(cmd, " "), err)
		return 1
	}
	return 0
}

// Die 打印一行中文错误并以 2 退出（与 Python 版一致）。
func Die(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(2)
}

// RepoRoot 定位仓库根目录：从当前工作目录向上找第一个含 pom.xml 的目录。
//
// 为什么用 pom.xml 而不是 go.mod：go.mod 在 tools/ 而不是仓库根，
// 判据写成「两者同级」会永远不成立（实测踩过）。
//
// 为什么不能靠可执行文件的位置：go install 可能把二进制装到任意地方，
// sibling 推断随之失效；实测把二进制搬去 /tmp 后就在错误目录执行了 Maven。
// 从 CWD 向上找才是稳定语义——调用者既然要构建这个仓库，
// 他的人就在仓库里（或在子目录里）。
//
// 找不到时返回空串，由调用方报错；不静默回退到 CWD，那会让 Maven
// 在错误目录抛一句和真实原因无关的「no POM in this directory」。
func RepoRoot() string {
	return RepoRootFromCwd()
}

// RepoRootFromCwd 从当前工作目录向上找仓库根；测试用它注入起点。
func RepoRootFromCwd() string {
	wd, err := os.Getwd()
	if err != nil {
		return ""
	}
	return RepoRootFrom(wd)
}

// RepoRootFrom 从给定起点向上找仓库根；找不到时空串。
func RepoRootFrom(start string) string {
	if start == "" {
		return ""
	}
	dir, err := filepath.Abs(start)
	if err != nil {
		return ""
	}
	for i := 0; i < 8; i++ {
		if isFile(filepath.Join(dir, "pom.xml")) {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return ""
}

func isFile(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

// ChildEnv 构造子进程环境：设好 JAVA_HOME 并把 JDK 的 bin 前置到 PATH。
//
// 必须前置而不是仅设 JAVA_HOME：mvn.cmd 之类会按 PATH 找 java，
// 而 PATH 里那些 java 可能不是我们要的 JDK 25。
// 其余环境变量原样继承，避免破坏调用方已设好的东西。
func ChildEnv(jdk string) []string {
	out := []string{
		"JAVA_HOME=" + jdk,
		"PATH=" + filepath.Join(jdk, "bin") + string(os.PathListSeparator) + os.Getenv("PATH"),
	}
	seen := map[string]bool{"JAVA_HOME": true, "PATH": true}
	for _, kv := range os.Environ() {
		k := kv
		if i := strings.IndexByte(kv, '='); i >= 0 {
			k = kv[:i]
		}
		if seen[k] {
			continue
		}
		seen[k] = true
		out = append(out, kv)
	}
	return out
}
