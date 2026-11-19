package fileops

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func write(t *testing.T, dir, name, content string) string {
	t.Helper()
	p := filepath.Join(dir, name)
	if err := os.WriteFile(p, []byte(content), 0o644); err != nil {
		t.Fatalf("写测试文件失败:%v", err)
	}
	return p
}

func TestReadRange(t *testing.T) {
	dir := t.TempDir()
	p := write(t, dir, "a.txt", "l1\nl2\nl3\n")
	lines, err := ReadRange(p, 2, 3)
	if err != nil {
		t.Fatalf("ReadRange 失败:%v", err)
	}
	if len(lines) != 2 || lines[0].Num != 2 || lines[0].Text != "l2" || lines[1].Text != "l3" {
		t.Fatalf("结果不符:%+v", lines)
	}
	if _, err := ReadRange(p, 2, 9); err == nil {
		t.Fatal("越界区间应当报错")
	}
	if _, err := ReadRange(p, 3, 2); err == nil {
		t.Fatal("from>to 应当报错")
	}
}

func TestFind(t *testing.T) {
	dir := t.TempDir()
	p := write(t, dir, "b.txt", "alpha one\nbeta two\nalpha three\n")
	lines, err := Find(p, []string{"alpha", "zzz"})
	if err != nil {
		t.Fatalf("Find 失败:%v", err)
	}
	if len(lines) != 2 || lines[0].Num != 1 || lines[1].Num != 3 {
		t.Fatalf("命中不符:%+v", lines)
	}
	if _, err := Find(p, []string{"zzz"}); err == nil {
		t.Fatal("零命中应当报错")
	}
}

func TestReplaceVerify(t *testing.T) {
	dir := t.TempDir()
	p := write(t, dir, "c.txt", "aa bb aa\n")
	// 期望次数不符:必须报错且文件原样
	want := 1
	if _, err := Replace(p, "aa", "cc", &want); err == nil {
		t.Fatal("次数不符应当报错")
	}
	if b, _ := os.ReadFile(p); string(b) != "aa bb aa\n" {
		t.Fatalf("失败的替换不得落盘,实际:%q", b)
	}
	// 未命中:必须报错
	if _, err := Replace(p, "nope", "x", nil); err == nil {
		t.Fatal("未命中应当报错")
	}
	// 命中:计数正确
	n, err := Replace(p, "aa", "cc", nil)
	if err != nil || n != 2 {
		t.Fatalf("替换结果不符:n=%d err=%v", n, err)
	}
	if b, _ := os.ReadFile(p); string(b) != "cc bb cc\n" {
		t.Fatalf("替换后内容不符:%q", b)
	}
}

func TestAppendCreate(t *testing.T) {
	dir := t.TempDir()
	p := filepath.Join(dir, "new.log")
	if err := Append(p, "第一行\n"); err != nil {
		t.Fatalf("Append 失败:%v", err)
	}
	if err := Append(p, "第二行\n"); err != nil {
		t.Fatalf("Append 二次失败:%v", err)
	}
	b, _ := os.ReadFile(p)
	if string(b) != "第一行\n第二行\n" {
		t.Fatalf("追加结果不符:%q", b)
	}
}

func TestCopy(t *testing.T) {
	dir := t.TempDir()
	src := write(t, dir, "src.txt", "内容\n")
	dst := filepath.Join(dir, "nested", "dir", "dst.txt")
	if err := Copy(src, dst); err != nil {
		t.Fatalf("Copy 失败:%v", err)
	}
	b, err := os.ReadFile(dst)
	if err != nil || string(b) != "内容\n" {
		t.Fatalf("复制结果不符:%q err=%v", b, err)
	}
}

func TestDeleteGuards(t *testing.T) {
	dir := t.TempDir()
	if err := Delete(filepath.Join(dir, "*.txt")); err == nil {
		t.Fatal("通配符应当被拒绝")
	}
	sub := filepath.Join(dir, "sub")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := Delete(sub); err == nil {
		t.Fatal("目录应当被拒绝")
	}
	if err := Delete(filepath.Join(dir, "missing.txt")); err == nil {
		t.Fatal("不存在的文件应当报错")
	}
	p := write(t, dir, "gone.txt", "x")
	if err := Delete(p); err != nil {
		t.Fatalf("删普通文件失败:%v", err)
	}
	if _, err := os.Stat(p); !os.IsNotExist(err) {
		t.Fatal("文件应当已删除")
	}
}

// 蓝本坑 4 的回归钉:替换串里的反斜杠必须是字面量,不得被吃成转义。
func TestReplaceBackslashNotEaten(t *testing.T) {
	dir := t.TempDir()
	p := write(t, dir, "d.txt", "path = \"a:b\"\n")
	if _, err := Replace(p, "a:b", "C:\\x\\y", nil); err != nil {
		t.Fatalf("替换失败:%v", err)
	}
	b, _ := os.ReadFile(p)
	if !strings.Contains(string(b), "C:\\x\\y") {
		t.Fatalf("反斜杠被破坏:%q", b)
	}
}
