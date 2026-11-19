package tmpclean

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

// useTempDir 把清理目标指到临时目录，**测完还原**。
//
// 没有这一层，Run() 会动到真实 .tmp/：既危险（一个 bug 就删掉真实证据），
// 也不 hermetic（断言临时目录里的文件永远不可能成立——第一版测试正是如此，
// 实测 TestDryRun_不删 直接红）。
func useTempDir(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	old := tmpDir
	tmpDir = dir
	t.Cleanup(func() { tmpDir = old })
	return dir
}

// TestDays_至少为1 是**安全守卫**：删「今天」没有意义，且会把刚要读的证据删掉。
// `.tmp/` 的约定是「落盘供读」——刚落地的正是要读的那批。
func TestDays_至少为1(t *testing.T) {
	useTempDir(t)
	for _, in := range [][]string{{"--days", "0"}, {"--days", "-1"}, {"--days=0"}} {
		if rc := Run(in); rc != 2 {
			t.Errorf("Run(%v) 应返回 2（拒绝非正天数），得到 %d", in, rc)
		}
	}
}

// TestDays_非整数 参数解析层也要挡：否则 "--days abc" 会被当默认值 7 静默放过。
func TestDays_非整数(t *testing.T) {
	useTempDir(t)
	for _, in := range [][]string{{"--days", "abc"}, {"--days=1.5"}, {"--days", ""}} {
		if rc := Run(in); rc != 2 {
			t.Errorf("Run(%v) 应返回 2（拒绝非整数天数），得到 %d", in, rc)
		}
	}
}

// TestUnknownArg 未知参数必须报错，不静默忽略（静默忽略会让"以为传了 --apply"出事）。
func TestUnknownArg(t *testing.T) {
	useTempDir(t)
	if rc := Run([]string{"--bogus"}); rc != 2 {
		t.Fatalf("未知参数应返回 2，得到 %d", rc)
	}
}

// TestHuman 与 Python 版同口径：B 不带小数点，K/M/G 一位小数。
func TestHuman(t *testing.T) {
	cases := map[int]string{
		0:          "0B",
		512:        "512B",
		1024:       "1.0K",
		1048576:    "1.0M",
		1073741824: "1.0G",
		1536:       "1.5K",
		10485760:   "10.0M",
	}
	for in, want := range cases {
		if got := human(in); got != want {
			t.Errorf("human(%d) = %q，期望 %q", in, got, want)
		}
	}
}

// TestSizeOf 文件取自身大小；目录递归求和；坏路径取 0（别让一个坏路径毁掉整轮）。
func TestSizeOf(t *testing.T) {
	dir := t.TempDir()
	a := filepath.Join(dir, "a.log")
	if err := os.WriteFile(a, []byte("12345"), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := sizeOf(a); got != 5 {
		t.Errorf("sizeOf(文件) 应为 5，得到 %d", got)
	}

	sub := filepath.Join(dir, "sub")
	if err := os.Mkdir(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(sub, "b.log"), []byte("1234567890"), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := sizeOf(dir); got != 15 {
		t.Errorf("sizeOf(目录) 应递归求和为 15，得到 %d", got)
	}

	if got := sizeOf(filepath.Join(dir, "nope")); got != 0 {
		t.Errorf("sizeOf(不存在) 应为 0，得到 %d", got)
	}
}

// TestAgeDays mtime 决定年龄：把 mtime 推到 N 天前，ageDays 应反映出来。
// 这是删/不删的唯一判据，故必须直接验。
func TestAgeDays(t *testing.T) {
	dir := t.TempDir()
	f := filepath.Join(dir, "x.log")
	if err := os.WriteFile(f, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	// 推到 10 天前
	then := time.Now().Add(-10 * 24 * time.Hour)
	if err := os.Chtimes(f, then, then); err != nil {
		t.Fatal(err)
	}
	d := ageDays(f)
	if d < 9.9 || d > 10.1 {
		t.Fatalf("10 天前的文件 ageDays 应约 10，得到 %.2f", d)
	}
}

// TestDryRun_不删 是本工具最重要的安全属性：默认与显式预演都不得删文件。
// 谁把默认改成"直接删"，这条立刻红。
func TestDryRun_不删(t *testing.T) {
	dir := useTempDir(t)
	f := filepath.Join(dir, "keep.log")
	if err := os.WriteFile(f, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	then := time.Now().Add(-30 * 24 * time.Hour)
	if err := os.Chtimes(f, then, then); err != nil {
		t.Fatal(err)
	}

	// 默认（无 --apply）：预演
	if rc := Run(nil); rc != 0 {
		t.Fatalf("预演应返回 0，得到 %d", rc)
	}
	if _, err := os.Stat(f); err != nil {
		t.Fatal("预演后文件竟被删了——默认必须是预演，不是删除")
	}

	// 显式 --apply：真删
	if rc := Run([]string{"--apply", "--days", "7"}); rc != 0 {
		t.Fatalf("--apply 应返回 0，得到 %d", rc)
	}
	if _, err := os.Stat(f); err == nil {
		t.Fatal("--apply 后文件竟然还在")
	}
}

// TestList_不删 --list 是只读视图。
func TestList_不删(t *testing.T) {
	dir := useTempDir(t)
	f := filepath.Join(dir, "keep.log")
	if err := os.WriteFile(f, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if rc := Run([]string{"--list"}); rc != 0 {
		t.Fatalf("--list 应返回 0，得到 %d", rc)
	}
	if _, err := os.Stat(f); err != nil {
		t.Fatal("--list 是只读，不该删文件")
	}
}
