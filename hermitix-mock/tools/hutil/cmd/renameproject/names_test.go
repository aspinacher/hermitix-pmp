package renameproject

import (
	"strings"
	"testing"
)

// ---- 派生名（命名规范是唯一出处，改错一处全盘错） ----

// 全链路派生：从 pom 文本读到旧侧，再按「新名字 + 包」派生新侧。
// 这条守的是「下次改名只需要一条命令」的核心契约：只给名字和包，其余全对。
func TestFullChainDerivation(t *testing.T) {
	// 真实 pom 是多行缩进的——正则按行首锚点匹配（见 names.go 的 pomPatterns）
	pom := "<project>\n" +
		"  <groupId>com.bb_docs.hermitsim</groupId>\n" +
		"  <artifactId>hermitsim</artifactId>\n" +
		"  <version>1.0.0</version>\n" +
		"</project>\n"
	old := parsePom(pom, "fallback-slug", "9.9.9")
	if old.OldSlug != "hermitsim" || old.OldPkg != "com.bb_docs.hermitsim" || old.Version != "1.0.0" {
		t.Fatalf("旧侧解析错: %+v", old)
	}
	if old.OldSlug != "hermitsim" || old.OldPkg != "com.bb_docs.hermitsim" || old.Version != "1.0.0" {
		t.Fatalf("旧侧解析错: %+v", old)
	}

	s := old.With("hermitix-mock", "com.bb_docs.hermitix")
	want := map[string]string{
		"NewName":    "hermitix-mock",
		"NewPkg":     "com.bb_docs.hermitix",
		"NewSlug":    "hermitix",
		"NewCamel":   "Hermitix",
		"NewEnv":     "HERMITIX_",
		"NewDisplay": "Hermitix Mock",
	}
	got := map[string]string{
		"NewName":    s.NewName,
		"NewPkg":     s.NewPkg,
		"NewSlug":    s.NewSlug,
		"NewCamel":   s.NewCamel,
		"NewEnv":     s.NewEnv,
		"NewDisplay": s.NewDisplay,
	}
	for k, v := range want {
		if got[k] != v {
			t.Fatalf("%s = %q, want %q", k, got[k], v)
		}
	}
}

// 不给包名时按「去连字符」推（hermitix-mock -> com.bb_docs.hermitixmock）——
// 兜底默认；用户显式 --pkg 时不会走到。
func TestDefaultPkgDerivation(t *testing.T) {
	s := specFrom("hermitsim", "", "1.0.0").With("hermitix-mock", "")
	if s.NewPkg != "com.bb_docs.hermitixmock" {
		t.Fatalf("默认包名 = %q", s.NewPkg)
	}
	if s.NewSlug != "hermitixmock" || s.NewEnv != "HERMITIXMOCK_" {
		t.Fatalf("短形/环境变量应跟随默认包名: %q / %q", s.NewSlug, s.NewEnv)
	}
}

// pom 读不到时用兜底值（不让一次读失败挡住改名，派生仍要自洽）。
func TestPomFallback(t *testing.T) {
	s := parsePom("not a pom", "hermitsim", "1.0.0")
	if s.OldSlug != "hermitsim" || s.OldCamel != "Hermitsim" || s.OldEnv != "HERMITSIM_" {
		t.Fatalf("兜底旧侧不自洽: %+v", s)
	}
}

// ---- 规则与排序 ----

// 每条生成的规则都要能命中——改名工具最常见的腐烂是规则写错/漏一条，
// 那会让某个目录静默保留旧名，直到某天加载失败才暴露。
func TestEveryRuleHits(t *testing.T) {
	s := specFrom("hermitsim", "", "1.0.0").With("hermitix-mock", "com.bb_docs.hermitix")
	for _, r := range buildRules(s) {
		old, neu := r[0], r[1]
		got, n := applyRulesTo(s, "x"+old+"y")
		if n == 0 {
			t.Fatalf("规则 %q -> %q 从未命中（写错了？）", old, neu)
		}
		if strings.Contains(got, old) {
			t.Fatalf("规则 %q -> %q 未替换干净: %q", old, neu, got)
		}
		if !strings.Contains(got, neu) {
			t.Fatalf("规则 %q -> %q 结果不含新值: %q", old, neu, got)
		}
	}
}

