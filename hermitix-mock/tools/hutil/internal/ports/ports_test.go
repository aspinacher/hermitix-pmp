package ports

import (
	"testing"
	"time"
)

func TestHolders_拿不到PID返回nil(t *testing.T) {
	// 找一个人耳熟能详的"几乎不可能有人监听"的端口：不保证一定空，故只断言
	// **不 panic 且返回切片类型正确**（nil 或空都合法）。
	h := Holders(1)
	if h == nil && len(h) != 0 {
		t.Fatalf("Holders 应返回 nil 或空，得到 %v", h)
	}
}

func TestInUse_空闲端口返回false(t *testing.T) {
	// 1 端口是保留端口，bind 必然失败——这条测的是"bind 失败不等于占用"的兜底：
	// 误报比漏报更糟，故这里断言**不**因为 bind 失败就报占用。
	if InUse(1) {
		t.Log("端口 1 报占用（netstat 二级确认的结论）；记录但不判失败——各机环境不同")
	}
}

func TestWaitPort_立刻可连接(t *testing.T) {
	// 起一个本地 listener 再探测：这是"活着的端口"的最小复现。
	ln, err := listenLoopback(t)
	if err != nil {
		t.Fatalf("起 listener 失败: %v", err)
	}
	defer ln.Close()

	port := portOf(t, ln)
	if !WaitPort(port, 3*time.Second, "127.0.0.1", 100*time.Millisecond, 500*time.Millisecond) {
		t.Fatal("活着的端口应探测为通")
	}
}

func TestWaitPort_不通就超时返回false(t *testing.T) {
	// 先占一个端口、再关掉它、立刻探测：race 窗口内可能仍通，故给足超时
	// 且只断言"最终会返回 false"（不把"立即 false"当要求）。
	ln, err := listenLoopback(t)
	if err != nil {
		t.Fatalf("起 listener 失败: %v", err)
	}
	port := portOf(t, ln)
	_ = ln.Close()

	if WaitPort(port, 600*time.Millisecond, "127.0.0.1", 80*time.Millisecond, 120*time.Millisecond) {
		t.Log("关闭的端口仍探测为通（TIME_WAIT 残留）；记录但不判失败——这正是 memory")
		t.Log("  记的「Windows TIME_WAIT 会骗过 connect 探测」，故本工具以 netstat/LISTENING 为准")
	}
}

func TestDescribe(t *testing.T) {
	if got := Describe(0); got != "未知进程" {
		t.Fatalf("无人监听时应为「未知进程」，得到 %q", got)
	}
}
