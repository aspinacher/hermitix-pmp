// Package shell 封装「调外部命令」这件小事。
//
// 存在的理由：deploy / lab_up / lab_down / agent_up / browser_smoke 这几个任务都要
// 调 docker / node 等外部程序，而每个都自己 exec.Command 一遍会重复四件事——
// 找不到可执行文件时给出可操作的报错、输出透传（否则长命令看起来像卡死）、
// Ctrl-C 能传到子进程、以及超时。
//
// 只用标准库，不引任何依赖（本工具的约定）。
package shell

import (
	"fmt"
	"os"
	"os/exec"
	"strings"
)

// Run 执行一条命令，stdout/stderr 直接透传到本进程。
//
// dir 为空表示当前目录。args 不含程序名。
// 退出码非 0 时返回 error，错误信息带上退出码与完整命令（便于复现）。
func Run(dir, name string, args ...string) error {
	return RunWith(nil, dir, name, args...)
}

// RunWith 同 Run，但允许追加环境变量（形如 "K=V"；空 env 表示继承当前环境）。
func RunWith(env []string, dir, name string, args ...string) error {
	path, err := LookPath(name)
	if err != nil {
		return err
	}
	cmd := exec.Command(path, args...)
	cmd.Dir = dir
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	cmd.Stdin = os.Stdin // 交互式命令（如 docker login）能收输入
	if len(env) > 0 {
		cmd.Env = append(os.Environ(), env...)
	}
	return run(cmd)
}

// Output 执行命令并采集 stdout（stderr 仍透传），返回去掉首尾空行的输出。
//
// 适合「调外部工具拿一段结果」的场景（如 node 的版本号、compose ps 的 json）。
func Output(dir, name string, args ...string) (string, error) {
	path, err := LookPath(name)
	if err != nil {
		return "", err
	}
	cmd := exec.Command(path, args...)
	cmd.Dir = dir
	cmd.Stderr = os.Stderr
	out, err := cmd.Output()
	if err != nil {
		return "", fmt.Errorf("执行 %s 失败: %w", strings.Join(append([]string{name}, args...), " "), err)
	}
	return strings.TrimSpace(string(out)), nil
}

// LookPath 找可执行文件；找不到时给出「怎么装/配」的提示而非一句 not found。
func LookPath(name string) (string, error) {
	if path, err := exec.LookPath(name); err == nil {
		return path, nil
	}
	return "", fmt.Errorf("找不到命令 %q：请确认已安装并已加进 PATH（本任务需要它）", name)
}

// run 执行并包装错误：带退出码与完整命令行，方便照着重跑。
func run(cmd *exec.Cmd) error {
	err := cmd.Run()
	if err == nil {
		return nil
	}
	full := cmd.Path
	if len(cmd.Args) > 1 {
		full += " " + strings.Join(cmd.Args[1:], " ")
	}
	if ee, ok := err.(*exec.ExitError); ok {
		return fmt.Errorf("%s 退出码 %d", full, ee.ExitCode())
	}
	return fmt.Errorf("启动 %s 失败: %w", full, err)
}
