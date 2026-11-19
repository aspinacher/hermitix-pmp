// hx-probe 探测本地构建环境：JDK/Maven 位置、Maven 仓库连通性。
//
// 替代原 Python 版 tools/probe_env.py。用于新同事拿到仓库后第一步确认
// 「这台机器能不能编译」——本项目必须 JDK 25，而 JAVA_HOME 常指向别的版本。
//
// 用法：
//
//	hx-probe
package main

import (
	"fmt"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"time"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

func main() {
	buildutil.ForceUtf8()

	fmt.Println("=== Go 运行时 ===")
	fmt.Println(runtime.Version(), runtime.GOOS, runtime.GOARCH)

	probeJava()
	probeMaven()

	fmt.Println()
	fmt.Println("=== 中央仓库连通性（repo.maven.apache.org）===")
	fmt.Println("HTTPS:", probeHTTPS("https://repo.maven.apache.org/maven2/"))
	fmt.Println("TCP  :", probeTCP("repo.maven.apache.org", 443))
}

// probeJava 打印 PATH 上的 java、JAVA_HOME，以及所有候选 JDK 目录。
//
// 只打印第一个版本行，不整段 dump -version 输出——那是噪声，
// 而且不同 JDK 的输出格式差异会让人看错重点。
func probeJava() {
	fmt.Println()
	fmt.Println("=== Java ===")

	if onPath := lookPath("java"); onPath == "" {
		fmt.Println("PATH 中的 java: [无]")
	} else {
		fmt.Println("PATH 中的 java:", onPath)
		fmt.Println(firstLine(onPath, "-version"))
	}

	if jh := os.Getenv("JAVA_HOME"); jh == "" {
		fmt.Println("JAVA_HOME: [未设置]")
	} else {
		fmt.Println("JAVA_HOME:", jh)
	}

	var candidates []string
	if jh := os.Getenv("JAVA_HOME"); jh != "" {
		candidates = append(candidates, jh)
	}
	if home := buildutil.HomeDir(); home != "" {
		for _, pat := range []string{".jdks/*", ".sdkman/candidates/java/*"} {
			if m, _ := filepath.Glob(filepath.Join(home, pat)); len(m) > 0 {
				sort.Strings(m)
				candidates = append(candidates, m...)
			}
		}
	}
	for _, base := range []string{
		`C:\Program Files\Java`,
		`C:\Program Files\Eclipse Adoptium`,
		`C:\Program Files\Microsoft`,
	} {
		candidates = append(candidates, subdirs(base)...)
	}
	// IDEA 自带的 JBR 运行时很多人也拿来编译，一并列出来
	for _, base := range []string{`C:\Program Files\JetBrains`, `C:\Users\Public\JetBrains`} {
		for _, sub := range subdirs(base) {
			candidates = append(candidates, filepath.Join(sub, "jbr"), filepath.Join(sub, "jbrsdk"))
		}
	}

	fmt.Println()
	fmt.Println("可选 JDK 目录（去重后）：")
	seen := map[string]bool{}
	for _, c := range candidates {
		if seen[c] || !isDir(c) {
			continue
		}
		seen[c] = true
		exe := filepath.Join(c, "bin", buildutil.ExeName("java"))
		if _, err := os.Stat(exe); err != nil {
			fmt.Printf("  - %s\n      [无 bin/%s]\n", c, buildutil.ExeName("java"))
			continue
		}
		fmt.Printf("  - %s\n      %s\n", c, firstLine(exe, "-version"))
	}

	if !seen[""] && len(seen) == 0 {
		fmt.Println("  [一个都没找到]")
	}
}

// probeMaven 打印 PATH 上的 mvn、MAVEN_HOME，以及包装器解包位置与本地仓库。
func probeMaven() {
	fmt.Println()
	fmt.Println("=== Maven ===")

	if m := lookPath("mvn"); m == "" {
		fmt.Println("PATH 中的 mvn: [无]")
	} else {
		fmt.Println("PATH 中的 mvn:", m)
	}
	if mh := os.Getenv("MAVEN_HOME"); mh == "" {
		fmt.Println("MAVEN_HOME: [未设置]")
	} else {
		fmt.Println("MAVEN_HOME:", mh)
	}

	home := buildutil.HomeDir()
	if home == "" {
		return
	}
	if m := buildutil.FindMvn(); m != "" {
		fmt.Println("  包装器 Maven:", m, "[存在]")
	} else {
		fmt.Println("  包装器 Maven: [未找到]（~/.m2/wrapper/dists）")
	}
	repo := filepath.Join(home, ".m2", "repository")
	if isDir(repo) {
		fmt.Println("  本地仓库    :", repo, "[存在]")
	} else {
		fmt.Println("  本地仓库    :", repo, "[无]")
	}
}

// ---- 辅助 ----

func lookPath(name string) string {
	exe := buildutil.ExeName(name)
	if p, err := exec.LookPath(exe); err == nil {
		return p
	}
	if p, err := exec.LookPath(name); err == nil {
		return p
	}
	return ""
}

// firstLine 执行命令并只取输出的第一行非空内容。
//
// 进程找不到或超时都返回带方括号的说明，不抛出——探测工具的职责是报告状态，
// 不是自己崩掉。
func firstLine(cmd string, args ...string) string {
	c := exec.Command(cmd, args...)
	out, err := combinedOutput(c)
	if err != nil && strings.TrimSpace(out) == "" {
		return "[执行失败] " + err.Error()
	}
	// java -version 走 stderr，所以这里合并两者再取首行
	for _, l := range strings.Split(out, "\n") {
		l = strings.TrimSpace(l)
		if l != "" {
			return l
		}
	}
	return "[无输出]"
}

// combinedOutput 带超时执行，避免某个 JDK 卡住让探测挂死。
func combinedOutput(c *exec.Cmd) (string, error) {
	type res struct {
		b   []byte
		err error
	}
	ch := make(chan res, 1)
	go func() {
		b, err := c.CombinedOutput()
		ch <- res{b, err}
	}()
	select {
	case r := <-ch:
		return string(r.b), r.err
	case <-time.After(60 * time.Second):
		_ = c.Process.Kill()
		return "", fmt.Errorf("超时（60s）")
	}
}

func probeHTTPS(url string) string {
	client := &http.Client{Timeout: 8 * time.Second}
	req, err := http.NewRequest(http.MethodHead, url, nil)
	if err != nil {
		return "构造请求失败: " + err.Error()
	}
	resp, err := client.Do(req)
	if err != nil {
		return "不可达: " + err.Error()
	}
	defer resp.Body.Close()
	return fmt.Sprintf("可达 (HTTP %d)", resp.StatusCode)
}

func probeTCP(host string, port int) string {
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, port), 5*time.Second)
	if err != nil {
		return "不通: " + err.Error()
	}
	_ = conn.Close()
	return "通"
}

func subdirs(base string) []string {
	entries, err := os.ReadDir(base)
	if err != nil {
		return nil
	}
	var out []string
	for _, e := range entries {
		if e.IsDir() {
			out = append(out, filepath.Join(base, e.Name()))
		}
	}
	sort.Strings(out)
	return out
}

func isDir(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && fi.IsDir()
}
