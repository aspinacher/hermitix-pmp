package proc

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"hermitix/hutil/internal/paths"
)

// 闸的语义：持有期间别人必被拒；release 后立刻可再持有；重复 release 安全。
func TestGateExclusive(t *testing.T) {
	release1, err := AcquireGate("build test")
	if err != nil {
		t.Fatalf("首次持闸失败: %v", err)
	}
	_, err = AcquireGate("build package")
	if err == nil {
		release1()
		t.Fatal("持闸期间第二次持闸竟成功——闸没互斥")
	}
	if !strings.Contains(err.Error(), "已有重型命令在跑") {
		t.Fatalf("冲突报错要说清「已有重型命令在跑」, 实得: %v", err)
	}
	release1()
	release1() // 重复 release 必须安全

	release2, err := AcquireGate("dist")
	if err != nil {
		t.Fatalf("release 后再持闸失败: %v", err)
	}
	release2()
}

// 冲突报错要带「上次登记」，让使用者知道是谁占着。
func TestGateHolderRecorded(t *testing.T) {
	release, err := AcquireGate("e2e-smoke")
	if err != nil {
		t.Fatalf("持闸失败: %v", err)
	}
	defer release()
	b, err := os.ReadFile(filepath.Join(paths.TmpDir, "heavy-command.lock"))
	if err != nil {
		t.Fatalf("读闸文件失败: %v", err)
	}
	if !strings.Contains(string(b), "e2e-smoke") {
		t.Fatalf("闸文件要登记持锁者, 实得: %q", string(b))
	}
}
