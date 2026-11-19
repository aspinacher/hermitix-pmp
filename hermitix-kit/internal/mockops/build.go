package mockops

import (
	"fmt"
	"os"
	stdexec "os/exec"
	"path/filepath"
	"strings"
	"time"

	"hermitix-kit/internal/exec"
	"hermitix-kit/internal/memguard"
	"hermitix-kit/internal/proc"
)

// BuildActions 合法 action(单一来源:校验与 usage 都用它)——蓝本 hutil build 同表。
var BuildActions = []string{"test", "coverage", "compile", "clean", "package", "java-version", "all", "install"}

// BuildOpts hx mock build/test 的选项。
type BuildOpts struct {
	TestClass   string   // -t:只跑某个测试类(test/coverage)
	Extra       []string // -e:透传给 Maven 的额外参数
	Profiles    []string // -P:Maven profile(可重复)
	Force       bool     // 内存守护拒绝时强行放行
	DryRun      bool
	ThresholdMB uint64 // 内存守护阈值(来自注册表)
}

// Build 执行一个 Maven action。与蓝本 hutil build 语义对齐:
//
//  1. 一次只收一个 action——clean 与 package 连写是当年 6 处文档教跑不通的坑,
//     显式拒绝并给正确写法(退出码 2,蓝本 Python 侧 2026-11-10 修过、Go 侧直接做对);
//  2. 持重型命令闸(与 e2e-smoke 等互斥;闸是 OS 级字节锁,进程死锁自动消失);
//  3. 内存守护(kit 纪律:可用 < 阈值拒绝,--force 覆盖)+ MAVEN_OPTS 缺省 -Xmx2g
//     (Maven 默认堆 = 物理内存 1/4,与 Go 编译/Docker 并行会压穿机器——蓝本实测);
//  4. 成功/失败打印横幅 + 退出码 0/1(CI 与调用方靠它)。
//
// 返回 (0, nil) 成功;(1, nil) 构建失败;(2, err) 参数错。
func (e *Env) Build(action string, o BuildOpts) (int, error) {
	if !knownAction(action) {
		return 2, fmt.Errorf("未知 action %q;可用:%s", action, strings.Join(BuildActions, " | "))
	}
	// 一次只收一个 action:action 与 extra 里再出现 action 名都算连写(蓝本同款扫描)。
	if given := collectActions(action, o.Extra); len(given) > 1 {
		return 2, fmt.Errorf("一次只能执行一个操作(你给了 %s)。clean 与 package 是两个子命令,请分开调:\n  hx mock build clean\n  hx mock build package", strings.Join(given, " "))
	}

	if o.DryRun {
		for i, goals := range e.mvnPlan(action, o) {
			fmt.Printf("[dry-run] 步骤 %d:mvn %s(workdir %s)\n", i+1, strings.Join(goals, " "), filepath.ToSlash(e.Root))
		}
		if action == "java-version" {
			fmt.Printf("[dry-run] 步骤:%s -version\n", filepath.ToSlash(e.JavaBin))
		}
		fmt.Println("dry-run 结束:未执行任何构建。")
		return 0, nil
	}

	// 重型命令闸:build 全家族互斥——clean 与 package 并发会把 target/ 撕开,
	// 两条 Maven 并发 = 内存峰值叠加(蓝本 16 册事故根因 4)。
	release, err := proc.AcquireGate(filepath.Join(e.KitRoot, ".tmp"), "hx mock build "+action)
	if err != nil {
		return 1, err
	}
	defer release()

	// 内存守护(降载纪律);java-version 只查版本,免检。
	if action != "java-version" {
		if err := memguard.Guard(o.ThresholdMB, o.Force); err != nil {
			return 2, err
		}
	}

	fmt.Println("=== hx mock build(" + e.label() + ") ===")
	fmt.Printf("Project: %s\n", filepath.ToSlash(e.Root))
	fmt.Printf("Action: %s\n\n", action)

	var rc int
	switch action {
	case "java-version":
		rc = e.javaVersion()
	case "all":
		rc = e.runGoals("clean", o)
		if rc == 0 {
			rc = e.runGoals("compile", o)
		}
		if rc == 0 {
			rc = e.runGoals("test", o)
		}
		if rc == 0 {
			rc = e.runGoals("package", o)
		}
	default:
		rc = e.runGoals(action, o)
	}
	if action == "coverage" && rc == 0 {
		fmt.Println()
		fmt.Println("覆盖率报告: target/site/jacoco/index.html(明细 target/site/jacoco/jacoco.csv)")
	}
	fmt.Println()
	if rc == 0 {
		fmt.Println("=== BUILD SUCCESS ===")
		return 0, nil
	}
	fmt.Println("=== BUILD FAILED ===")
	return 1, nil
}

