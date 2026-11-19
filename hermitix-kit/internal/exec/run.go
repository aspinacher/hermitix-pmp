package exec

import (
	"fmt"
	"io"
	"os"
	stdexec "os/exec"
	"path/filepath"
	"strings"
)

// RunLogged 执行外部命令:stdout/stderr 直连当前进程并同步落盘日志;
// 返回子进程退出码(起不动 → -1 + err)。
//
// 退出码必须透传:脚本与 CI 靠它判断成败,包一层吞掉码是最坑的(蓝本教训)。
// 日志落盘 .tmp/(规范 §6):会话中断后能从日志定位批次,不重复跑昂贵命令。
func RunLogged(argv []string, dir string, env []string, logPath string) (int, error) {
	return RunLoggedTo(argv, dir, env, logPath, nil)
}

// RunLoggedTo 同 RunLogged,但控制台输出走 console(nil = 当前进程 stdout);
// 冒烟等安静场景传 io.Discard——控制台只留结论,明细照常落盘。
func RunLoggedTo(argv []string, dir string, env []string, logPath string, console io.Writer) (int, error) {
	if len(argv) == 0 {
		return -1, fmt.Errorf("命令为空")
	}
	c := stdexec.Command(argv[0], argv[1:]...)
	c.Dir = dir
	c.Env = env
	c.Stdin = os.Stdin
	var w io.Writer = console
	if w == nil {
		w = os.Stdout
	}
	if logPath != "" {
		if err := os.MkdirAll(filepath.Dir(logPath), 0o755); err != nil {
			return -1, fmt.Errorf("建日志目录失败:%w", err)
		}
		f, err := os.Create(logPath)
		if err != nil {
			return -1, fmt.Errorf("建日志文件 %s 失败:%w", filepath.ToSlash(logPath), err)
		}
		defer f.Close()
		w = io.MultiWriter(w, f)
	}
	c.Stdout = w
	c.Stderr = w
	if err := c.Run(); err != nil {
		if ee, ok := err.(*stdexec.ExitError); ok {
			return ee.ExitCode(), nil
		}
		return -1, fmt.Errorf("执行 %s 失败:%w", strings.Join(argv, " "), err)
	}
	return 0, nil
}

// ChildEnv 构造子进程环境:设 JAVA_HOME 并把 JDK 的 bin 前置到 PATH。
// 必须前置而不是只设 JAVA_HOME:mvn.cmd 之类按 PATH 找 java,
// 而 PATH 上的 java 未必是我们要的 JDK 25。其余环境变量原样继承。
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

// MergeMavenOpts 把 UTF-8 编码参数并进既有 MAVEN_OPTS:只追加+去重,
// 不覆盖调用方已给的堆参数之类(蓝本同款逻辑)。
func MergeMavenOpts(existing string) string {
	const enc = "-Dfile.encoding=UTF-8"
	if strings.Contains(existing, enc) {
		return strings.TrimSpace(existing)
	}
	if existing == "" {
		return enc
	}
	return enc + " " + strings.TrimSpace(existing)
}
