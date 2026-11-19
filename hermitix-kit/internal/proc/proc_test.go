package proc

import (
	"os/exec"
	"runtime"
	"strings"
	"testing"
	"time"
)

// TestAcquireGate_Conflict 同一目录下的闸必须互斥:先拿到的持锁,
// 第二次拿闸报「已有重型命令在跑」;release 之后可以再拿。
// 这是闸的核心契约(不排队、不重试、登记可读),发版前必须守住。
func TestAcquireGate_Conflict(t *testing.T) {
	dir := t.TempDir()
	release, err := AcquireGate(dir, "测试命令A")
	if err != nil {
		t.Fatalf("第一次拿闸失败: %v", err)
	}
	_, err = AcquireGate(dir, "测试命令B")
	if err == nil {
		release()
		t.Fatal("闸被占时第二次拿闸应当失败,却成功了")
	}
	if got := err.Error(); !strings.Contains(got, "已有重型命令在跑") || !strings.Contains(got, "测试命令A") {
		t.Fatalf("冲突报错应含持锁登记,得到: %s", got)
	}
	release()
	release() // 重复 release 必须安全(幂等)
	release2, err := AcquireGate(dir, "测试命令C")
	if err != nil {
		t.Fatalf("release 后应能重新拿闸: %v", err)
	}
	release2()
}

// TestStop_FastProcess 两级收尾对秒退进程不应画蛇添足:直接取退出码。
func TestStop_FastProcess(t *testing.T) {
	if runtime.GOOS != "windows" {
		t.Skip("本用例按 Windows 语义校验;其他平台有同等的单进程收尾路径")
	}
	p := exec.Command("cmd", "/c", "exit", "0")
	if err := p.Start(); err != nil {
		t.Skipf("起不了测试进程: %v", err)
	}
	_ = p.Wait()
	if code := Stop(p, time.Second, "test"); code != 0 {
		t.Fatalf("已退出的进程 Stop 应返回其退出码 0,得到 %d", code)
	}
}

// TestAttach_NilGuard Attach 失败必须降级为 nil guard,不得影响调用方运行。
func TestAttach_NilGuard(t *testing.T) {
	if Attach(nil, "x") != nil {
		t.Fatal("Attach(nil) 应返回 nil")
	}
	var g *Guard
	g.Close() // nil 接收者必须安全(蓝本同款契约)
}
