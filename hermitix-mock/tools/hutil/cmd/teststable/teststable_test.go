package teststable

import "testing"

// TestParseArgs_轮数 钉住缺省 3 与 -n 解析；非正/非数字回落缺省而非静默 0 轮
// （0 轮会让「验证稳定」变成什么都不做——比跑失败更坏）。
func TestParseArgs_轮数(t *testing.T) {
	for _, in := range [][]string{nil, {}, {"-n", "2"}, {"-n", "7"}} {
		n, _, _ := parseArgs(in)
		want := 3
		if len(in) == 2 {
			want = 2
			if in[1] == "7" {
				want = 7
			}
		}
		if n != want {
			t.Errorf("parseArgs(%v) 轮数 = %d，期望 %d", in, n, want)
		}
	}
	for _, bad := range [][]string{{"-n", "0"}, {"-n", "-3"}, {"n", "abc"}} {
		n, _, _ := parseArgs(bad)
		if n != 3 {
			t.Errorf("parseArgs(%v) 应回落 3，得到 %d", bad, n)
		}
	}
}

// TestParseArgs_类名透传 -t 必须传到 parseArgs 并原样带回——
// 2026-11-17 之前 -t 被完全忽略，「以为只跑一类」实际白跑全量 3 轮（236s 教训）。
func TestParseArgs_类名透传(t *testing.T) {
	_, got, _ := parseArgs([]string{"-t", "StrsTest"})
	if got != "StrsTest" {
		t.Errorf("-t 应原样带回，得到 %q", got)
	}
	_, got2, _ := parseArgs([]string{"-n", "1", "-t", "Kafka*Test"})
	if got2 != "Kafka*Test" {
		t.Errorf("-n -t 组合应带回类名，得到 %q", got2)
	}
	if _, none, _ := parseArgs(nil); none != "" {
		t.Errorf("缺省应无类名过滤，得到 %q", none)
	}
}

// TestParseArgs_未知参数告而不吞 未识别参数要进 unknown（Run 会告警）——
// 静默吞掉是上面那条教训的直接成因。
func TestParseArgs_未知参数告而不吞(t *testing.T) {
	n, tt, unk := parseArgs([]string{"-x", "-t", "T", "顺手多打的"})
	if n != 3 || tt != "T" {
		t.Errorf("有效参数不应被未知参数带偏，得到 (%d, %q)", n, tt)
	}
	if len(unk) != 2 {
		t.Errorf("未知参数应收 2 个（-x 与裸词），得到 %v", unk)
	}
}

func TestUsage(t *testing.T) {
	if Usage() == "" {
		t.Error("Usage 不应为空")
	}
}
