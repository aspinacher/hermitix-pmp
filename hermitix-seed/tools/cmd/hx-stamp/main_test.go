package main

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

// TestStampOfDetectsStaleJar 是核心：jar 比源码旧时必须报 stale。
//
// 这正是本会话连踩三次的坑——调了不存在的工具链、拿旧 jar 验，
// 得出「修复没生效」的错误结论。这个工具就是要把该判断机械化。
func TestStampOfDetectsStaleJar(t *testing.T) {
	root := t.TempDir()
	src := filepath.Join(root, "src", "com", "x")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(src, "A.java"), []byte("class A {}"), 0o644); err != nil {
		t.Fatal(err)
	}
	jarDir := filepath.Join(root, "target")
	if err := os.MkdirAll(jarDir, 0o755); err != nil {
		t.Fatal(err)
	}
	jar := filepath.Join(jarDir, "app.jar")
	if err := os.WriteFile(jar, []byte("jar"), 0o644); err != nil {
		t.Fatal(err)
	}

	// 先让 jar 比源码新 → 不 stale
	old := time.Now().Add(-time.Hour)
	newer := time.Now()
	if err := os.Chtimes(filepath.Join(src, "A.java"), old, old); err != nil {
		t.Fatal(err)
	}
	if err := os.Chtimes(jar, newer, newer); err != nil {
		t.Fatal(err)
	}
	srcNewest, jarTime, err := stampOf(root)
	if err != nil {
		t.Fatal(err)
	}
	if jarTime.Before(srcNewest) {
		t.Error("jar 更新时不该判为 stale")
	}

	// 再把源码改新 → 必须 stale
	if err := os.Chtimes(filepath.Join(src, "A.java"), newer.Add(time.Minute), newer.Add(time.Minute)); err != nil {
		t.Fatal(err)
	}
	srcNewest, jarTime, err = stampOf(root)
	if err != nil {
		t.Fatal(err)
	}
	if !jarTime.Before(srcNewest) {
		t.Error("源码更新而 jar 旧时必须判为 stale")
	}
}

// TestStampOfSkipsBuildDirs：target/ 与 bin/ 里的文件不该拉高「源码时间」，
// 否则刚构建完就被自己判成 stale（自我否证）。
func TestStampOfSkipsBuildDirs(t *testing.T) {
	root := t.TempDir()
	src := filepath.Join(root, "src")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	javaFile := filepath.Join(src, "A.java")
	if err := os.WriteFile(javaFile, []byte("class A {}"), 0o644); err != nil {
		t.Fatal(err)
	}
	// target/ 下放一个**很新**的产物文件，但它不是源码
	junk := filepath.Join(root, "target", "classes", "A.class")
	if err := os.MkdirAll(filepath.Dir(junk), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(junk, []byte("class"), 0o644); err != nil {
		t.Fatal(err)
	}
	newer := time.Now()
	if err := os.Chtimes(javaFile, older(), older()); err != nil {
		t.Fatal(err)
	}
	if err := os.Chtimes(junk, newer, newer); err != nil {
		t.Fatal(err)
	}
	// stampOf 要求 target/*.jar 存在，否则直接报错（见其实现）
	if err := os.WriteFile(filepath.Join(root, "target", "app.jar"), []byte("jar"), 0o644); err != nil {
		t.Fatal(err)
	}

	srcNewest, _, err := stampOf(root)
	if err != nil {
		t.Fatal(err)
	}
	// 只比数量级：Chtimes 有微秒级抖动，.Equal 会让这个测试变成 flaky
	if srcNewest.After(older().Add(time.Minute)) {
		t.Errorf("target/ 下的产物拉高了源码时间：%v（期望接近 %v）", srcNewest, older())
	}
}

func older() time.Time { return time.Now().Add(-2 * time.Hour) }
