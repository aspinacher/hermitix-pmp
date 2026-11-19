// Package bg 提供「把一条工具任务丢到后台跑」的能力。
//
// 为什么需要：部署（1m41s）与全量测试（5–9min）都是**长任务**，前台跑会把开发
// 卡住——起一条后台任务后应该能立刻接着改代码，而不是盯着进度条等。
//
// 做法：**重新执行自己**（同一条命令行），把子进程的 stdout/stderr 重定向到日志文件，
// 父进程立刻返回。子进程结束时把自己的**真实退出码**写进状态文件，父进程据此
// 回答「跑完没有、成没成」——**绝不**用「进程没了」当成「成功」（那是最难查的
// 一类假绿：命令说成功、其实中途崩了）。
//
// 三份文件落在 var/bg/ 下（**不入库**，`/var/` 整个被 gitignore）：
//
//	<name>.log     子进程的输出（人看的那份）
//	<name>.pid     启动信息（pid + 任务名 + 参数 + 启动时刻）
//	<name>.status  结束状态（退出码 + 结束时刻）——由**子进程自己**在退出前写
//
// **为什么不在 target/ 下**：target/ 是**可随手清掉**的产物目录，而 `deploy` 第一步就是
// `mvn clean`——日志文件正被后台进程写着，`clean` 会把它删掉，于是 Maven 报
//「Failed to delete target/bg/deploy-now.log」而**整个部署失败**（实测踩过）。
// 运行物按项目约定落 var/（与 SQLite 库、上传文件同处，不可删）。
//
// 状态判定三态：
//   - 有 status 文件 → 已结束，退出码是真的
//   - 无 status 文件但 pid 还活着 → 还在跑
//   - 无 status 文件且 pid 已不在 → **中途没了**（被强杀 / 崩溃），退出码未知
//
// 最后一态正是「不能拿『进程没了』当成功」的地方：它会被明确报成「中途没了」，
// 而不会被误判成成功。
package bg

