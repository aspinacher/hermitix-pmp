package bg

import (
	"fmt"
	"path/filepath"
	"strings"
)

// ShdPaths 一次 shd 启动落下的全部文件路径（PowerShell 脚本 / 日志 / 状态 / pid / 元信息）。
type ShdPaths struct {
	Script   string
	Log      string
	Status   string
	Pid      string
	Run      string
	TaskName string
	// TaskCommand 是注册进计划任务的 /TR 值（隐藏窗口的 PowerShell 调用）。
	TaskCommand string
}

// BuildShdScript 生成「计划任务托底」的 PowerShell 脚本与注册命令（shd 的纯函数半边，可单测）。
//
// **为什么是 ps1 而不是 bat**（用户 2026-11-12 反馈）：bat 经 schtasks 跑会在用户桌面
// **弹出 cmd 窗口**（无任何输出，纯打扰）。ps1 + `powershell -WindowStyle Hidden`
// 无窗口运行；退出码与状态文件约定不变。
//
// 脚本做四件事：设三个环境变量（pid / run / 状态文件）→ cd 到仓库根 → 重新执行**当前可执行文件**
// 的那条任务命令（合并输出追加到日志）。内层进程自报真实 pid 与退出码，`status` 据此三态如实回答。
//
// name 只许小写字母 / 数字 / 连字符 / 下划线（防路径逃逸）；参数逐个经 psQuote 单引号化——
// **不靠人手拼**（拼错一个引号就是静默错误）。
func BuildShdScript(root, exe, name string, taskArgs []string) (ShdPaths, string, error) {
	if name == "" {
		return ShdPaths{}, "", fmt.Errorf("shd 需要任务名（--as）")
	}
	for _, r := range name {
		ok := (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') || r == '-' || r == '_'
		if !ok {
			return ShdPaths{}, "", fmt.Errorf("shd 任务名只许小写字母 / 数字 / 连字符 / 下划线：%q", name)
		}
	}
	if len(taskArgs) == 0 {
		return ShdPaths{}, "", fmt.Errorf("shd 需要任务名")
	}
	if exe == "" {
		return ShdPaths{}, "", fmt.Errorf("shd 需要可执行文件路径")
	}
	dir := Dir(root)
	p := ShdPaths{
		Script:   filepath.Join(dir, name+".ps1"),
		Log:      filepath.Join(dir, name+".log"),
		Status:   filepath.Join(dir, name+".status"),
		Pid:      filepath.Join(dir, name+".pid"),
		Run:      filepath.Join(dir, name+".run"),
		TaskName: "hermitix-orbit-shd-" + name,
	}
	p.TaskCommand = TaskSchedulerCommand(p.Script)
	quoted := make([]string, 0, len(taskArgs))
	for _, a := range taskArgs {
		quoted = append(quoted, psQuote(a))
	}
	content := strings.Join([]string{
		"$env:" + ShdPidFileEnv + " = " + psQuote(p.Pid),
		"$env:" + ShdRunFileEnv + " = " + psQuote(p.Run),
		"$env:" + StatusEnvVar + " = " + psQuote(p.Status),
		"Set-Location -LiteralPath " + psQuote(root),
		"& " + psQuote(exe) + " " + strings.Join(quoted, " ") + " *>> " + psQuote(p.Log),
		"exit $LASTEXITCODE",
		"",
	}, "\r\n")
	return p, content, nil
}

// TaskSchedulerCommand 拼注册进计划任务的 /TR 值：隐藏窗口的 PowerShell 跑脚本。
//
// 抽成纯函数是为单测——「窗口隐藏」这个用户体验属性要靠机械断言钉住，
// 不能靠人眼每次 review（用户 2026-11-12 反馈「不要突然弹出 cmd 窗口没有任何输出」）。
func TaskSchedulerCommand(script string) string {
	return "powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File " + psQuote(script)
}

// psQuote 用单引号包住一个字面量（PowerShell 规则：内含单引号则翻倍）。
func psQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", "''") + "'"
}
