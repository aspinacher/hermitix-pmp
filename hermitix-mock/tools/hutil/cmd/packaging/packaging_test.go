package packaging

import (
	"archive/zip"
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// CRLF 常量：真实 jar 的 MANIFEST.MF 就是 CRLF 结尾。
// 用常量而非各处写字面量——既避免转义被工具改写，也让"这是刻意造的输入"可读。
const (
	cr           = "\r"
	manifestCRLF = "Manifest-Version: 1.0" + cr + "\n" +
		"Multi-Release: TRUE" + cr + "\n" +
		"Build-Jdk: 17" + cr + "\n"
)

// writeZip 造一个含 MANIFEST.MF 的 zip，返回路径。
func writeZip(t *testing.T, manifest string, entries []string) string {
	t.Helper()
	dir := t.TempDir()
	p := filepath.Join(dir, "fake.jar")
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	if manifest != "" {
		w, _ := zw.Create("META-INF/MANIFEST.MF")
		_, _ = w.Write([]byte(manifest))
	}
	for _, e := range entries {
		w, _ := zw.Create(e)
		_, _ = w.Write([]byte("x"))
	}
	if err := zw.Close(); err != nil {
		t.Fatalf("合 zip 失败: %v", err)
	}
	if err := os.WriteFile(p, buf.Bytes(), 0o644); err != nil {
		t.Fatalf("写 zip 失败: %v", err)
	}
	return p
}

// TestManifest解析 覆盖**结果**而非某一行代码。
//
// 这里有个 2026-11-11 的自我更正：我起初写这条测试想钉住"必须显式剥 CR"，
// 并以为 parseManifest 里有 TrimRight(CR)。**实测证伪**——把那行注掉后值仍干净，
// 因为 strings.TrimSpace 已顺带吃掉行尾 CR。
// => 若断言"某行代码存在"，它是恒真的（守卫自己骗自己）。
// 故改为断言**可观测的结果**：CRLF 输入下，键与值都不带 CR。
func TestManifest解析(t *testing.T) {
	jar := writeZip(t, manifestCRLF, nil)

	manifest, err := readManifest(jar)
	if err != nil {
		t.Fatalf("读 manifest 失败: %v", err)
	}
	entries := parseManifest(manifest)

	if got := entries["manifest-version"]; got != "1.0" {
		t.Fatalf("manifest-version 应为 1.0（不得残留 CR），得到 %q", got)
	}
	if got := strings.ToLower(entries["multi-release"]); got != "true" {
		t.Fatalf("multi-release 应解析为 true（不得残留 CR），得到 %q", got)
	}
	// 逐键确认没有 CR 残留——这是上面两条断言的真判据。
	for k, v := range entries {
		if strings.Contains(v, cr) {
			t.Errorf("键 %q 的值仍含 CR: %q", k, v)
		}
		if strings.Contains(k, cr) {
			t.Errorf("键名仍含 CR: %q", k)
		}
	}
}

// TestManifest解析_值里的冒号 钉住只按**第一个**冒号切——
// 值自身含冒号时（URL 尤其常见）不能被切散。
func TestManifest解析_值里的冒号(t *testing.T) {
	url := "http://127.0.0.1:19999/x?y=1:2"
	entries := parseManifest("Implementation-URL: " + url + "\n")
	if got := entries["implementation-url"]; got != url {
		t.Fatalf("值应按首个冒号切开且完整保留，得到 %q", got)
	}
}

// TestReadManifest_找不到时显式报错：静默返回空串会让"清单缺属性"变成误报。
func TestReadManifest_找不到时显式报错(t *testing.T) {
	jar := writeZip(t, "", nil) // 无 MANIFEST.MF
	if _, err := readManifest(jar); err == nil {
		t.Fatal("无 MANIFEST.MF 时应报错，不该静默返回空")
	}
}

// TestStaleStatic判定 jar 里有、src 里没有 = 残留。
func TestStaleStatic判定(t *testing.T) {
	// 造 src 目录：只有 a.css
	srcDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(srcDir, "a.css"), []byte("body{}"), 0o644); err != nil {
		t.Fatal(err)
	}

	jar := writeZip(t, "", []string{
		"static/a.css",     // 存在 -> 不算残留
		"static/gone.css",  // src 没有 -> 残留
		"static/sub/b.js",  // src 没有 -> 残留
		"static/emptydir/", // 目录 -> 跳过
		"other/x.txt",      // 非 static 前缀 -> 跳过
	})

	stale := staleStaticIn(jar, srcDir)
	if len(stale) != 2 {
		t.Fatalf("应判 2 个残留，得到 %d: %v", len(stale), stale)
	}
	want := map[string]bool{"static/gone.css": true, "static/sub/b.js": true}
	for _, s := range stale {
		if !want[s] {
			t.Errorf("多出的残留: %q", s)
		}
	}
}

func TestTruncate(t *testing.T) {
	if got := truncate([]string{"a", "b"}, 5); len(got) != 2 {
		t.Fatalf("短于上限不该截断，得到 %v", got)
	}
	got := truncate([]string{"a", "b", "c", "d"}, 2)
	if len(got) != 3 || got[2] != "…" {
		t.Fatalf("应截断并加省略号，得到 %v", got)
	}
}
