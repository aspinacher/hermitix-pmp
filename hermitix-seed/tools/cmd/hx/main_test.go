package main

import (
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
	"time"
)

// TestRewriteArgsInsertsCli：普通 CLI 子命令前必须补 cli——这是本命令存在的意义。
// 表驱动放在**一个**函数里：本项目禁 t.Run 子测试（见 buildutil/claudemd_test.go）。
func TestRewriteArgsInsertsCli(t *testing.T) {
	cases := [][2][]string{
		{[]string{"run", "x.groovy"}, []string{"cli", "run", "x.groovy"}},
		{[]string{"check", "x.groovy", "-w", "."}, []string{"cli", "check", "x.groovy", "-w", "."}},
		{[]string{"param", "get", "x.groovy", "客户", "年龄"}, []string{"cli", "param", "get", "x.groovy", "客户", "年龄"}},
	}
	for _, c := range cases {
		if got := rewriteArgs(c[0]); !reflect.DeepEqual(got, c[1]) {
			t.Errorf("rewriteArgs(%v) = %v，期望 %v", c[0], got, c[1])
		}
	}
}

// TestRewriteArgsPassesThrough：gui/serve 是 hx-run 的目标、显式 cli 不能叠两层、
// TestRewriteArgsPassesThrough：serve 是 hx-run 的目标、显式 cli 不能叠两层、
func TestRewriteArgsPassesThrough(t *testing.T) {
	cases := [][]string{
		{"serve", "-w", ".", "-p", "8080"},
		{"cli", "run", "x.groovy"},
		{"--classpath", "run", "x.groovy"},
	}
	for _, c := range cases {
		if got := rewriteArgs(c); !reflect.DeepEqual(got, c) {
			t.Errorf("rewriteArgs(%v) = %v，应原样透传", c, got)
		}
	}
}

// TestScaffoldDemoWorkspaceCreatesFiles：脚手架必须真能建出可跑的工作区，
// 且脚本内容含核心要素（dataset/ref）——demo 的价值就是让新手照着改。
func TestScaffoldDemoWorkspaceCreatesFiles(t *testing.T) {
	dir := t.TempDir()
	files, err := scaffoldDemo(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(files) != 2 {
		t.Fatalf("应创建 2 个文件，实际 %v", files)
	}
	yaml, err := os.ReadFile(filepath.Join(dir, "hermitix-seed.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(yaml), "encoding:") {
		t.Error("hermitix-seed.yaml 应声明 encoding（它是全局约定的入口）")
	}
	script, err := os.ReadFile(filepath.Join(dir, "scripts", "客户造数.groovy"))
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{`dataset("客户")`, `dataset("订单")`, `type: "ref"`, `sink: "csv"`} {
		if !strings.Contains(string(script), want) {
			t.Errorf("演示脚本缺关键要素 %q：\n%s", want, script)
		}
	}
}

// TestScaffoldDemoRefusesExistingWorkspace：目标目录已有工作区配置时必须拒绝。
// 静默覆盖用户文件比建不出来糟糕得多（同 CLAUDE.md 坑 12 的教训同族）。
func TestScaffoldDemoRefusesExistingWorkspace(t *testing.T) {
	dir := t.TempDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "hermitix-seed.yaml"), []byte("encoding: UTF-8\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := scaffoldDemo(dir); err == nil {
		t.Fatal("目录已有 hermitix-seed.yaml 时应报错，而不是覆盖")
	}
}

// TestNewestBatchDirPicksLatestWithManifest：以落盘清单为定位依据——
// 不解析 run 的人读输出（措辞会漂），且 run 返回 0 而无清单时必须返回空串
// 让调用方报错（CLAUDE.md 坑 1：退出码 0 ≠ 产物对）。
func TestNewestBatchDirPicksLatestWithManifest(t *testing.T) {
	root := t.TempDir()
	if got := newestBatchDir(filepath.Join(root, "output")); got != "" {
		t.Fatalf("空目录应返回空串，实际 %q", got)
	}

	old := time.Now().Add(-2 * time.Hour)
	newer := time.Now()
	for _, b := range []string{"b1", "b2"} {
		p := filepath.Join(root, "output", b, "manifest.json")
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("{}"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.Chtimes(filepath.Join(root, "output", "b1"), old, old); err != nil {
		t.Fatal(err)
	}
	if err := os.Chtimes(filepath.Join(root, "output", "b2"), newer, newer); err != nil {
		t.Fatal(err)
	}
	// b2 里再放个子目录文件：批次定位看 manifest.json 所在目录，不受子目录干扰
	deep := filepath.Join(root, "output", "b2", "sub", "data.csv")
	if err := os.MkdirAll(filepath.Dir(deep), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(deep, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}

	got := newestBatchDir(filepath.Join(root, "output"))
	if want := filepath.Join(root, "output", "b2"); got != want {
		t.Fatalf("应取最新的批次目录 %q，实际 %q", want, got)
	}
}
