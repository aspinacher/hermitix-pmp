package renameproject

import (
	"archive/zip"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// withSpec 在测试期间装一份确定的规范（不依赖 pom，避免测试随仓库改名而漂）。
func withSpec(t *testing.T, oldSlug, newName, newPkg string) Spec {
	t.Helper()
	prev := activeSpec
	activeSpec = specFrom(oldSlug, "", "1.0.0").With(newName, newPkg)
	t.Cleanup(func() { activeSpec = prev })
	return activeSpec
}

// captureStdout 在回调期间捕获 stdout（Run 的预演/报告都走 stdout）。
func captureStdout(t *testing.T, fn func()) string {
	t.Helper()
	old := os.Stdout
	r, w, _ := os.Pipe()
	os.Stdout = w
	fn()
	os.Stdout = old
	_ = w.Close()
	var buf strings.Builder
	_, _ = io.Copy(&buf, r)
	return buf.String()
}

// **默认不写盘**：这是本工具不可妥协的属性（误跑一次的代价是整个工作区被批量替换）。
func TestDefaultNoWrite(t *testing.T) {
	withSpec(t, "hermitsim", "hermitix-mock", "com.bb_docs.hermitix")
	dir := t.TempDir()
	target := filepath.Join(dir, "a.txt")
	if err := os.WriteFile(target, []byte("hermitsim"), 0o644); err != nil {
		t.Fatal(err)
	}
	changed, err := walk(dir, false /* write */)
	if err != nil {
		t.Fatal(err)
	}
	if len(changed) != 1 {
		t.Fatalf("应报告 1 个文件，实得 %d", len(changed))
	}
	if b, _ := os.ReadFile(target); string(b) != "hermitsim" {
		t.Fatalf("默认不该写盘，实际 = %q", b)
	}
	if _, err := walk(dir, true); err != nil {
		t.Fatal(err)
	}
	if b, _ := os.ReadFile(target); string(b) != "hermitix" {
		t.Fatalf("apply 后应已改名，实际 = %q", b)
	}
}

// **CLI 层也要死守默认不写盘**（只测 walk 对 CLI 的安全属性零约束力——
// 那是本工具最贵的退化形态，反向注入实测过）。
func TestRunDefaultNoWrite(t *testing.T) {
	dir := t.TempDir()
	target := filepath.Join(dir, "a.txt")
	if err := os.WriteFile(target, []byte("hermitsim"), 0o644); err != nil {
		t.Fatal(err)
	}
	prev := repoRoot
	repoRoot = dir
	t.Cleanup(func() { repoRoot = prev })

	var code int
	out := captureStdout(t, func() {
		code = Run([]string{"hermitix-mock", "--pkg", "com.bb_docs.hermitix"})
	})
	if code != 0 {
		t.Fatalf("预演应返回 0，实得 %d；输出: %s", code, out)
	}
	if b, _ := os.ReadFile(target); string(b) != "hermitsim" {
		t.Fatalf("预演竟写盘了，实际 = %q", b)
	}
	if !strings.Contains(out, "预演") {
		t.Fatalf("预演提示应可见，实际: %s", out)
	}
	// 派生要打出来给人核（干跑的最大价值）
	if !strings.Contains(out, "hermitix-mock") || !strings.Contains(out, "com.bb_docs.hermitix") {
		t.Fatalf("派生摘要应可见，实际: %s", out)
	}

	out = captureStdout(t, func() {
		code = Run([]string{"hermitix-mock", "--pkg=com.bb_docs.hermitix", "--apply"})
	})
	if code != 0 {
		t.Fatalf("apply 应返回 0，实得 %d；输出: %s", code, out)
	}
	if b, _ := os.ReadFile(target); string(b) != "hermitix" {
		t.Fatalf("apply 后应已改名，实际 = %q", b)
	}
}

// 参数错要返回 2（且不写盘）——--pkg=X 与 --pkg X 两种写法都要认。
func TestRunBadArgs(t *testing.T) {
	dir := t.TempDir()
	prev := repoRoot
	repoRoot = dir
	t.Cleanup(func() { repoRoot = prev })
	captureStdout(t, func() {
		if code := Run([]string{"--pkg"}); code != 2 {
			t.Fatalf("--pkg 缺值应返回 2，实得 %d", code)
		}
		if code := Run([]string{"a", "b"}); code != 2 {
			t.Fatalf("两个名字应返回 2，实得 %d", code)
		}
		if code := Run(nil); code != 2 {
			t.Fatalf("缺名字应返回 2，实得 %d", code)
		}
	})
}

// 非 UTF-8 内容必须跳过：猜编码会把二进制当文本改、或把 GBK 中文改乱。
// 非法字节要放在**不影响 token 连续性**的位置才测得到（曾因 token 被截断而恒绿）。
func TestNonUTF8Skipped(t *testing.T) {
	withSpec(t, "hermitsim", "hermitix-mock", "com.bb_docs.hermitix")
	dir := t.TempDir()
	bad := filepath.Join(dir, "b.txt")
	body := append([]byte("hermitsim is hereÿ"), 0xFE)
	if err := os.WriteFile(bad, body, 0o644); err != nil {
		t.Fatal(err)
	}
	changed, _ := walk(dir, true)
	for _, c := range changed {
		if strings.HasSuffix(c.rel, "b.txt") {
			t.Fatalf("非 UTF-8 文件不该被命中: %+v", c)
		}
	}
	if b, _ := os.ReadFile(bad); string(b) != string(body) {
		t.Fatalf("非 UTF-8 文件不该被改，实际 = %q", b)
	}
	// 反向对照：同样内容若是合法 UTF-8，就必须被改（证明上面不是空转）
	okFile := filepath.Join(dir, "c.txt")
	if err := os.WriteFile(okFile, []byte("hermitsim is here"), 0o644); err != nil {
		t.Fatal(err)
	}
	changed2, _ := walk(dir, true)
	found := false
	for _, c := range changed2 {
		if strings.HasSuffix(c.rel, "c.txt") {
			found = true
		}
	}
	if !found {
		t.Fatal("合法 UTF-8 的同内容文件应被命中——否则上一条断言是空转")
	}
}

// 二进制后缀一个字节都不读（白名单外的直接跳过）。
func TestBinarySkipped(t *testing.T) {
	withSpec(t, "hermitsim", "hermitix-mock", "com.bb_docs.hermitix")
	dir := t.TempDir()
	for _, name := range []string{"x.jar", "y.war", "z.class"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte("hermitsim"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if changed, _ := walk(dir, true); len(changed) != 0 {
		t.Fatalf("二进制不该被命中: %+v", changed)
	}
}

// zip 例外路径：只有 .zip 走 zip 分支，别把自己变成任何二进制都放行。
func TestZipBranchOnlyForZip(t *testing.T) {
	for _, ext := range []string{".jar", ".war", ".class", ".gz", ".png", ".jpg"} {
		if !skipSuffix[ext] {
			t.Fatalf("%s 应在 skipSuffix 里", ext)
		}
		if exts[ext] {
			t.Fatalf("%s 不该同时在 exts 白名单里", ext)
		}
	}
}

// zip 内 groovy 要被改（交易组引用了宿主类包名）、其余条目原样；改坏不留半成品。
func TestZipGroovyRewritten(t *testing.T) {
	withSpec(t, "hermitsim", "hermitix-mock", "com.bb_docs.hermitix")
	dir := t.TempDir()
	zpath := filepath.Join(dir, "grp.zip")
	zw, err := os.Create(zpath)
	if err != nil {
		t.Fatal(err)
	}
	w := zip.NewWriter(zw)
	gw, _ := w.Create("t1.groovy")
	_, _ = gw.Write([]byte("import com.bb_docs.hermitsim.server.Base;"))
	tw, _ := w.Create("readme.txt")
	_, _ = tw.Write([]byte("hello"))
	bw, _ := w.Create("data.bin")
	_, _ = bw.Write([]byte("hermitsim"))
	_ = w.Close()
	_ = zw.Close()

	if n, err := fixZip(zpath, false); err != nil || n == 0 {
		t.Fatalf("预演应命中 groovy 里的包名: n=%d err=%v", n, err)
	}
	if _, err := fixZip(zpath, true); err != nil {
		t.Fatal(err)
	}
	zr, err := zip.OpenReader(zpath)
	if err != nil {
		t.Fatal(err)
	}
	defer zr.Close()
	got := map[string]string{}
	for _, f := range zr.File {
		rc, _ := f.Open()
		buf := make([]byte, f.UncompressedSize64)
		_, _ = rc.Read(buf)
		_ = rc.Close()
		got[f.Name] = string(buf)
	}
	if !strings.Contains(got["t1.groovy"], "com.bb_docs.hermitix.mock.server.Base") {
		t.Fatalf("groovy 未被改: %q", got["t1.groovy"])
	}
	if got["data.bin"] != "hermitsim" {
		t.Fatalf("非 groovy 条目不该被改: %q", got["data.bin"])
	}
	if got["readme.txt"] != "hello" {
		t.Fatalf("readme 内容应保留: %q", got["readme.txt"])
	}
	if _, err := os.Stat(zpath + ".renametmp"); !os.IsNotExist(err) {
		t.Fatalf("临时文件残留: %v", err)
	}
}
