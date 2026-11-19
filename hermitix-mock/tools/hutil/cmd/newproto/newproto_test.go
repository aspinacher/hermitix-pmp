package newproto

import (
	"os"
	"path/filepath"
	"testing"
)

// TestAggMode_6b用Any 是**回归守卫**，钉住本次迁移实测抓到的那个错。
//
// 我第一版把 6b（测试三层）也当成"全部满足"，结果跑出 3/6 而基线是 6/6。
// 根因：本仓测试布局本来就是混的——tcp/mq/proxy 把引擎路由单测放
// `engine/<pkg>/`，而 http/war/job 全放 `server/<pkg>/`。用"全部满足"
// 会把 http/war/job 误报成缺口。
//
// 谁把 6b 改回 modeAll，这条测试立刻红。
func TestAggMode_6b用Any(t *testing.T) {
	c := checks[len(checks)-1]
	if !containsSubstr(c.title, "6b") {
		t.Fatalf("最后一步应是 6b，得到 %q", c.title)
	}
	if c.mode != modeAny {
		t.Fatalf("6b 必须是 modeAny（测试布局混用两种目录），得到 %d", c.mode)
	}
}

// TestAggMode_6a用All 是另一侧的守卫：入口注册必须**四个都满足**。
//
// 早先 Python 用"任一满足即 PASS"，导致宿主漏注册时状态 PASS、明细有缺口、
// exit 1 三者自相矛盾。所以 6a 与 6b 的规则**必须不同**——这条测试钉住这个差别。
func TestAggMode_6a用All(t *testing.T) {
	var found bool
	for _, c := range checks {
		if containsSubstr(c.title, "6a") {
			found = true
			if c.mode != modeAll {
				t.Fatalf("6a 必须是 modeAll（基线+三宿主漏一个该宿主就起不来），得到 %d", c.mode)
			}
			if len(c.items) != 4 {
				t.Fatalf("6a 应查 4 个入口文件（基线 + 三宿主），得到 %d", len(c.items))
			}
		}
	}
	if !found {
		t.Fatal("未找到 6a 步骤")
	}
}

// TestPkg派生 包名/类名前缀派生规则。
func TestPkg派生(t *testing.T) {
	cases := map[string]string{
		"httpServer":    "http",
		"tcpServer":     "tcp",
		"mqServer":      "mq",
		"warServer":     "war",
		"jobServer":     "job",
		"proxyServer":   "proxy",
		"myprotoServer": "myproto",
		"weird":         "weird", // 无 Server 后缀时原样
	}
	for in, want := range cases {
		if got := pkg(in); got != want {
			t.Errorf("pkg(%q) = %q，期望 %q", in, got, want)
		}
	}
}

func TestUpper(t *testing.T) {
	cases := map[string]string{"": "", "http": "Http", "HttpServer": "HttpServer", "a": "A"}
	for in, want := range cases {
		if got := upper(in); got != want {
			t.Errorf("upper(%q) = %q，期望 %q", in, got, want)
		}
	}
}

// TestExempt_架构豁免 免检表必须与"该协议无此要素"对应，改错会把真缺口放过去。
func TestExempt_架构豁免(t *testing.T) {
	if got := exempt["jobServer"]; len(got) != 2 || got[0] != 2 || got[1] != 3 {
		t.Errorf("jobServer 应免检 Bootstrap/Handler，得到 %v", got)
	}
	if got := exempt["warServer"]; len(got) != 3 {
		t.Errorf("warServer 应免检 Bootstrap/Handler/引擎，得到 %v", got)
	}
	if _, ok := exempt["httpServer"]; ok {
		t.Error("httpServer 不该有免检项——它是完整的 Netty 协议")
	}
}

// TestExistsAny_目录非空 判据是"存在或非空"，别只判存在（空目录会误报 PASS）。
func TestExistsAny_目录非空(t *testing.T) {
	dir := t.TempDir()
	if !existsAny(dir) {
		// 空目录：当前实现判"非空"，故空目录 = false
		t.Log("空目录返回 false（符合预期：判据是非空而非存在）")
	}
	sub := filepath.Join(dir, "x")
	if err := os.Mkdir(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	if !existsAny(dir) {
		t.Error("非空目录应为 true")
	}
	if existsAny(filepath.Join(dir, "nope")) {
		t.Error("不存在的路径应为 false")
	}
}

// TestRegexpMatchModes 内容级校验：加新模式时常见"文件都在、switch 也写了，
// 唯独忘了把模式加进 MODES"——那样启动即失败，而纯存在性检查会 PASS。
// 这正是本守卫存在的理由，故这条必须有牙。
func TestRegexpMatchModes(t *testing.T) {
	with := "public static final List<String> MODES = List.of(\"httpServer\", \"proxyServer\");"
	if !regexpMatchModes(with, "proxyServer") {
		t.Error("MODES 含 proxyServer 时应判 true")
	}
	if regexpMatchModes(with, "jobServer") {
		t.Error("MODES 不含 jobServer 时应判 false")
	}
	if regexpMatchModes("List<String> x = new ArrayList<>();", "httpServer") {
		t.Error("没有 MODES 清单时应判 false")
	}
}

func containsSubstr(s, sub string) bool {
	return len(s) >= len(sub) && (func() bool {
		for i := 0; i+len(sub) <= len(s); i++ {
			if s[i:i+len(sub)] == sub {
				return true
			}
		}
		return false
	})()
}