// 长 token 优先是承重墙：类名/jar 名/artifactId 三条若被短形先吃，
// 会留下错位或丢掉 -mock。反向注入：把排序改成升序，本条必须红。
func TestRuleOrdering(t *testing.T) {
	s := specFrom("hermitsim", "", "1.0.0").With("hermitix-mock", "com.bb_docs.hermitix")
	cases := [][2]string{
		{"<artifactId>hermitsim</artifactId>", "<artifactId>hermitix-mock</artifactId>"},
		{"hermitsim-1.0.0.jar", "hermitix-mock-1.0.0.jar"},
		{"hermitsim-<版本>.jar", "hermitix-mock-<版本>.jar"},
		{"public class HermitsimApplication {}", "public class HermitixApplication {}"},
		{"SpringBootHermitsimApplication", "SpringBootHermitixApplication"},
		{"com.bb_docs.hermitsim.server.Base", "com.bb_docs.hermitix.mock.server.Base"},
		{"HERMITSIM_HTTP_PORT", "HERMITIX_HTTP_PORT"},
		{"hermitsim.httpServer.port", "hermitix.httpServer.port"},
		{"Hermitsim bank stub", "Hermitix bank stub"},
		{"impl/java/target/hermitsim", "impl/java/target/hermitix"},
	}
	for _, c := range cases {
		got, _ := applyRulesTo(s, c[0])
		if got != c[1] {
			t.Fatalf("替换错位:\n  in  %q\n  out %q\n  want %q", c[0], got, c[1])
		}
	}
}

// 空规范不产规则：strings.Count(text, 空串) 是 len+1，不防会把全文炸掉。
func TestEmptySpecIsInert(t *testing.T) {
	got, n := applyRulesTo(Spec{}, "any text hermitsim")
	if n != 0 || got != "any text hermitsim" {
		t.Fatalf("空规范应原样返回: %q (n=%d)", got, n)
	}
}

// ---- 文件/目录改名（内容之外的第二维） ----

// 名字里的类前缀优先于短形；目录与文件同规则。
func TestNameDerivation(t *testing.T) {
	s := specFrom("hermitsim", "", "1.0.0").With("hermitix-mock", "com.bb_docs.hermitix")
	cases := [][2]string{
		{"HermitsimApplication.java", "HermitixApplication.java"},
		{"SpringBootHermitsimApplication.java", "SpringBootHermitixApplication.java"},
		{"hermitsim", "hermitix"},
		{"hermitsim-verified-strengths.md", "hermitix-verified-strengths.md"},
		{"PlainName.java", "PlainName.java"},
	}
	for _, c := range cases {
		if got := nameOf(c[0], s); got != c[1] {
			t.Fatalf("nameOf(%q) = %q, want %q", c[0], got, c[1])
		}
	}
}

// 重命名记录文档特殊：名字里带的是旧项目全称（记录对象），
// 按短形规则会得到 项目重命名-hermitix.md、丢掉 -mock。
func TestRenameDocUsesFullName(t *testing.T) {
	s := specFrom("hermitsim", "", "1.0.0").With("hermitix-mock", "com.bb_docs.hermitix")
	if got := nameOf("项目重命名-hermitsim.md", s); got != "项目重命名-hermitix-mock.md" {
		t.Fatalf("记录文档改名 = %q", got)
	}
	// 排除项也必须认它（否则内容里的 旧->新 两列会被自我替换）
	if !isExcludedFile("docs/项目重命名-hermitsim.md") {
		t.Fatal("记录文档应被排除出内容替换")
	}
	if isExcludedFile("README.md") {
		t.Fatal("README 不该被排除")
	}
}
