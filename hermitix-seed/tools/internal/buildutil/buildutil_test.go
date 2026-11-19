package buildutil

import (
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

// TestFindJdk25 断言定位逻辑，而不是断言「本机有 JDK 25」——后者依赖环境，
// 在 CI 或别人机器上会假失败。
//
// 做法是造一棵临时目录树，用 t.Setenv 把 HOME 指过去，让函数按既定规则找。
func TestFindJdk25(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	// Windows 上 UserHomeDir 认 HOME 吗？不一定，所以两个都设，
	// 让测试在两种平台上都生效。
	t.Setenv("USERPROFILE", home)

	jdkRoot := filepath.Join(home, ".jdks")

	// 空目录：找不到就该返回空串
	if got := FindJdk25(); got != "" {
		t.Fatalf("空目录应返回空串，实际 %q", got)
	}

	// 造一个非 25 的和一个 25 的
	other := filepath.Join(jdkRoot, "graalvm-ce-17.0.9", "bin")
	want := filepath.Join(jdkRoot, "graalvm-ce-25.0.2")
	for _, d := range []string{other, want} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	// 只有含 25 的那个有 bin/java，另一个故意不放
	if err := os.MkdirAll(filepath.Join(want, "bin"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(want, "bin", ExeName("java")), []byte("x"), 0o755); err != nil {
		t.Fatal(err)
	}

	if got := FindJdk25(); got != want {
		t.Errorf("应定位到 %q，实际 %q", want, got)
	}

	// 名字里没有 25 的一律不算——那是别的 JDK，拿它编译必失败
	notJdk := filepath.Join(jdkRoot, "zulu-21", "bin")
	if err := os.MkdirAll(notJdk, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(notJdk, ExeName("java")), []byte("x"), 0o755); err != nil {
		t.Fatal(err)
	}
	if got := FindJdk25(); got != want {
		t.Errorf("名字不含 25 的候选不应被选中，实际 %q", got)
	}
}

// TestFindMvn 同样用临时目录验证 Glob 规则。
func TestFindMvn(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("USERPROFILE", home)

	if got := FindMvn(); got != "" {
		t.Fatalf("空目录应返回空串，实际 %q", got)
	}

	// 包装器的目录层级是 <name>/<hash>/bin/mvn[.cmd]，且版本会变，
	// 所以这里刻意造两层而不是固定一层，验证 Glob 覆盖得到
	base := filepath.Join(home, ".m2", "wrapper", "dists")
	deep := filepath.Join(base, "apache-maven-3.10.0-bin", "somehash", "bin")
	if err := os.MkdirAll(deep, 0o755); err != nil {
		t.Fatal(err)
	}
	name := "mvn"
	if runtime.GOOS == "windows" {
		name = "mvn.cmd"
	}
	if err := os.WriteFile(filepath.Join(deep, name), []byte("x"), 0o755); err != nil {
		t.Fatal(err)
	}
	got := FindMvn()
	if got == "" {
		t.Fatal("应找到 Maven 启动脚本")
	}
	if !strings.HasSuffix(got, name) {
		t.Errorf("找到的应是 %s，实际 %q", name, got)
	}
}

// TestExeNameWindows 锁定 Windows 补 .exe 的行为。
func TestExeNameSuffix(t *testing.T) {
	got := ExeName("java")
	if runtime.GOOS == "windows" {
		if got != "java.exe" {
			t.Errorf("Windows 上应补 .exe，实际 %q", got)
		}
		return
	}
	if got != "java" {
		t.Errorf("非 Windows 上不该补后缀，实际 %q", got)
	}
}

// TestChildEnv 确保 JAVA_HOME 被设置、JDK bin 前置，且不重复。
func TestChildEnv(t *testing.T) {
	t.Setenv("PATH", "/usr/bin")
	t.Setenv("JAVA_HOME", "/wrong/jdk")

	env := ChildEnv("/right/jdk")

	seen := map[string]string{}
	for _, kv := range env {
		if i := strings.IndexByte(kv, '='); i >= 0 {
			seen[kv[:i]] = kv[i+1:]
		}
	}
	if got := seen["JAVA_HOME"]; got != "/right/jdk" {
		t.Errorf("JAVA_HOME 应被覆盖为传入值，实际 %q", got)
	}
	p := seen["PATH"]
	prefix := filepath.Join("/right/jdk", "bin") + string(os.PathListSeparator)
	if !strings.HasPrefix(p, prefix) {
		t.Errorf("JDK bin 应前置到 PATH，实际 %q", p)
	}
	if !strings.Contains(p, "/usr/bin") {
		t.Errorf("不应丢弃原有 PATH 内容，实际 %q", p)
	}
	// JAVA_HOME 与 PATH 只能出现一次，否则后出现的会覆盖前一个
	n := 0
	for _, kv := range env {
		if strings.HasPrefix(kv, "JAVA_HOME=") {
			n++
		}
	}
	if n != 1 {
		t.Errorf("JAVA_HOME 出现 %d 次，应为 1", n)
	}
}

// TestDieExitCode 断言 Die 以 2 退出（调用方靠它区分「环境问题」与「程序错误」）。
func TestDieExitCode(t *testing.T) {
	if os.Getenv("HG_CHILD_DIE") == "1" {
		Die("模拟失败")
		return
	}
	cmd := os.Args[0]
	c := exec.Command(cmd, "-test.run=TestDieExitCode")
	c.Env = append(os.Environ(), "HG_CHILD_DIE=1")
	err := c.Run()
	if err == nil {
		t.Fatal("Die 应非零退出")
	}
	ee, ok := err.(*exec.ExitError)
	if !ok {
		t.Fatalf("应是 ExitError，实际 %T", err)
	}
	if ee.ExitCode() != 2 {
		t.Errorf("Die 退出码应为 2，实际 %d", ee.ExitCode())
	}
}

// TestRepoRootFrom 锁定「从起点向上找 pom.xml」的规则。
//
// 这条踩过两个坑，都写进测试免得再犯：
//  1. 判据写成「go.mod 与 pom.xml 同级」——go.mod 在 tools/ 而不在仓库根，
//     于是永远不成立，函数恒返回空；
//  2. 靠可执行文件位置推导——go install 后二进制可能装到任意处，
//     实测搬去 /tmp 就在错误目录执行了 Maven。
func TestRepoRootFrom(t *testing.T) {
	root := t.TempDir()
	if err := os.WriteFile(filepath.Join(root, "pom.xml"), []byte("<project/>"), 0o644); err != nil {
		t.Fatal(err)
	}
	// 深层子目录：tools/cmd/hx-mvn 这种
	deep := filepath.Join(root, "tools", "cmd", "hx-mvn")
	if err := os.MkdirAll(deep, 0o755); err != nil {
		t.Fatal(err)
	}
	// 子目录里放个 go.mod：它不该充当「仓库根」的标志
	if err := os.WriteFile(filepath.Join(root, "tools", "go.mod"),
		[]byte("module x"), 0o644); err != nil {
		t.Fatal(err)
	}

	if got := RepoRootFrom(deep); got != root {
		t.Errorf("从深层子目录应找到仓库根 %q，实际 %q", root, got)
	}
	if got := RepoRootFrom(root); got != root {
		t.Errorf("从根目录应找到自身，实际 %q", got)
	}

	// 没有 pom.xml 的地方：返回空串，让调用方报错而不是静默用 CWD
	elsewhere := t.TempDir()
	if got := RepoRootFrom(elsewhere); got != "" {
		t.Errorf("无 pom.xml 应返回空串，实际 %q", got)
	}
}

// TestRepoRootFromCwd 从真实 CWD 出发，断言不 panic 且返回值自洽。
//
// 不断言具体路径——那取决于测试从哪运行（go test 的 CWD 是包目录），
// 断言「要么是空串、要么那个目录里真有 pom.xml」就够。
func TestRepoRootFromCwd(t *testing.T) {
	got := RepoRootFromCwd()
	if got == "" {
		return
	}
	if _, err := os.Stat(filepath.Join(got, "pom.xml")); err != nil {
		t.Errorf("返回的 %q 里没有 pom.xml", got)
	}
}