// mvnPlan 纯函数:action → 若干步 Maven goals(package/clean 的跳测口径与蓝本一致)。
func (e *Env) mvnPlan(action string, o BuildOpts) [][]string {
	profiles := make([]string, 0, len(o.Profiles))
	for _, p := range o.Profiles {
		profiles = append(profiles, "-P"+p)
	}
	testGoals := append(append([]string{}, profiles...), "test")
	if o.TestClass != "" {
		testGoals = append(testGoals, "-Dtest="+o.TestClass)
	}
	testGoals = append(testGoals, o.Extra...)
	switch action {
	case "clean":
		return [][]string{{"clean"}}
	case "compile":
		return [][]string{append(append([]string{}, profiles...), "compile")}
	case "test", "coverage":
		// 覆盖率报告由 pom 的 jacoco 插件在 test 阶段生成,无需额外 goal(蓝本同款)。
		return [][]string{testGoals}
	case "package":
		return [][]string{append(append(append([]string{}, profiles...), "package"), "-DskipTests")}
	case "install":
		return [][]string{append(append(append([]string{}, profiles...), "install"), "-DskipTests")}
	default:
		return nil
	}
}

// runGoals 跑一步 Maven:定位 mvn → 组装命令 → 带日志执行,退出码透传。
func (e *Env) runGoals(action string, o BuildOpts) int {
	plan := e.mvnPlan(action, o)
	if len(plan) == 0 {
		fmt.Printf("未知 action: %s\n", action)
		return 1
	}
	mvn, err := exec.FindMvn()
	if err != nil {
		fmt.Println(err)
		return 1
	}
	env := append(exec.ChildEnv(e.JavaHome), "MAVEN_OPTS="+mavenOpts())
	for _, goals := range plan {
		argv := append([]string{mvn, "-B"}, goals...)
		logPath := filepath.Join(e.KitRoot, ".tmp",
			fmt.Sprintf("mock-build-%s-%s.log", action, time.Now().Format("20060102-150405")))
		fmt.Printf("[MVN] %s\n  日志:%s\n", strings.Join(argv, " "), filepath.ToSlash(logPath))
		code, err := exec.RunLogged(argv, e.Root, env, logPath)
		if err != nil {
			fmt.Println(err)
			return 1
		}
		if code != 0 {
			return code // 退出码透传:构建失败按子进程码退出
		}
	}
	return 0
}

// mavenOpts 内存护栏:Maven 默认堆上限是物理内存的 1/4(本机 32GB ⇒ 8GB),
// 与 Go 编译/Docker 并行时峰值叠加会把机器压穿(蓝本实测)。调用方没给堆参数时
// 限到 2GB;再并上 UTF-8 编码参数(kit exec 内核,只追加不覆盖)。
func mavenOpts() string {
	mo := strings.TrimSpace(os.Getenv("MAVEN_OPTS"))
	if mo == "" {
		mo = "-Xmx2g"
	}
	return exec.MergeMavenOpts(mo)
}

// javaVersion 检查 java -version(实际输出随 kit 定位的 JDK25)。
// Java 的 -version 输出走 stderr,必须合并读取(蓝本踩过)。
func (e *Env) javaVersion() int {
	cmd := stdexec.Command(e.JavaBin, "-version")
	out, err := cmd.CombinedOutput()
	os.Stdout.Write(out)
	if err != nil {
		fmt.Println(err)
		return 1
	}
	if cmd.ProcessState != nil && cmd.ProcessState.ExitCode() != 0 {
		return 1
	}
	return 0
}

func knownAction(a string) bool {
	for _, k := range BuildActions {
		if k == a {
			return true
		}
	}
	return false
}

func (e *Env) label() string {
	// mock 仓库根的末段即项目目录名(蓝本 build 横幅打仓库根路径,这里给短名)
	return filepath.Base(e.Root)
}

// collectActions 纯函数:action + extra 里出现的合法 action 名(连写检测用,蓝本同款扫描)。
func collectActions(action string, extra []string) []string {
	given := []string{}
	for _, a := range append([]string{action}, extra...) {
		if knownAction(a) {
			given = append(given, a)
		}
	}
	return given
}
