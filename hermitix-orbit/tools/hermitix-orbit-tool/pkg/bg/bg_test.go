package bg

import (
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// 后台执行的判据（S-211）：
// ① 起一条后台任务后**立刻**能接着干别的（不等它）
// ② `status` 能报出**真实退出码**——不是「进程没了就算成功」
// ③ 后台任务被杀后**不留孤儿**（pid 文件可查、可清）

// tempRoot 给测试用的临时根目录：**落在仓库的 target/ 下**（target/bg-test/），
// 不落系统临时目录。
//
// 为什么不用 t.TempDir()：它在系统临时目录（Windows 上是 C 盘），而本包的测试会
// 起**子进程**——子进程若再跑测试、测试又 t.TempDir()，就会在 C 盘堆出海量目录
// （实测一次跑出 14 万个）。放在 target/ 下则一次清理就干净，且 `mvn clean` 会带走。
func tempRoot(t *testing.T) string {
	t.Helper()
	root, err := filepath.Abs(filepath.Join("..", "..", "..", "..", "target", "bg-test", t.Name()))
	if err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(root, 0o755); err != nil {
		t.Fatal(err)
	}
	return root
}
// childProgram 编译「测试替身」小程序（cmd/bgtestchild），返回它的路径。
//
// 用**独立程序**而不是测试二进制当子进程：测试二进制会把参数当测试名过滤器，
// 又跑一遍匹配用例 → 指数级增殖（实测一次跑出 14 万个临时目录）。
func childProgram(t *testing.T) string {
	t.Helper()
	dir := tempRoot(t)
	out := filepath.Join(dir, "bgtestchild.exe")
	if os.PathSeparator == '/' {
		out = filepath.Join(dir, "bgtestchild")
	}
	// 模块根在 tools/hermitix-orbit-tool（go.mod 在那儿）；包路径用相对路径，
	// 免得依赖 GOPATH / GO111MODULE 的解析。
	cmd := exec.Command("go", "build", "-o", out, "./cmd/bgtestchild")
	cmd.Dir = moduleRoot(t)
	cmd.Env = append(os.Environ(), "GOCACHE="+filepath.Join(dir, "gocache"))
	if output, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("编译测试替身失败：%v\n%s", err, output)
	}
	return out
}

// moduleRoot 返回 Go 模块根（tools/hermitix-orbit-tool）——本测试在 pkg/bg 下，往上两级。
func moduleRoot(t *testing.T) string {
	t.Helper()
	root, err := filepath.Abs(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	return root
}

// start 起一条后台任务：子进程退出码 exitCode，睡 sleepSec 秒。
func start(t *testing.T, root, name, program string, exitCode int, sleepSec int) Status {
	t.Helper()
	st, err := StartProgram(root, name, program,
		[]string{itoa(exitCode), itoa(sleepSec)}, nil)
	if err != nil {
		t.Fatalf("起后台任务失败：%v", err)
	}
	return st
}

func itoa(n int) string {
	return strconv.Itoa(n)
}

// TestStartReportsRealExitCode 起一条任务，子进程退出码 3 → 状态应如实报 3。
func TestStartReportsRealExitCode(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	start(t, root, "t1", program, 3, 0)
	waitDone(t, root, "t1")

	got, err := Lookup(root, "t1")
	if err != nil {
		t.Fatal(err)
	}
	if !got.HasExit {
		t.Fatalf("应写出了退出码，实际没有（状态：%s）", got.State())
	}
	if got.ExitCode != 3 {
		t.Fatalf("退出码应是 3，实际 %d", got.ExitCode)
	}
	if got.Running {
		t.Fatal("已结束却报「还在跑」")
	}
	if !strings.Contains(got.State(), "失败") {
		t.Fatalf("状态描述该说失败，实际：%s", got.State())
	}
}

// TestSuccessfulTaskReportsZeroExit 退出码 0 → 报「已完成（退出码 0）」，且不算失败。
func TestSuccessfulTaskReportsZeroExit(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	start(t, root, "ok", program, 0, 0)
	waitDone(t, root, "ok")

	got, err := Lookup(root, "ok")
	if err != nil {
		t.Fatal(err)
	}
	if !got.HasExit || got.ExitCode != 0 {
		t.Fatalf("应报退出码 0，实际 hasExit=%v code=%d", got.HasExit, got.ExitCode)
	}
	if !strings.Contains(got.State(), "已完成") {
		t.Fatalf("状态描述该说已完成，实际：%s", got.State())
	}
}

// TestKilledTaskIsNotReportedAsSuccess **中途没了**（被强杀，没写退出码）不能被当成成功。
func TestKilledTaskIsNotReportedAsSuccess(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	st := start(t, root, "long", program, 0, 60)
	if !st.Running {
		t.Fatal("刚起就报「不在跑」")
	}
	// 等它真的起来
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		if cur, err := Lookup(root, "long"); err == nil && cur.Running {
			break
		}
		time.Sleep(100 * time.Millisecond)
	}

	if err := Kill(root, "long"); err != nil {
		t.Fatalf("停掉失败：%v", err)
	}

	// 状态文件被清了 → 再查应是「找不到」（而不是报成功）
	if _, err := Lookup(root, "long"); err == nil {
		t.Fatal("杀掉后应查不到这个任务（pid 文件已清）")
	}
}

