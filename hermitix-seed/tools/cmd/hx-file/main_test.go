package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 本项目禁 t.Run 子测试（buildutil/claudemd_test.go 的前提），全部用顶层函数。

func writeFileForTest(t *testing.T, path, content string) {
	t.Helper()
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
}

func readFileForTest(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}

/** replace：命中即替换并落盘。 */
func TestReplaceWritesWhenMatched(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "alpha beta gamma\nalpha again\n")

	if code := run([]string{"replace", file, "beta", "BETA"}); code != 0 {
		t.Fatalf("replace 应成功，退出码 %d", code)
	}
	got := readFileForTest(t, file)
	if strings.Count(got, "BETA") != 1 || strings.Contains(got, "beta") {
		t.Fatalf("替换结果不对：%q", got)
	}
}

/** replace：期望次数不符必须失败且**不落盘**——坑 4 的机械防呆。 */
func TestReplaceCountMismatchFailsWithoutWrite(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "x x x\n")

	if code := run([]string{"replace", file, "x", "y", "2"}); code != 2 {
		t.Fatalf("命中 3 处而期望 2 处应失败，退出码 %d", code)
	}
	if got := readFileForTest(t, file); got != "x x x\n" {
		t.Fatalf("失败时文件不得被改动，实际：%q", got)
	}
}

/** replace：一处都没命中也必须失败（静默成功是最坏结果）。 */
func TestReplaceNoMatchFails(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "hello\n")

	if code := run([]string{"replace", file, "ghost", "x"}); code != 2 {
		t.Fatalf("未命中应失败，退出码 %d", code)
	}
	if got := readFileForTest(t, file); got != "hello\n" {
		t.Fatalf("未命中时文件不得被改动，实际：%q", got)
	}
}

/** read：按行区间取（1 起闭区间），带行号。 */
func TestReadLineRange(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "one\ntwo\nthree\nfour\n")

	run([]string{"read", file, "2", "3"}) // 输出打到 stdout，人工可查；此处只验不炸
	if code := run([]string{"read", file, "9", "12"}); code != 2 {
		t.Fatalf("越界区间应失败，退出码 %d", code)
	}
}

/** find：未命中任何子串返回 2。 */
func TestFindNoMatchFails(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "hello\n")

	if code := run([]string{"find", file, "ghost", "phantom"}); code != 2 {
		t.Fatalf("未命中应失败，退出码 %d", code)
	}
	if code := run([]string{"find", file, "hello"}); code != 0 {
		t.Fatalf("命中应成功，退出码 %d", code)
	}
}

/** append：文件不存在则创建；再次追加续写。 */
func TestAppendCreatesAndExtends(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "log.txt")

	if code := run([]string{"append", file, "line1\n"}); code != 0 {
		t.Fatalf("追加应成功，退出码 %d", code)
	}
	if code := run([]string{"append", file, "line2\n"}); code != 0 {
		t.Fatalf("二次追加应成功，退出码 %d", code)
	}
	if got := readFileForTest(t, file); got != "line1\nline2\n" {
		t.Fatalf("追加结果不对：%q", got)
	}
}

/** delete：只删确切普通文件；目录与通配符拒绝；不存在报错。 */
func TestDeleteGuards(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileForTest(t, file, "x")
	sub := filepath.Join(dir, "sub")
	if err := os.Mkdir(sub, 0o755); err != nil {
		t.Fatal(err)
	}

	if code := run([]string{"delete", filepath.Join(dir, "a*.txt")}); code != 2 {
		t.Fatalf("通配符应被拒绝，退出码 %d", code)
	}
	if code := run([]string{"delete", sub}); code != 2 {
		t.Fatalf("目录应被拒绝，退出码 %d", code)
	}
	if code := run([]string{"delete", file}); code != 0 {
		t.Fatalf("删除普通文件应成功，退出码 %d", code)
	}
	if code := run([]string{"delete", file}); code != 2 {
		t.Fatalf("文件已删，再删应报不存在，退出码 %d", code)
	}
}

/** copy：目标不存在则创建父目录。 */
func TestCopyCreatesTargetDirs(t *testing.T) {
	dir := t.TempDir()
	src := filepath.Join(dir, "src.txt")
	dst := filepath.Join(dir, "nested", "dir", "dst.txt")
	writeFileForTest(t, src, "payload")

	if code := run([]string{"copy", src, dst}); code != 0 {
		t.Fatalf("复制应成功，退出码 %d", code)
	}
	if got := readFileForTest(t, dst); got != "payload" {
		t.Fatalf("复制结果不对：%q", got)
	}
}
