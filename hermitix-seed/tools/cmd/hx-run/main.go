// hx-run 启动 hermitix-seed：自动处理 JDK 25、UTF-8、jar 与 classpath 两种模式。
//
// 替代原 Python 版 tools/run_app.py。为什么需要它：
//   - 本机 java 不在 PATH、JAVA_HOME 指向 JDK 17，直接 java 跑不起来；
//   - Windows 控制台默认 GBK，不注入 -D*.encoding=UTF-8 中文日志全乱码。
//
// 用法：
//
//	hx-run cli   run scripts/客户.groovy -w .
//	hx-run cli   plugin list -w target/demo/ws
//	hx-run serve -w . -p 8080
//
// 选项：
//
//	--build      强制重新构建
//	--classpath  用 target/classes + 依赖 classpath，而不是打好的 jar
//	--dry-run    只准备并打印命令，不真正启动
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

// 入口 -> 主类。serve 复用 CLI 主类（jar 只有一个入口，由子命令区分）。
var mainClass = map[string]string{
	"cli":   "com.bb_docs.hermitix.seed.cli.Main",
	"serve": "com.bb_docs.hermitix.seed.cli.Main",
}

const jarName = "hermitix-seed-1.0-SNAPSHOT.jar"

func main() {
	buildutil.ForceUtf8()

	args := os.Args[1:]
	build := hasFlag(args, "--build")
	useCP := hasFlag(args, "--classpath")
	dryRun := hasFlag(args, "--dry-run")
	args = withoutFlags(args, "--build", "--classpath", "--dry-run")

	if len(args) == 0 {
		printUsage()
		os.Exit(2)
	}

	target := args[0]
	if _, ok := mainClass[target]; !ok {
		fmt.Fprintf(os.Stderr, "未知目标：%s（可选 cli / serve）\n", target)
		os.Exit(2)
	}
	rest := args[1:]

	root := buildutil.RepoRoot()
	if root == "" {
		buildutil.Die("未找到仓库根目录（向上找不到 pom.xml）；请在 hermitix-seed 仓库内（或它的子目录里）调用")
	}
	jdk := buildutil.FindJdk25()
	if jdk == "" {
		buildutil.Die("未找到 JDK 25（预期在 ~/.jdks/*25*），无法启动")
	}
	mvn := buildutil.FindMvn()
	if mvn == "" {
		buildutil.Die("未找到 Maven（预期在 ~/.m2/wrapper/dists），无法启动")
	}

	env := buildutil.ChildEnv(jdk)
	java := filepath.Join(jdk, "bin", buildutil.ExeName("java"))

	var cmd []string
	if useCP {
		cmd = append([]string{java}, jvmArgs(target)...)
		cmd = append(cmd, "-cp", classpathFor(env, mvn, root, build), mainClass[target])
		cmd = append(cmd, programArgs(target, root, rest)...)
	} else {
		jar := filepath.Join(root, "target", jarName)
		if build || !exists(jar) {
			// 与 classpath 分支保持同样的起止提示：fresh clone 首次跑
			// 要静默等一次完整打包，不说清楚就像卡死了
			fmt.Println("未找到已构建的 jar，先打包（稍慢，仅首次需要）...")
			if buildutil.RunForward([]string{mvn, "-q", "-DskipTests", "package"}, root, env) != 0 {
				buildutil.Die("构建失败")
			}
			fmt.Println("构建完成。")
		}
		cmd = append([]string{java}, jvmArgs(target)...)
		cmd = append(cmd, "-jar", jar)
		cmd = append(cmd, programArgs(target, root, rest)...)
	}

	if dryRun {
		fmt.Println("命令（预演，未执行）：", joinDisplay(cmd))
		os.Exit(0)
	}
	os.Exit(buildutil.RunForward(cmd, root, env))
}

// programArgs 拼主类之后要传的程序参数。
//
// serve 复用 CLI 主类（jar 只有一个入口），必须把目标名当第一个参数
// 回传；cli 是纯透传。
//
// 抽成独立函数是为了让 jar 与 classpath 两条启动路径共用同一份逻辑：
// 此前这段在两个分支里各写一遍，结果 classpath 分支漏了 append(cmd, target)，
// 于是 `--classpath serve -w .` 报 Unknown options（默认 jar 模式一直是好的，
// 只有组合使用才暴露——也是「四项对账」没覆盖到的组合）。
func programArgs(target, root string, rest []string) []string {
	if target == "cli" {
		return rest
	}
	args := append([]string{target}, rest...)

	return args
}

// jvmArgs 组装 JVM 参数。UTF-8 三件套是必须的（Windows 默认 GBK）。
func jvmArgs(target string) []string {
	return []string{
		"-Dstdout.encoding=UTF-8",
		"-Dstderr.encoding=UTF-8",
		"-Dfile.encoding=UTF-8",
	}
}

// classpathFor 准备 classpath 模式的运行环境，返回 classpath 字符串。
//
// H2 只在 test 作用域，所以 classpath 模式通常是为跑测试夹具或在 IDE 外调试用的。
func classpathFor(env []string, mvn, root string, build bool) string {
	cpFile := filepath.Join(root, "target", "cp.txt")
	if build || !exists(cpFile) {
		// fresh clone 第一次跑会静默卡几十秒（install + build-classpath）。
		// 不给提示的话，用户只会看到「什么都没发生然后就好了」，
		// 构建慢或失败时完全无法判断卡在哪。
		fmt.Println("未找到 classpath 缓存，先构建（稍慢，仅首次需要）...")
		if buildutil.RunForward([]string{mvn, "-q", "-DskipTests", "install"}, root, env) != 0 {
			buildutil.Die("构建失败")
		}
		if buildutil.RunForward([]string{mvn, "-q", "dependency:build-classpath",
			"-Dmdep.outputFile=" + cpFile}, root, env) != 0 {
			buildutil.Die("构建 classpath 失败")
		}
		fmt.Println("构建完成。")
	}
	data, err := os.ReadFile(cpFile)
	if err != nil {
		buildutil.Die("读取 classpath 失败：%s: %v", cpFile, err)
	}
	classes := filepath.Join(root, "target", "classes")
	return classes + string(os.PathListSeparator) + strings.TrimSpace(string(data))
}

func printUsage() {
	fmt.Print(`用法: hx-run <cli|serve> [程序参数...] [--build] [--classpath] [--dry-run]

  cli   命令行界面（默认走 jar，也可 --classpath 直跑 target/classes）
  serve 启动 Web 服务（JDK 内置 HttpServer）

示例:
  hx-run cli run scripts/客户.groovy -w .
  hx-run cli plugin list -w target/demo/ws
  hx-run serve -w . -p 8080
`)
}

func hasFlag(args []string, flag string) bool {
	for _, a := range args {
		if a == flag {
			return true
		}
	}
	return false
}

func withoutFlags(args []string, flags ...string) []string {
	out := make([]string, 0, len(args))
	for _, a := range args {
		drop := false
		for _, f := range flags {
			if a == f {
				drop = true
				break
			}
		}
		if !drop {
			out = append(out, a)
		}
	}
	return out
}

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

// joinDisplay 把命令拼成可读字符串；classpath 之类超长的参数折叠掉，
// 否则一行几千字符没法看（Python 版同样处理）。
func joinDisplay(cmd []string) string {
	parts := make([]string, len(cmd))
	for i, c := range cmd {
		if len(c) < 60 {
			parts[i] = c
		} else {
			parts[i] = fmt.Sprintf("<…%d 字符>", len(c))
		}
	}
	return strings.Join(parts, " ")
}

