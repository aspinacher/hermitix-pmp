// Package mvn Maven 调用封装（原 tools/utils/maven.py 的 Go 版）。
//
// 保留 Python 侧的三个关键决定：
//  1. Windows 上走 `cmd /c`（mvnw.cmd 是 .cmd，直接 exec 会失败）；
//  2. 子进程输出 captured 成 bytes、**宽松解码后统一打印**（Go 侧就是 encdec.SmartDecode）；
//  3. 返回值只用「退出码 == 0」，不额外解析 BUILD SUCCESS 字样——让 Maven 自己说成败。
package mvn

import (
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"strings"

	"hermitix/hutil/internal/encdec"
	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

// Runner Maven 执行器。
type Runner struct {
	Dir string // Maven 工程根（仓库根）
}

// New 造一个 Runner；自动挑 mvnw.cmd / mvnw。
func New() *Runner {
	r := &Runner{Dir: paths.JavaDir}
	return r
}

func (r *Runner) wrapper() string {
	if p := Join(paths.JavaDir, "mvnw.cmd"); fileExists(p) {
		return p
	}
	return Join(paths.JavaDir, "mvnw")
}

// run 执行 Maven 目标，返回「是否成功」。
// 输出**逐字节透传**给 stdout/stderr（不捕获后重排），这样 Maven 的进度输出
// 在交互式运行时是实时的——捕获会让长时间构建看似卡死。
func (r *Runner) run(goals []string, env map[string]string) bool {
	args := goals
	var name string
	var cmdArgs []string
	w := r.wrapper()
	if runtime.GOOS == "windows" {
		name = "cmd"
		// **每个参数独立加引号**：直接 strings.Join 会把含空格的路径切断。
		// （Python 侧也曾在这里用 ' '.join 拼串，是同类隐患。）
		parts := make([]string, 0, len(args)+1)
		parts = append(parts, w)
		parts = append(parts, args...)
		cmdArgs = append([]string{"/c"}, parts...)
	} else {
		name = w
		cmdArgs = args
	}

	fmt.Printf("[MVN] %s\n", strings.Join(append([]string{name}, cmdArgs...), " "))

	cmd := exec.Command(name, cmdArgs...)
	cmd.Dir = paths.JavaDir
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	cmd.Env = append(os.Environ(), "PYTHONIOENCODING=utf-8") // 兼容：不影响 Go，但保留原环境
	// **工具链单一来源**：maven 子进程的 JAVA_HOME 强制用 jdk 包定位的最新 JDK——
	// 环境变量里的 JAVA_HOME 可能指向旧 JDK（17→25 升级即此动因），不覆盖会让 mvnw 悄悄用旧的。
	if env == nil {
		env = map[string]string{}
	}
	if h := jdk.Home(); h != "" {
		env["JAVA_HOME"] = h
	}
	// **内存护栏**：Maven 默认堆上限是物理内存的 1/4（本机 32GB ⇒ 8GB），
	// 与 Go 编译 / Docker 并行时峰值叠加会把机器压穿（实测 Go 编译器 OOM 自杀，
	// 子进程异常退出会连带上层 Job 清理链崩）。限到 2GB：Maven 编译 Java 足够，
	// 峰值可控。MAVEN_OPTS 是 Maven 自己的约定，不影响被测 JVM。
	if env["MAVEN_OPTS"] == "" {
		env["MAVEN_OPTS"] = "-Xmx2g"
	}
	for k, v := range env {
		cmd.Env = append(cmd.Env, k+"="+v)
	}
	// **资源护栏（L3）**：整棵 Maven 进程树挂进带内存上限的 Job Object——
	// mvnw.cmd → java(Maven) → fork 出的编译/测试 JVM 全在树里；
	// hutil 若意外退出，KILL_ON_JOB_CLOSE 连树一起收，不留孤儿 java 占内存。
	if err := cmd.Start(); err != nil {
		fmt.Fprintf(os.Stderr, "[MVN] 启动失败: %v\n", err)
		return false
	}
	guard := proc.Attach(cmd, "MVN")
	err := cmd.Wait()
	guard.Close()
	if err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode() == 0
		}
		fmt.Fprintf(os.Stderr, "[MVN] 运行失败: %v\n", err)
		return false
	}
	return true
}

// profiles 转 -P 参数（允许重复 -P）。
func profileArgs(profiles []string) []string {
	out := make([]string, 0, len(profiles))
	for _, p := range profiles {
		out = append(out, "-P"+p)
	}
	return out
}

// Clean mvn clean
func (r *Runner) Clean() bool { return r.run([]string{"clean"}, nil) }

// Compile mvn compile（可带 profile）
func (r *Runner) Compile(profiles []string) bool {
	return r.run(append(profileArgs(profiles), "compile"), nil)
}

// Test mvn test（可指定测试类 + 额外参数 + profile）
func (r *Runner) Test(testClass string, extra, profiles []string) bool {
	args := profileArgs(profiles)
	args = append(args, "test")
	if testClass != "" {
		args = append(args, "-Dtest="+testClass)
	}
	args = append(args, extra...)
	return r.run(args, nil)
}

// Package mvn package（默认 -DskipTests；宿主构建同理）
func (r *Runner) Package(profiles []string) bool {
	args := append(profileArgs(profiles), "package", "-DskipTests")
	return r.run(args, nil)
}

// Install mvn install（默认 -DskipTests）
func (r *Runner) Install(profiles []string) bool {
	args := append(profileArgs(profiles), "install", "-DskipTests")
	return r.run(args, nil)
}

// DependencyTree mvn dependency:tree（核对 netty 版本仲裁时用）
func (r *Runner) DependencyTree() bool { return r.run([]string{"dependency:tree"}, nil) }

// JavaVersion 检查 java -version（检查能否跑 Java 21+；实际输出随 jdk 包选中的 JDK）。
// Java 的 -version 输出走 **stderr**，别只读 stdout（Python 侧踩过）。
func JavaVersion() bool {
	java := jdk.JavaBin()
	cmd := exec.Command(java, "-version")
	out, err := cmd.CombinedOutput()
	fmt.Print(encdec.SmartDecode(out))
	return err == nil && cmd.ProcessState != nil && cmd.ProcessState.ExitCode() == 0
}
