// verify_tray —— 验证 --tray 真的起来了：托盘进程、端口占用、以及退出后端口释放。
//
// 为什么用脚本而不是直接跑 bin/hermitix.exe：--tray 是阻塞的，
// 手工验证得开两个终端。而这个脚本要验的恰好是三件事的**时间关系**：
// 起来时端口通、跑着时进程在、退出后端口必须释放（那是最容易残留的一项）。
//
// 用法：
//
//	go run ./tools/verify/verify_tray
//
// 退出码：0 = 全部通过；1 = 任一断言失败。
package main

import (
	"bytes"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"time"
)

// 监听地址与 py 版一致：7791 避开开发常用的 7788 与 verify_native 的 7792。
const addr = "127.0.0.1:7791"

func main() {
	root := repoRoot()
	exe := filepath.Join(root, "bin", "hermitix.exe")
	if _, err := os.Stat(exe); err != nil {
		fatal("找不到 %s——先跑 tools\\build\\build.cmd", exe)
	}

	fmt.Println("=== 1. 启动 --tray ===")
	cmd := exec.Command(exe, "gui", "--tray", "--addr", addr)
	var out bytes.Buffer // 抓着子进程输出，只在"提前退出"时要看
	cmd.Stdout = &out
	cmd.Stderr = &out
	if err := cmd.Start(); err != nil {
		fatal("启动失败: %v", err)
	}
	// Wait 放进 goroutine 收尸，主流程靠"通道是否关闭"判断进程死活——
	// 不这样就得阻塞等退出，后面的端口/HTTP 采样全做不了。
	done := make(chan struct{})
	go func() {
		_ = cmd.Wait()
		close(done)
	}()

	// 等端口通（15 秒上限，300ms 一轮，与 py 版节奏相同）
	deadline := time.Now().Add(15 * time.Second)
	up := false
	for time.Now().Before(deadline) {
		select {
		case <-done:
			fmt.Printf("进程提前退出了，退出码 %d\n", exitCode(cmd))
			fmt.Print(out.String())
			os.Exit(1)
		default:
		}
		if portOpen(addr) {
			up = true
			break
		}
		time.Sleep(300 * time.Millisecond)
	}
	if !up {
		fmt.Println("15 秒内端口没通")
		killAndWait(cmd, done)
		os.Exit(1)
	}
	fmt.Println("  端口已通")

	fmt.Println("=== 2. HTTP 真的能服务 ===")
	if !httpOK() {
		fmt.Println("  失败")
		killAndWait(cmd, done)
		os.Exit(1)
	}
	fmt.Println("  /api/run/list 返回 200")

	fmt.Println("=== 3. 进程仍活着（托盘在跑消息循环）===")
	time.Sleep(3 * time.Second)
	select {
	case <-done:
		fmt.Printf("进程在端口还通着时就退了，退出码 %d\n", exitCode(cmd))
		os.Exit(1)
	default:
	}
	fmt.Printf("  进程存活，pid=%d\n", cmd.Process.Pid)

	fmt.Println("=== 4. 退出后端口必须释放 ===")
	// py 版的 p.terminate() 在 Windows 上就是 TerminateProcess，
	// 与 Go 的 Process.Kill 是同一个 API，语义不变。
	_ = cmd.Process.Kill()
	select {
	case <-done:
	case <-time.After(10 * time.Second):
		fmt.Println("  terminate 没能结束进程，改用 kill")
		_ = cmd.Process.Kill()
		<-done
	}

	// 端口释放与否必须看**事实**：连不上才算释放
	released := false
	deadline = time.Now().Add(10 * time.Second)
	for time.Now().Before(deadline) {
		if !portOpen(addr) {
			released = true
			break
		}
		time.Sleep(300 * time.Millisecond)
	}
	if !released {
		fmt.Println("  !! 端口在进程结束后仍被占用 —— 这正是最担心的残留")
		os.Exit(1)
	}
	fmt.Println("  端口已释放")

	fmt.Println("\n=== 全部通过 ===")
}

// portOpen 探端口：连得上才算数。
func portOpen(a string) bool {
	conn, err := net.DialTimeout("tcp", a, 300*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

// httpOK 端口通不算数，要能拿到 HTTP 响应。
func httpOK() bool {
	client := &http.Client{Timeout: 3 * time.Second}
	resp, err := client.Get("http://" + addr + "/api/run/list")
	if err != nil {
		fmt.Printf("  HTTP 失败: %v\n", err)
		return false
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, resp.Body)
	return resp.StatusCode == 200
}

// killAndWait 结束进程并等 Wait 收尸完成——不收尸的话句柄还挂着。
func killAndWait(cmd *exec.Cmd, done <-chan struct{}) {
	_ = cmd.Process.Kill()
	select {
	case <-done:
	case <-time.After(10 * time.Second):
	}
}

// exitCode 取子进程退出码（还没退出时给 -1）。
func exitCode(cmd *exec.Cmd) int {
	if cmd.ProcessState != nil {
		return cmd.ProcessState.ExitCode()
	}
	return -1
}

// repoRoot 向上找 go.mod，与 build 工具同一规则——脚本挪位置不指错根。
func repoRoot() string {
	dir, _ := os.Getwd()
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fatal("向上找不到 go.mod(从 %s)", dir)
		}
		dir = parent
	}
}

func fatal(format string, args ...any) {
	fmt.Printf("!!! "+format+"\n", args...)
	os.Exit(1)
}