import (
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

const (
	// StatusEnvVar 是子进程读到的环境变量名：值是「退出码该写到哪个文件」。
	// 用环境变量而不是命令行参数——命令行参数会被任务自己解析，容易撞。
	StatusEnvVar = "HERMITIX_BG_STATUS"

	// dirName 是状态目录名（相对 var/）。
	dirName = "bg"
)

// Run 是一次后台任务的启动信息（父进程写进 .pid 文件）。
type Run struct {
	Name      string    `json:"name"`
	PID       int       `json:"pid"`
	Task      string    `json:"task"`
	Args      []string  `json:"args"`
	StartedAt time.Time `json:"startedAt"`
}

// Status 是一次后台任务的当前状态。
type Status struct {
	Run
	LogPath string `json:"logPath"`

	// Running 为真表示进程还活着。
	Running bool `json:"running"`
	// HasExit 为真表示子进程写完了状态文件（退出码可信）。
	HasExit bool `json:"hasExit"`
	// ExitCode 是子进程的真实退出码（仅 HasExit 为真时有效）。
	ExitCode int `json:"exitCode"`
	// FinishedAt 是结束时刻（仅 HasExit 为真时有效）。
	FinishedAt time.Time `json:"finishedAt"`
}

// State 给人看的一句话状态。
func (s Status) State() string {
	switch {
	case s.HasExit:
		if s.ExitCode == 0 {
			return "已完成（退出码 0）"
		}
		return fmt.Sprintf("已完成但失败（退出码 %d）", s.ExitCode)
	case s.Running:
		return "运行中"
	default:
		return "中途没了（进程已不在，且没写退出码——可能被强杀或崩溃）"
	}
}

// Dir 返回状态目录（<root>/var/bg）。
//
// 落 var/ 而不是 target/：target/ 是可随手清掉的产物目录，而 `deploy` 第一步
// 就是 `mvn clean`——日志正被后台进程写着，clean 会把它删掉、部署直接失败（实测踩过）。
func Dir(root string) string {
	return filepath.Join(root, "var", dirName)
}

// Start 在后台起一条**工具任务**（重新执行自己这条命令）。
//
// taskArgs 是**完整的**任务命令行（含任务名），如 {"deploy", "--fresh"}。
// 它会被拼到当前可执行文件后面重新执行——所以后台跑的和前台跑的**是同一条命令**，
// 不存在「后台版走另一套逻辑」。
//
// **退出码怎么来**：子进程**自己**在退出前把退出码写进状态文件（工具的主程序就是这么做的，
// 见 cmd/hermitix-orbit-tool/main.go）。父进程不等它（等了就不是后台了），所以父进程**不能**
// 替子进程猜退出码。没写（被强杀 / 不是本工具的程序）→ 状态报「中途没了」，**不谎报成功**。
//
// ⚠ **只用于「跑自己」**。要给任意程序做后台执行用 {@link StartProgram}——
// 本函数会重新执行**当前可执行文件**，在测试里那就是**测试二进制**：子进程把参数
// 当成「测试名过滤器」，于是又跑一遍匹配用例 → 指数级增殖（实测一次测试跑出
// 14 万个临时目录，把 C 盘塞满、JVM 起不来）。
func Start(root string, name string, taskArgs []string) (Status, error) {
	if name == "" {
		return Status{}, fmt.Errorf("后台任务需要名字")
	}
	if len(taskArgs) == 0 {
		return Status{}, fmt.Errorf("后台任务需要任务名")
	}
	self, err := os.Executable()
	if err != nil {
		return Status{}, fmt.Errorf("定位当前可执行文件失败：%w", err)
	}
	st, err := spawn(root, name, self, taskArgs, nil, Run{
		Name: sanitize(name),
		Task: taskArgs[0],
		Args: taskArgs[1:],
	})
	if err != nil {
		return Status{}, err
	}
	return st, nil
}

// StartProgram 在后台起一条**任意程序**。
//
// 与 {@link Start} 的区别：{@link Start} 跑的是「自己」（工具的某条任务），
// 本函数跑的是**给定的可执行文件**。测试要跑的是外部程序，走 {@link Start} 会被
// 当成「重新执行测试二进制」→ 递归增殖（见 {@link Start} 的警告）。
//
// **退出码同样靠子进程自报**（{@link StatusEnvVar} 指向状态文件）：本函数不替子进程
// 猜退出码。子进程不认这个约定 → 没有状态文件 → 状态报「中途没了」。
//
// env 追加的环境变量（可为 nil）：除状态文件路径外还要传给子进程的变量。
func StartProgram(root string, name string, program string, args []string, env []string) (Status, error) {
	if name == "" {
		return Status{}, fmt.Errorf("后台任务需要名字")
	}
	return spawn(root, name, program, args, env, Run{
		Name: sanitize(name),
		Task: filepath.Base(program),
		Args: args,
	})
}

// spawn 是两者的共同实现：起进程、落 pid 文件、返回状态。
//
// run 里的 Name / Task / Args 是**要记进 pid 文件的**那些（调用方决定：
// 工具任务记任务名，任意程序记可执行文件名）。
func spawn(root string, name string, program string, args []string, env []string, run Run) (Status, error) {
	dir := Dir(root)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return Status{}, fmt.Errorf("创建后台状态目录失败：%w", err)
	}

	logPath := filepath.Join(dir, name+".log")
	pidPath := filepath.Join(dir, name+".pid")
	statusPath := filepath.Join(dir, name+".status")

	// 上一次的残留先清掉：否则旧 status 文件会让人以为「这次已经跑完了」。
	_ = os.Remove(statusPath)

	logFile, err := os.Create(logPath)
	if err != nil {
		return Status{}, fmt.Errorf("创建日志文件失败：%w", err)
	}
	defer logFile.Close()

	cmd := exec.Command(program, args...)
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	cmd.Dir, err = os.Getwd()
	if err != nil {
		return Status{}, fmt.Errorf("取工作目录失败：%w", err)
	}
	cmd.Env = append(os.Environ(), env...)
	cmd.Env = append(cmd.Env, StatusEnvVar+"="+statusPath)

	detach(cmd)

	if err := cmd.Start(); err != nil {
		return Status{}, fmt.Errorf("启动后台任务失败：%w", err)
	}
	pid := cmd.Process.Pid
	// 不 Wait：父进程不该被子进程的结束卡住。Release 后 Go 运行时不再管它，
	// 存活判定改由 status 查询时的 pid 探测来做。
	_ = cmd.Process.Release()

	run.PID = pid
	run.StartedAt = time.Now()
	if err := writeJSON(pidPath, run); err != nil {
		return Status{}, err
	}

	return Status{
		Run:     run,
		LogPath: logPath,
		Running: true,
	}, nil
}

// WriteExit 由**子进程**在退出前调用：把真实退出码写进状态文件。
//
// 写法是「先写临时文件、再原子改名」——查询方绝不会读到写了一半的内容
// （否则会看到半个 JSON，误判成「中途没了」）。
func WriteExit(path string, code int) error {
	if path == "" {
		return nil
	}
	payload := struct {
		ExitCode   int       `json:"exitCode"`
		FinishedAt time.Time `json:"finishedAt"`
	}{ExitCode: code, FinishedAt: time.Now()}
	tmp := path + ".tmp"
	if err := writeJSON(tmp, payload); err != nil {
		return err
	}
	if err := os.Rename(tmp, path); err != nil {
		// 改名失败（Windows 上目标已存在时会这样）：先删再改名。
		_ = os.Remove(path)
		if err2 := os.Rename(tmp, path); err2 != nil {
			return fmt.Errorf("写退出码状态失败：%w", err2)
		}
	}
	return nil
}

// Lookup 查一个后台任务的当前状态。
func Lookup(root string, name string) (Status, error) {
	name = sanitize(name)
	dir := Dir(root)

	var run Run
	if err := readJSON(filepath.Join(dir, name+".pid"), &run); err != nil {
		return Status{}, fmt.Errorf("找不到后台任务 %q（先起一条：hermitix-orbit-tool bg <任务>）", name)
	}

	st := Status{
		Run:     run,
		LogPath: filepath.Join(dir, name+".log"),
	}

	var done struct {
		ExitCode   int       `json:"exitCode"`
		FinishedAt time.Time `json:"finishedAt"`
	}
	if err := readJSON(filepath.Join(dir, name+".status"), &done); err == nil {
		st.HasExit = true
		st.ExitCode = done.ExitCode
		st.FinishedAt = done.FinishedAt
		return st, nil
	}

	// 没有状态文件 → 还没写退出码。进程在不在？
	st.Running = alive(run.PID)
	return st, nil
}

