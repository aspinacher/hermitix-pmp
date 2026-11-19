// Command build 是 `hutil build` 子命令：Maven 构建统一入口。
//
// 从 `tools/build.py` 迁来。**保留两个实测确立的行为**：
//  1. 一次只收一个 action——`clean package` 连写是 argparse 报错的形态，
//     这里给一句能直接照做的提示（Python 侧 2026-11-10 才修好，Go 侧直接做对）；
//  2. 成功/失败都打印明确横幅 + 退出码 0/1（CI 与 check_all 靠它）。
package build

import (
	"fmt"
	"os"
	"runtime"
	"strings"

	"hermitix/hutil/internal/mvn"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

// ACTIONS 合法 action（**单一来源**：usage 与校验都用它）。
var ACTIONS = []string{"test", "coverage", "compile", "clean", "package", "java-version", "all", "install"}

// Run 入口：args 已去掉子命令名本身。
func Run(args []string) int {
	if len(args) == 0 {
		usage()
		return 2
	}

	// 一次只收一个 action。连写时给可直接照做的提示，而不是让人去读 usage。
	given := []string{}
	for _, a := range args {
		for _, act := range ACTIONS {
			if a == act {
				given = append(given, a)
			}
		}
	}
	if len(given) > 1 {
		fmt.Println("=== Hermitix Build Helper ===")
		fmt.Printf("错误：一次只能执行一个操作（你给了 %s）。\n", strings.Join(given, " "))
		fmt.Println("      clean 与 package 是两个子命令，请分开调：")
		fmt.Println("          build clean")
		fmt.Println("          build package")
		return 2
	}

	action := args[0]
	rest := args[1:]

	// **help 要在横幅之前拦**：先打横幅再报「未知 action: --help」很别扭，
	// 且那样 exit 是 1 而不是 0（Python 版 argparse 的 -h 是 exit 0）。
	if action == "-h" || action == "--help" {
		usage()
		return 0
	}

	var testClass string
	var extra []string
	var profiles []string
	for i := 0; i < len(rest); i++ {
		a := rest[i]
		switch {
		case a == "-t" || a == "--test-class":
			if i+1 < len(rest) {
				testClass = rest[i+1]
				i++
			}
		case strings.HasPrefix(a, "--test-class="):
			testClass = strings.TrimPrefix(a, "--test-class=")
		case a == "-e" || a == "--extra-args":
			if i+1 < len(rest) {
				extra = append(extra, rest[i+1:]...)
				i = len(rest)
			}
		case a == "-P" || a == "--profile":
			if i+1 < len(rest) {
				profiles = append(profiles, rest[i+1])
				i++
			}
		case strings.HasPrefix(a, "-P"):
			profiles = append(profiles, strings.TrimPrefix(a, "-P"))
		}
	}

	fmt.Println("=== Hermitix Build Helper ===")
	fmt.Printf("Project: %s\n", paths.Root)
	fmt.Printf("Platform: %s\n", runtime.GOOS)
	fmt.Printf("Action: %s\n\n", action)

	// **并发闸（L4）**：build 全家族（clean/compile/test/coverage/package/install/all）互斥——
	// clean 与 package 并发会把 target/ 撕开；两条 Maven 并发=内存峰值叠加（16 册事故根因 4）。
	// 闸是 OS 级字节锁：进程死了锁自动消失，无陈锁；冲突时报错会带「上次登记」。
	releaseGate, err := proc.AcquireGate("build " + action)
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	defer releaseGate()

	// dispatch 返回：0=成功 / 1=构建失败 / -2=参数错
	rc := dispatch(action, testClass, extra, profiles)
	if rc == -2 {
		return 2
	}

	fmt.Println()
	if rc == 0 {
		fmt.Println("=== BUILD SUCCESS ===")
		return 0
	}
	fmt.Println("=== BUILD FAILED ===")
	return 1
}

func dispatch(action, testClass string, extra, profiles []string) int {
	r := mvn.New()
	switch action {
	case "java-version":
		return boolToRC(mvn.JavaVersion())
	case "clean":
		return boolToRC(r.Clean())
	case "compile":
		return boolToRC(r.Compile(profiles))
	case "test":
		return boolToRC(r.Test(testClass, extra, profiles))
	case "coverage":
		// 覆盖率报告由 pom 的 jacoco 插件在 test 阶段生成（无需额外 goal）。
		ok := r.Test(testClass, extra, profiles)
		if ok {
			fmt.Println()
			fmt.Println("覆盖率报告: target/site/jacoco/index.html（明细 target/site/jacoco/jacoco.csv）")
			fmt.Println("文本汇总:  build cov             # 按类列出未覆盖行/分支")
		}
		return boolToRC(ok)
	case "package":
		return boolToRC(r.Package(profiles))
	case "install":
		return boolToRC(r.Install(profiles))
	case "all":
		ok := r.Clean()
		if ok {
			ok = r.Compile(profiles)
		}
		if ok {
			ok = r.Test(testClass, extra, profiles)
		}
		if ok {
			ok = r.Package(profiles)
		}
		return boolToRC(ok)
	default:
		fmt.Printf("未知 action: %s\n\n", action)
		usage()
		// 用 exit 2 与 argparse 的 invalid choice 对齐（调用方/CI 靠退出码区分
		// 「参数错」与「构建失败」——后者才是 1）。
		return -2
	}
}

// boolToRC 成功→0 / 失败→1。**参数错用 -2 另行表示**，别混在"构建失败"里。
func boolToRC(ok bool) int {
	if ok {
		return 0
	}
	return 1
}

func usage() {
	fmt.Println("用法: hutil build <action> [选项]")
	fmt.Println()
	fmt.Println("action: " + strings.Join(ACTIONS, " | "))
	fmt.Println()
	fmt.Println("选项:")
	fmt.Println("  -t, --test-class NAME  只跑某个测试类（action=test/coverage）")
	fmt.Println("  -e, --extra-args ...   透传给 Maven 的额外参数")
	fmt.Println("  -P, --profile NAME     Maven profile（可重复；宿主构建用）")
	fmt.Println()
	fmt.Println("示例:")
	fmt.Println("  build compile")
	fmt.Println("  build test -T GroovyScriptEngineIsolationTest")
	fmt.Println("  build package -P micronaut -P quarkus")
}
