package smoke

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func mkOutput(t *testing.T) (root, batch, csv, fixed string) {
	root = t.TempDir()
	batch = filepath.Join(root, "20261118_120000_B1")
	os.MkdirAll(batch, 0o755)
	os.WriteFile(filepath.Join(batch, "manifest.json"), []byte("{}"), 0o644)
	csv = filepath.Join(root, "客户.csv")
	os.WriteFile(csv, []byte("a,b\n"), 0o644)
	fixed = filepath.Join(root, "定长.txt")
	os.WriteFile(fixed, []byte("xxx"), 0o644)
	return root, batch, csv, fixed
}

func TestResolveArgPlaceholders(t *testing.T) {
	outRoot, batch, csv, fixed := mkOutput(t)
	c := &ArgCtx{WS: "/ws", Script: filepath.Join("/ws", "scripts", "客户.groovy"), OutputDir: outRoot}

	if v, ok, _ := ResolveArg("{ws}", c); !ok || v != "/ws" {
		t.Fatalf("{ws} 不符:%q", v)
	}
	if v, ok, _ := ResolveArg("{script}", c); !ok || v != c.Script {
		t.Fatalf("{script} 不符:%q", v)
	}
	if v, ok, _ := ResolveArg("{ws}/draft.groovy", c); !ok || v != "/ws/draft.groovy" {
		t.Fatalf("{ws} 嵌入路径不符:%q", v)
	}
	if v, ok, _ := ResolveArg("{batch}", c); !ok || v != batch {
		t.Fatalf("{batch} 不符:%q", v)
	}
	if v, ok, _ := ResolveArg("{csv}", c); !ok || v != csv {
		t.Fatalf("{csv} 不符:%q", v)
	}
	if v, ok, _ := ResolveArg("{fixed}", c); !ok || v != fixed {
		t.Fatalf("{fixed} 不符:%q", v)
	}
}

func TestResolveArgMissingArtifacts(t *testing.T) {
	outRoot := t.TempDir() // 空产出根
	c := &ArgCtx{WS: "/ws", Script: "/ws/s.groovy", OutputDir: outRoot}
	for _, ph := range []string{"{batch}", "{csv}", "{fixed}"} {
		_, ok, reason := ResolveArg(ph, c)
		if ok || reason == "" {
			t.Fatalf("%s 解析不到应给出原因,得到 ok=%v reason=%q", ph, ok, reason)
		}
	}
}

func TestResolveArgsAllOrNothing(t *testing.T) {
	outRoot := t.TempDir()
	c := &ArgCtx{WS: "/ws", Script: "/ws/s.groovy", OutputDir: outRoot}
	args, ok, _ := resolveArgs([]string{"run", "{script}", "-w", "{ws}"}, c)
	if !ok || len(args) != 4 {
		t.Fatalf("可解析步骤不符:%v ok=%v", args, ok)
	}
	if _, ok, reason := resolveArgs([]string{"verify", "{batch}"}, c); ok || !strings.Contains(reason, "批次") {
		t.Fatalf("含不可解析占位符的步骤应整步跳过:%q", reason)
	}
}

func TestNewestBatchByManifest(t *testing.T) {
	outRoot := t.TempDir()
	older := filepath.Join(outRoot, "b_old")
	newer := filepath.Join(outRoot, "b_new")
	os.MkdirAll(older, 0o755)
	os.MkdirAll(newer, 0o755)
	os.WriteFile(filepath.Join(older, "manifest.json"), []byte("{}"), 0o644)
	time.Sleep(10 * time.Millisecond)
	os.WriteFile(filepath.Join(newer, "manifest.json"), []byte("{}"), 0o644)
	got, miss := newestBatch(outRoot)
	if miss != "" || got != newer {
		t.Fatalf("应取最新批次:%q miss=%q", got, miss)
	}
	// 没有 manifest 的目录不算批次
	os.Remove(filepath.Join(older, "manifest.json"))
	os.Remove(filepath.Join(newer, "manifest.json"))
	if _, miss := newestBatch(outRoot); miss == "" {
		t.Fatal("无 manifest 应报未产出")
	}
}