// TestRestartClearsStaleStatus 残留清理：重起同名任务时，旧的 status 文件不能让它「一上来就报已完成」。
func TestRestartClearsStaleStatus(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	start(t, root, "same", program, 0, 0)
	waitDone(t, root, "same")

	// 再起一条同名但还在跑的
	start(t, root, "same", program, 0, 60)
	cur, err := Lookup(root, "same")
	if err != nil {
		t.Fatal(err)
	}
	if cur.HasExit {
		t.Fatal("重起后不该读到上一次的退出码（残留 status 没清）")
	}
	_ = Kill(root, "same")
}

// TestListShowsTasks List 能列出任务，且按启动时刻倒序。
func TestListShowsTasks(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	start(t, root, "one", program, 0, 0)
	waitDone(t, root, "one")

	list, err := List(root)
	if err != nil {
		t.Fatal(err)
	}
	if len(list) != 1 || list[0].Name != "one" {
		t.Fatalf("列出结果不对：%+v", list)
	}
}

// TestCleanKeepsRunningTasks Clean 只清已结束的，还在跑的留下。
func TestCleanKeepsRunningTasks(t *testing.T) {
	root := tempRoot(t)
	program := childProgram(t)
	start(t, root, "run", program, 0, 60)
	n, err := Clean(root)
	if err != nil {
		t.Fatal(err)
	}
	if n != 0 {
		t.Fatalf("还在跑的不该被清理，实际清了 %d 个", n)
	}
	_ = Kill(root, "run")
}

// TestSanitizeKeepsNameInsideDir 任务名要收拾成安全文件名（不许带路径分隔符——否则能写到目录外面去）。
func TestSanitizeKeepsNameInsideDir(t *testing.T) {
	for _, in := range []string{"../evil", "a/b", `a\b`, "a b", ""} {
		out := sanitize(in)
		if strings.ContainsAny(out, `/\`) {
			t.Fatalf("名字 %q 收拾后仍带路径分隔符：%q", in, out)
		}
		if out == "" {
			t.Fatalf("名字 %q 收拾后为空", in)
		}
	}
}

// waitDone 等一个任务结束（最多 20 秒）。
func waitDone(t *testing.T, root, name string) {
	t.Helper()
	deadline := time.Now().Add(20 * time.Second)
	for time.Now().Before(deadline) {
		if st, err := Lookup(root, name); err == nil && st.HasExit {
			return
		}
		time.Sleep(100 * time.Millisecond)
	}
	t.Fatalf("任务 %s 20 秒内没结束", name)
}
