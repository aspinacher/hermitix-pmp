package memguard

import (
	"strings"
	"testing"
)

func TestGuardWith(t *testing.T) {
	cases := []struct {
		name       string
		free, thr  uint64
		force      bool
		wantRefuse bool
	}{
		{"充裕放行", 8192, 4096, false, false},
		{"恰好等于阈值放行", 4096, 4096, false, false},
		{"不足拒绝", 4095, 4096, false, true},
		{"不足但 force 放行", 100, 4096, true, false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			err := GuardWith(c.free, c.thr, c.force)
			if c.wantRefuse {
				if err == nil {
					t.Fatalf("期望拒绝,却放行")
				}
				if !strings.Contains(err.Error(), "--force") {
					t.Errorf("拒绝信息应提示 --force:%v", err)
				}
				return
			}
			if err != nil {
				t.Fatalf("期望放行,却拒绝:%v", err)
			}
		})
	}
}

// 平台冒烟:能探测就应为正数;探测失败(不支持的平台)不算错。
func TestFreeMemSmoke(t *testing.T) {
	free, err := FreeMemMB()
	if err != nil {
		t.Skipf("本平台不支持内存探测:%v", err)
	}
	if free == 0 {
		t.Error("可用内存不应为 0")
	}
}
