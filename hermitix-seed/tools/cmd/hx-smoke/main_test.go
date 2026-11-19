package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestLatestBatchPicksLexicalLast(t *testing.T) {
	dir := t.TempDir()
	for _, name := range []string{"20261110_030000_B1", "20261113_045500_B9", "20261112_120000_B5"} {
		if err := os.MkdirAll(filepath.Join(dir, name), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.WriteFile(filepath.Join(dir, "not-a-dir.txt"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	got := latestBatch(dir)
	want := filepath.Join(dir, "20261113_045500_B9")
	if got != want {
		t.Fatalf("latestBatch = %s, want %s", got, want)
	}
}

func TestLatestBatchOnMissingDir(t *testing.T) {
	if got := latestBatch(filepath.Join(t.TempDir(), "nope")); got != "" {
		t.Fatalf("缺失目录应返回空，得到 %s", got)
	}
}

func TestFirstCsvFindsNested(t *testing.T) {
	dir := t.TempDir()
	sub := filepath.Join(dir, "batch", "receipts")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(sub, "订单.csv")
	if err := os.WriteFile(target, []byte("a,b"), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := firstCsv(dir); got != target {
		t.Fatalf("firstCsv = %s, want %s", got, target)
	}
}

func TestSkipIfAndExpectText(t *testing.T) {
	if skipIf(false, "原因") != "" {
		t.Fatal("条件为假时不应跳过")
	}
	if skipIf(true, "原因") != "原因" {
		t.Fatal("条件为真时应给出原因")
	}
	if expectText(true) != "0" || expectText(false) != "非 0" {
		t.Fatal("期望文案不对")
	}
}