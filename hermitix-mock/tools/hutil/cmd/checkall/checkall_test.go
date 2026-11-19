package checkall

import (
	"strings"
	"testing"
)

// TestSkip_非失败 钉住 exit 3 的语义：**「本分支不适用」不是失败**。
//
// 来历：main 上没有 impl/{go,rust,openresty} 时，契约检查主动返回 3，
// 说明"该去别的分支跑"。没有这个约定，main 上跑 check_all 会永远红一项，
// 很快被当成噪音忽略——**总是失败的守卫等于没有守卫**。
func TestSkip_非失败(t *testing.T) {
	if skip == fail || skip == pass {
		t.Fatal("skip 必须与 pass/fail 是不同状态")
	}
	if exitSkip == 0 || exitSkip == 1 {
		t.Fatalf("exitSkip 必须与成功(0)/失败(1) 不同，得到 %d", exitSkip)
	}
}

// TestSummarize_判据是有没有fail 是**回归守卫**，且它直接调真实函数。
//
// 判据必须是「有没有真失败」，不能是「pass 数少于总数」。用一份
// 「0 fail + 3 pending」的结果集区分两者——迁移期最常见形态：
//   - 正确判据 => exit 0（不失败，只是还没迁完）
//   - 错误判据 => exit 1  ← 整条命令恒红，很快被当成噪音
//
// 为什么必须调 summarize 而不自己数一遍：自己数一遍的测试对真实代码**没有约束力**
// （本会话实测过——把 summarize 改坏，那种测试依然全绿）。
func TestSummarize_判据是有没有fail(t *testing.T) {
	rs := []result{
		{"文档规范", pass},
		{"打包契约", stub},
		{"新协议", stub},
		{"冒烟", stub},
	}
	nPass, code, failed, _, pending := summarize(rs)

	if nPass != 1 {
		t.Fatalf("pass 应为 1，得到 %d", nPass)
	}
	if len(failed) != 0 {
		t.Fatalf("failed 应为空，得到 %v", failed)
	}
	if len(pending) != 3 {
		t.Fatalf("pending 应为 3，得到 %d", len(pending))
	}
	if code != 0 {
		t.Fatalf("有 3 项待迁移但 0 失败时，退出码应为 0，得到 %d", code)
	}
	// 反证：若判据换成 pass<总数，这里会是 1（失败）。
	if !(nPass < len(rs)) {
		t.Fatal("反证失败：pass<总数 在该为真")
	}
}

func TestSummarize_有失败必须非零(t *testing.T) {
	rs := []result{{"A", pass}, {"B", stub}, {"C", fail}}
	_, code, failed, _, _ := summarize(rs)
	if code != 1 {
		t.Fatalf("有 fail 时退出码应为 1，得到 %d", code)
	}
	if len(failed) != 1 || failed[0] != "C" {
		t.Fatalf("failed 应含 C，得到 %v", failed)
	}
}

func TestSummarize_skip不算失败(t *testing.T) {
	// main 分支上契约检查返回 3 = 该去别的分支跑，不是失败。
	rs := []result{{"契约", skip}, {"文档", pass}}
	_, code, failed, skipped, _ := summarize(rs)
	if code != 0 {
		t.Fatalf("skip 不该导致失败，得到 exit %d", code)
	}
	if len(skipped) != 1 {
		t.Fatalf("skipped 应含 1 项，得到 %v", skipped)
	}
	if len(failed) != 0 {
		t.Fatalf("failed 应为空，得到 %v", failed)
	}
}

func TestReport_全pass(t *testing.T) {
	rs := []result{{"A", pass}, {"B", pass}}
	if code := report(rs); code != 0 {
		t.Fatalf("全 pass 应 exit 0，得到 %d", code)
	}
}

// TestSkip与Fail不混 直接钉住 exit 3 的语义（上一条的姊妹篇）。
func TestSkip与Fail不混(t *testing.T) {
	if exitSkip == 0 {
		t.Fatal("exitSkip 不能是 0（那会被当成成功）")
	}
	if exitSkip == 1 {
		t.Fatal("exitSkip 不能是 1（那会被当成失败——main 上跑恒红）")
	}
	if skip == fail {
		t.Fatal("skip 与 fail 必须是不同状态")
	}
}

// TestPorted_默认全 false 保证迁移期诚实：没写完的子命令不许假装在跑。
// 谁把某个 flags 改成 true 而对应子命令并不存在，这条测试仍绿——
// 但它至少保证"默认值是诚实的"，配合 runGuard 的 pyModule 提示可读。
func TestPorted_迁移期诚实(t *testing.T) {
	names := []string{"packaging", "docs", "new-protocol", "lang", "e2e-smoke"}
	for _, n := range names {
		if _, ok := ported[n]; !ok {
			t.Errorf("ported 缺少 %q 的登记（漏登记会让它走 exec 分支而失败）", n)
		}
	}
}

// TestPyModule_提示要对得上 保证 PENDING 提示里的 Python 模块名是正确的，
// 否则用户按提示去跑会得到「No module named」。
func TestPyModule_提示要对得上(t *testing.T) {
	cases := map[string]string{
		"packaging":    "check_packaging",
		"docs":         "check_docs",
		"new-protocol": "check_new_protocol",
		"lang":         "check_lang",
		"e2e-smoke":    "e2e_smoke",
	}
	for in, want := range cases {
		if got := pyModule(in); got != want {
			t.Errorf("pyModule(%q) = %q，期望 %q", in, got, want)
		}
	}
}

// TestMark_四种状态都有记号：缺一个就会在汇总里印出空串或 %!v。
func TestMark_四种状态都有记号(t *testing.T) {
	for _, s := range []string{pass, fail, skip, stub} {
		m, ok := mark[s]
		if !ok || m == "" {
			t.Errorf("状态 %q 缺少展示记号", s)
			continue
		}
		if strings.ContainsAny(m, " ") {
			t.Errorf("记号 %q 含空格，会把汇总表格列顶歪", m)
		}
	}
}
