// hx-mvn 是 Maven 包装：自动定位 JDK 25 与 Maven，并注入 UTF-8 相关系统属性。
//
// 为什么需要它：本机 java/mvn 不在 PATH 且 JAVA_HOME 指向 GraalVM 17，
// 直接 mvn 会因 release=25 编译失败；同时 Windows 控制台默认 GBK，
// 不设 -Dfile.encoding=UTF-8 时中文日志全变乱码（见 CLAUDE.md「构建与命令」）。
//
// 用法：
//
//	hx-mvn -q verify
//	hx-mvn test
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

func main() {
	buildutil.ForceUtf8()

	jdk := buildutil.FindJdk25()
	if jdk == "" {
		buildutil.Die("未找到 JDK 25（预期在 ~/.jdks/*25*）")
	}
	mvn := buildutil.FindMvn()
	if mvn == "" {
		buildutil.Die("未找到 Maven（预期在 ~/.m2/wrapper/dists）")
	}

	// 仓库根目录 = tools/ 的上级。用源码路径推导，不依赖当前工作目录，
	// 这样从任何子目录调用都作用在同一个工程上。
	root := buildutil.RepoRoot()
	if root == "" {
		buildutil.Die("未找到仓库根目录（向上找不到 pom.xml）；请在 hermitix-seed 仓库内（或它的子目录里）调用")
	}

	env := append(os.Environ(),
		"JAVA_HOME="+jdk,
		"PATH="+filepath.Join(jdk, "bin")+string(os.PathListSeparator)+os.Getenv("PATH"),
	)
	// MAVEN_OPTS 追加重于覆盖：调用方可能已设了堆参数之类。
	env = append(env, "MAVEN_OPTS="+mergeMavenOpts(os.Getenv("MAVEN_OPTS")))

	args := append([]string{mvn, "-B"}, os.Args[1:]...)

	fmt.Println("JAVA_HOME =", jdk)
	fmt.Println("Maven     =", mvn)
	fmt.Println("执行      : mvn " + strings.Join(os.Args[1:], " "))
	fmt.Println()

	os.Exit(buildutil.RunForward(args, root, env))
}

// mergeMavenOpts 把 UTF-8 编码参数并进既有 MAVEN_OPTS。
//
// 只做「追加 + 去重」：不覆盖调用方已给的选项，也不重复塞入同一参数。
func mergeMavenOpts(existing string) string {
	const enc = "-Dfile.encoding=UTF-8"
	if strings.Contains(existing, enc) {
		return strings.TrimSpace(existing)
	}
	if existing == "" {
		return enc
	}
	return enc + " " + strings.TrimSpace(existing)
}