// List 列出全部后台任务（按启动时刻倒序）。
func List(root string) ([]Status, error) {
	dir := Dir(root)
	entries, err := os.ReadDir(dir)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, nil
		}
		return nil, err
	}
	var out []Status
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".pid") {
			continue
		}
		name := strings.TrimSuffix(e.Name(), ".pid")
		st, err := Lookup(root, name)
		if err != nil {
			continue
		}
		out = append(out, st)
	}
	// 简单的倒序（按启动时刻）：条目不多，插入排序足够。
	for i := 1; i < len(out); i++ {
		for j := i; j > 0 && out[j].StartedAt.After(out[j-1].StartedAt); j-- {
			out[j], out[j-1] = out[j-1], out[j]
		}
	}
	return out, nil
}

// Kill 停掉一个还在跑的后台任务，并清掉它的状态文件。
func Kill(root string, name string) error {
	name = sanitize(name)
	st, err := Lookup(root, name)
	if err != nil {
		return err
	}
	if !st.Running {
		return fmt.Errorf("任务 %q 没在跑（%s）", name, st.State())
	}
	if err := terminate(st.PID); err != nil {
		return err
	}
	// 清掉 pid/status：留着会让人以为还在跑。
	_ = os.Remove(filepath.Join(Dir(root), name+".pid"))
	_ = os.Remove(filepath.Join(Dir(root), name+".status"))
	return nil
}

// Clean 删掉已结束任务的 pid/status 文件（留日志）。
func Clean(root string) (int, error) {
	dir := Dir(root)
	entries, err := os.ReadDir(dir)
	if err != nil {
		if os.IsNotExist(err) {
			return 0, nil
		}
		return 0, err
	}
	n := 0
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".pid") {
			continue
		}
		name := strings.TrimSuffix(e.Name(), ".pid")
		st, err := Lookup(root, name)
		if err != nil || st.Running {
			continue
		}
		_ = os.Remove(filepath.Join(dir, name+".pid"))
		_ = os.Remove(filepath.Join(dir, name+".status"))
		n++
	}
	return n, nil
}

// ---------- 内部小工具 ----------

// sanitize 把任务名收拾成安全的文件名（不许带路径分隔符）。
func sanitize(name string) string {
	name = strings.TrimSpace(name)
	var b strings.Builder
	for _, r := range name {
		switch {
		case r >= 'a' && r <= 'z', r >= 'A' && r <= 'Z', r >= '0' && r <= '9':
			b.WriteRune(r)
		case r == '-' || r == '_' || r == '.':
			b.WriteRune(r)
		default:
			b.WriteRune('_')
		}
	}
	out := b.String()
	if out == "" {
		return "task"
	}
	return out
}

// writeJSON 写 JSON 文件。
func writeJSON(path string, v any) error {
	data, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return fmt.Errorf("序列化失败：%w", err)
	}
	if err := os.WriteFile(path, data, 0o644); err != nil {
		return fmt.Errorf("写 %s 失败：%w", path, err)
	}
	return nil
}

// readJSON 读 JSON 文件。
func readJSON(path string, v any) error {
	data, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	return json.Unmarshal(data, v)
}

// ── shd：计划任务托底的后台运行（T-19）──
//
// bg 起的子进程挂在本会话的进程树上（作业对象连坐）——会话一退出就被带走
// （2026-11-12 实测：DSH 会话里 `bg test` 中途没了，全量 mvn test 5–9 分钟跑不完）。
// shd 把任务交给**任务计划程序**（独立会话）运行：进程树连坐免疫；
// 退出码依旧由内层进程自报（同一套 status/log 文件，`status` 直接可用）。
const (
	// ShdPidFileEnv 内层进程据此知道该把**真实 pid** 落到哪个 pid 文件。
	ShdPidFileEnv = "HERMITIX_SHD_PIDFILE"
	// ShdRunFileEnv 内层进程据此读回 Run 元信息（任务名/参数），补全 pid 文件。
	ShdRunFileEnv = "HERMITIX_SHD_RUNFILE"
)

// WriteRun 把 pid 文件（Run 结构）原子落盘。
func WriteRun(path string, run Run) error {
	return writeJSON(path, run)
}

// ReadRun 读回 run JSON（shd 的内层进程用它补全元信息）。
func ReadRun(path string) (Run, error) {
	var run Run
	err := readJSON(path, &run)
	return run, err
}

// AdoptShdPid shd 内层进程**自报真实 pid**：读回占位 run（pid=0），改 pid 后落 pid 文件。
func AdoptShdPid(pidPath, runPath string, pid int) error {
	run, err := ReadRun(runPath)
	if err != nil {
		return err
	}
	run.PID = pid
	return writeJSON(pidPath, run)
}
