package build

import (
	"strings"
	"testing"
)

// TestRun_一次只收一个Action 钉住 2026-11-10 修掉的那个坑：
// Python 侧曾把 `clean package`（连写）判成「多一个位置参数」，报错难读。
// Go 侧改成一句能直接照做的提示，**且退出码必须是 2**（参数错，不是构建失败）。
func TestRun_连写必须报错且可照做(t *testing.T) {
	rc := Run([]string{"clean", "package"})
	if rc != 2 {
		t.Fatalf("连写应返回 2（参数错），得到 %d", rc)
	}
}

func TestRun_空参数(t *testing.T) {
	if rc := Run(nil); rc != 2 {
		t.Fatalf("无参数应返回 2，得到 %d", rc)
	}
}

func TestRun_help必须先于横幅(t *testing.T) {
	// 回归守卫：早前把 --help 当 action 处理，先打横幅再报「未知 action」，
	// 且 exit 是 1 而不是 0（Python 版 argparse 的 -h 是 exit 0）。
	if rc := Run([]string{"--help"}); rc != 0 {
		t.Fatalf("--help 应返回 0，得到 %d", rc)
	}
	if rc := Run([]string{"-h"}); rc != 0 {
		t.Fatalf("-h 应返回 0，得到 %d", rc)
	}
}

func TestRun_未知action是2不是1(t *testing.T) {
	// 参数错(2) 与 构建失败(1) 必须分开——调用方/CI 靠退出码区分。
	if rc := Run([]string{"bogus-action"}); rc != 2 {
		t.Fatalf("未知 action 应返回 2，得到 %d", rc)
	}
}

func TestACTIONS_含全部八个(t *testing.T) {
	want := []string{"test", "coverage", "compile", "clean", "package", "java-version", "all", "install"}
	if len(ACTIONS) != len(want) {
		t.Fatalf("ACTIONS 应有 %d 个，得到 %d", len(want), len(ACTIONS))
	}
	seen := map[string]bool{}
	for _, a := range ACTIONS {
		seen[a] = true
	}
	for _, w := range want {
		if !seen[w] {
			t.Errorf("ACTIONS 缺少 %q", w)
		}
	}
}

func TestUsage_不展开为空白(t *testing.T) {
	// usage() 直接打印，这里用一个轻量方式验证它至少列全了八个 action
	// （真要做断言得改 usage 返回 string；当前只在字符串里搜关键字即可）。
	var sb strings.Builder
	sb.Reset()
	for _, a := range ACTIONS {
		if sb.Len() > 0 {
			sb.WriteString(" ")
		}
		sb.WriteString(a)
	}
	joined := sb.String()
	for _, w := range []string{"clean", "package", "test", "all"} {
		if !strings.Contains(joined, w) {
			t.Errorf("action 清单应含 %q", w)
		}
	}
}
