// verify_report_parity —— 两版报表逐字节比对：Go 生成基准，Java 生成对照，diff 必须为空。
//
// 为什么要有这个：阶段 3 的验收是"同一场景、同一指标"，而**报表格式本身
// 也是契约**——差一个空格、一个换行风格、一个数字格式，diff 就把整份
// 报告报成"全不同"，那样的比对没有诊断力。
//
// 所以在真正跑场景比对之前，先锁住"同样的输入 → 同样的字节"。
//
// 用法：
//
//	go run ./tools/verify/verify_report_parity
//
// 前置：JDK 在 %USERPROFILE%\.jdks\graalvm-ce-25.0.2（java.exe + javac.exe）。
package main

import (
	"bytes"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

// JDK 位置与 py 版一致：用户 .jdks 下的 GraalVM CE。
func javaHome() string {
	return filepath.Join(userProfile(), ".jdks", "graalvm-ce-25.0.2")
}

// javaClasspath 拼 java 子进程的 classpath:build 目录 + thirdparty 全部 jar。
// Windows 用分号分隔(与 tools/build/java.go 的 cp() 同一规则)。
func javaClasspath(root, build string) string {
	lib := filepath.Join(root, "java", "thirdparty")
	var jars []string
	ents, _ := os.ReadDir(lib)
	for _, e := range ents {
		if !e.IsDir() && filepath.Ext(e.Name()) == ".jar" {
			jars = append(jars, filepath.Join(lib, e.Name()))
		}
	}
	return strings.Join(append([]string{build}, jars...), ";")
}

func main() {
	root := repoRoot()
	goExe := findGo()
	if goExe == "" {
		fmt.Println("!!! 找不到 go")
		os.Exit(1)
	}
	jh := javaHome()
	java := filepath.Join(jh, "bin", "java.exe")
	javac := filepath.Join(jh, "bin", "javac.exe")
	if !exists(java) || !exists(javac) {
		fmt.Printf("!!! 找不到 JDK（%s）\n", jh)
		os.Exit(1)
	}

	binDir := filepath.Join(root, "bin")
	if err := os.MkdirAll(binDir, 0o755); err != nil {
		fmt.Printf("!!! 建目录失败: %v\n", err)
		os.Exit(1)
	}
	goOut := filepath.Join(binDir, "go_report.txt")
	javaOut := filepath.Join(binDir, "java_report.txt")

	// 1) Go 侧生成基准
	fmt.Println(">>> Go 侧生成基准报表")
	cmd := exec.Command(goExe, "run", "./tools/go_report_ref/main.go")
	cmd.Dir = root
	// GOTOOLCHAIN=local：锁定本机工具链，不让 go 自动下载别的版本
	cmd.Env = append(os.Environ(), "GOTOOLCHAIN=local")
	var outBuf, errBuf strings.Builder
	cmd.Stdout = &outBuf
	cmd.Stderr = &errBuf
	if err := cmd.Run(); err != nil {
		fmt.Print(outBuf.String())
		fmt.Print(errBuf.String())
		os.Exit(1)
	}
	if err := os.WriteFile(goOut, []byte(outBuf.String()), 0o644); err != nil {
		fmt.Printf("!!! 写 %s 失败: %v\n", goOut, err)
		os.Exit(1)
	}

	// 2) Java 侧编译并生成对照
	fmt.Println(">>> Java 侧生成对照报表")
	build := filepath.Join(binDir, "java-build")
	if err := os.MkdirAll(build, 0o755); err != nil {
		fmt.Printf("!!! 建目录失败: %v\n", err)
		os.Exit(1)
	}
	var srcs []string
	mainSrc := filepath.Join(root, "java", "src", "main")
	_ = filepath.WalkDir(mainSrc, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return nil // 读不了的子树跳过，不中断整棵遍历
		}
		if !d.IsDir() && strings.HasSuffix(path, ".java") {
			srcs = append(srcs, path)
		}
		return nil
	})
	srcs = append(srcs, filepath.Join(root, "java", "src", "test", "java",
		"hermitix-load", "reporter", "ReportRef.java"))

	// classpath 必须带 thirdparty:ScenarioLoader 用 snakeyaml 解析场景,
	// 不带就 "找不到符号 Yaml"(编译期缺 classpath 的表现)。
	cp := javaClasspath(root, build)
	cCmd := exec.Command(javac, append([]string{"-encoding", "UTF-8", "-cp", cp, "-d", build}, srcs...)...)
	cCmd.Dir = root
	cCmd.Stdout = &outBuf
	cCmd.Stderr = &errBuf
	if err := cCmd.Run(); err != nil {
		fmt.Print(outBuf.String())
		fmt.Print(errBuf.String())
		os.Exit(1)
	}

	rCmd := exec.Command(java, "-cp", cp, "com.bb_docs.hermitix.load.reporter.ReportRef", javaOut)
	rCmd.Dir = root
	rCmd.Stdout = &outBuf
	rCmd.Stderr = &errBuf
	if err := rCmd.Run(); err != nil {
		fmt.Print(outBuf.String())
		fmt.Print(errBuf.String())
		os.Exit(1)
	}

	// 3) 比对（逐字节，不做任何换行翻译——差一个字节就是不同）
	fmt.Println(">>> 逐字节比对")
	g, err1 := os.ReadFile(goOut)
	j, err2 := os.ReadFile(javaOut)
	if err1 != nil || err2 != nil {
		fmt.Printf("!!! 读不到产物：go=%v java=%v\n", err1, err2)
		os.Exit(1)
	}
	if bytes.Equal(g, j) {
		fmt.Println("=== 两版报表逐字节相同 ===")
		return
	}

	fmt.Println("!!! 两版报表不同：")
	gl := strings.Split(string(g), "\n")
	jl := strings.Split(string(j), "\n")
	for i := 0; i < len(gl) || i < len(jl); i++ {
		a, b := "(缺)", "(缺)"
		if i < len(gl) {
			a = strings.TrimSuffix(gl[i], "\r")
		}
		if i < len(jl) {
			b = strings.TrimSuffix(jl[i], "\r")
		}
		if a != b {
			fmt.Printf("  第 %d 行：\n", i+1)
			fmt.Println("    Go  : " + a)
			fmt.Println("    Java: " + b)
		}
	}
	os.Exit(1)
}

// findGo 找 go.exe：与 tools/build/build.cmd 同一张候选表，
// PATH 里没有（Git Bash 默认如此）也能定位。
func findGo() string {
	for _, p := range []string{
		filepath.Join(localAppData(), "Programs", "go", "bin", "go.exe"),
		`C:\Program Files\Go\bin\go.exe`,
		`C:\Go\bin\go.exe`,
	} {
		if exists(p) {
			return p
		}
	}
	p, err := exec.LookPath("go")
	if err != nil {
		return ""
	}
	return p
}

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

func userProfile() string {
	return os.Getenv("USERPROFILE")
}

func localAppData() string {
	return os.Getenv("LOCALAPPDATA")
}

// repoRoot 向上找 go.mod，与 build 工具同一规则——脚本挪位置不指错根。
func repoRoot() string {
	dir, _ := os.Getwd()
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fmt.Printf("!!! 向上找不到 go.mod(从 %s)\n", dir)
			os.Exit(1)
		}
		dir = parent
	}
}
