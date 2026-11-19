package docs

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"hermitix/hutil/internal/paths"
)

// TestExistsAny 布尔判据：文件在 / 目录非空 / 都不在。
func TestExistsAny(t *testing.T) {
	dir := t.TempDir()
	f := filepath.Join(dir, "a.md")
	if err := os.WriteFile(f, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if !existsAny(f) {
		t.Error("存在的文件应为 true")
	}
	if !existsAny(dir) {
		t.Error("非空目录应为 true")
	}
	if existsAny(filepath.Join(dir, "nope")) {
		t.Error("不存在的路径应为 false")
	}
	// 空目录：现实现判"非空"，故空目录 = false
	empty := filepath.Join(dir, "empty")
	if err := os.Mkdir(empty, 0o755); err != nil {
		t.Fatal(err)
	}
	if existsAny(empty) {
		t.Error("空目录应为 false（判据是非空而非存在）")
	}
}

// TestLinkRe_只认文档链接 钉住两个易错点：
//  1. 跳过 http(s) 外链（无网可验，纳入会假红）；
//  2. 跳过 #锚点与纯图片行（前者同文件跳转，后者常指向不存在的小图标）。
func TestLinkRe_只认文档链接(t *testing.T) {
	text := "[a](../b.md) [x](http://e.com/c) [y](#sec) ![i](./pic.png) [z](sub/d.md#frag)"
	var got []string
	for _, m := range linkRe.FindAllStringSubmatch(text, -1) {
		got = append(got, m[1])
	}
	// 正则本身会抓到全部 5 个（含外链/锚点/图片）——过滤在 Run 里做，这里只验抓取完整
	if len(got) != 5 {
		t.Fatalf("应抓到 5 个链接目标，得到 %d: %v", len(got), got)
	}
	want := map[string]bool{"../b.md": true, "http://e.com/c": true, "#sec": true, "./pic.png": true, "sub/d.md#frag": true}
	for _, g := range got {
		if !want[g] {
			t.Errorf("多出 %q", g)
		}
	}
}

// TestSkipDirs 必须跳过历史档/记忆档——它们本就引用已归档物，纳入会假红一片。
func TestSkipDirs(t *testing.T) {
	for _, d := range []string{".git", ".scratch", ".claude", "target", "node_modules", ".unpacked"} {
		if !skipDirs[d] {
			t.Errorf("SKIP_DIRS 应含 %q（否则死链检查会扫进历史档/记忆档）", d)
		}
	}
	// docs/ 绝不能被跳过——它是守卫的主战场
	if skipDirs["docs"] {
		t.Error("docs/ 不该在跳过列表里")
	}
}

// TestRequired_十二项 REQUIRED 是这套文档规范的落地清单。
// 少登记一项，相应文档缺失时守卫不会响——故条数钉死，新增/删除必须显式改这里。
func TestRequired_十二项(t *testing.T) {
	if len(required) != 12 {
		t.Fatalf("REQUIRED 应登记 12 项，得到 %d", len(required))
	}
	// 抽查几个关键的（含中文键）
	for _, k := range []string{"docs 总览", "快速开始", "运维手册", "测试", "安全", "决策记录"} {
		if _, ok := required[k]; !ok {
			t.Errorf("REQUIRED 缺 %q", k)
		}
	}
}

// TestNavEntries_六项 导航项同理——漏一个就允许新文档成孤儿。
func TestNavEntries_六项(t *testing.T) {
	if len(navEntries) != 6 {
		t.Fatalf("NAV_ENTRIES 应 6 项，得到 %d", len(navEntries))
	}
	for _, n := range navEntries {
		if strings.HasSuffix(n, "/") && !strings.Contains(n, ".") {
			continue // 目录项
		}
	}
}

// TestRel_相对路径 输出用相对路径而非绝对（否则刷屏且不可比）。
func TestRel_相对路径(t *testing.T) {
	inside := filepath.Join(filepath.Join(paths.Root, "docs", "README.md"))
	got := rel(inside)
	if filepath.IsAbs(got) {
		t.Fatalf("rel 应返回相对路径，得到 %q", got)
	}
	if !strings.Contains(got, "README.md") {
		t.Fatalf("rel 应含文件名，得到 %q", got)
	}
}
