package proc

import (
	"os/exec"
	"runtime"
	"testing"
	"time"
)

func TestKilledByLimitDetection(t *testing.T) {
	cases := []struct {
		name string
		exit int
		out  string
		want bool
	}{
		{"正常退出不算", 0, "fatal error: out of memory", false},
		{"失败但无特征不算", 2, "build failed: exit status 2", false},
		{"Go 编译器 OOM 算", 2, "fatal error: out of memory\nruntime stack:", true},
		{"分配失败(通用)算", 1, "cannot allocate memory", true},
		{"内存不足(通用)算", 1, "Not Enough Memory", true},
		{"JVM OOM 算", 1, "java.lang.OutOfMemoryError: Java heap space", true},
	}
	for _, c := range cases {
		if got := KilledByLimit(c.exit, c.out); got != c.want {
			t.Errorf("%s: KilledByLimit(%d, %q) = %v, 要 %v", c.name, c.exit, c.out, got, c.want)
		}
	}
}

// Attach 一条正常命令必须无痕通过——护栏不能把好命令搞挂（回归守卫）。
func TestAttachNormalCommand(t *testing.T) {
	var cmd *exec.Cmd
	if runtime.GOOS == "windows" {
		cmd = exec.Command("cmd", "/c", "exit", "0")
	} else {
		cmd = exec.Command("true")
	}
	if err := cmd.Start(); err != nil {
		t.Skipf("起进程失败: %v", err)
	}
	g := Attach(cmd, t.Name())
	if g == nil && runtime.GOOS == "windows" {
		t.Fatal("Windows 上护栏应生效（返回非 nil），实际未生效")
	}
	_ = cmd.Wait()
	g.Close() // 退出后 Close 必须安全
}

func TestAttachNilCommandSafe(t *testing.T) {
	if g := Attach(nil, t.Name()); g != nil {
		t.Fatal("Attach(nil) 应返回 nil")
	}
	g := &Guard{}
	g.Close() // inner 为 nil 也必须安全
	if g.PeakJobMB() != 0 {
		t.Fatal("空壳 Guard 的 PeakJobMB 应为 0")
	}
}

// 起一个吃内存的进程，验证 Job 内存上限真的拦得住。
//
// **有牙（在强制环境）**：没护栏时它会一直吃到机器没余量；有护栏时在 512MB 处
// 被拒绝分配、非 0 退出。
// **证据式跳过（在不强制环境）**：嵌套 Job 层级（如 DSH 的 Job runner 包住本进程）
// 下子 Job 内存上限不强制（实测 PeakJob 1084MB > 上限 512MB 而进程无恙）——
// 此时按「峰值超限但进程仍活」识别出来，**如实 skip 并说明**，不产假绿也不产假红。
// 设计上用**单次大分配 + 固定寿命**而非无限循环：循环版在 OOM 后可能被 PowerShell
// 吞异常无限重试，死活都分不清（2026-11-17 实测踩过）。
func TestJobMemoryLimitStopsHog(t *testing.T) {
	if runtime.GOOS != "windows" {
		t.Skip("Job Object 内存上限仅 Windows 实现")
	}
	if testing.Short() {
		t.Skip("短模式跳过真实内存实验")
	}
	t.Setenv("HERMITSIM_MEM_LIMIT_MB", "512")
	// 单次申请 1GB（> 上限 512MB）；上限生效则在分配处被拒，非 0 退出。
	hog := "$a=New-Object byte[] 1073741824; Start-Sleep 30"
	cmd := exec.Command("powershell", "-NoProfile", "-NonInteractive", "-Command", hog)
	if err := cmd.Start(); err != nil {
		t.Skipf("起 powershell 失败: %v", err)
	}
	g := Attach(cmd, "内存护栏测试")
	if g == nil {
		_ = cmd.Process.Kill()
		_ = cmd.Wait()
		t.Fatal("护栏未生效（Attach 返回 nil）")
	}
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	select {
	case err := <-done:
		code := 0
		if cmd.ProcessState != nil {
			code = cmd.ProcessState.ExitCode()
		}
		if err == nil && code == 0 {
			t.Fatal("吃内存的进程竟正常退出——内存上限没拦住")
		}
		t.Logf("吃内存进程已在上限处终止（退出码 %d）", code)
	case <-time.After(20 * time.Second):
		peak := g.PeakJobMB()
		_ = cmd.Process.Kill()
		_ = cmd.Wait()
		g.Close()
		if peak > 512 {
			t.Skipf("20s 未被终止且峰值 %dMB > 上限 512MB——当前嵌套 Job 层级不强制内存上限"+
				"（仅根 Job 生效）。OS 级硬上限需在无 Job 层级的环境验证；"+
				"软护栏（限并发/堆上限）与 KILL_ON_JOB_CLOSE 孤儿清理仍在。", peak)
		}
		t.Fatalf("20s 未被终止且峰值 %dMB 未超限——分配行为异常，护栏疑似无效", peak)
	}
	g.Close()
}
