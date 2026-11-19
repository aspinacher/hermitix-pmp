package restartcheck

import (
	"io"
	"net"
	"os"
	"strings"
	"syscall"
	"testing"
)

// TestErrKind 传输层错误的归类必须稳定——判据一看 `transport:` 前缀就知道
// 是"没有明确错误码"那一类。归错类会让判据二（失败均有明确错误码）失真。
func TestErrKind(t *testing.T) {
	cases := []struct {
		name string
		err  error
		want string
	}{
		{"拒连", &net.OpError{Op: "dial", Net: "tcp",
			Err: &os.SyscallError{Syscall: "connect", Err: syscall.ECONNREFUSED}}, "refused"},
		{"连接重置", &net.OpError{Op: "read", Net: "tcp",
			Err: &os.SyscallError{Syscall: "recv", Err: syscall.ECONNRESET}}, "reset"},
		{"超时(底层)", &net.OpError{Op: "dial", Net: "tcp",
			Err: &os.SyscallError{Syscall: "connect", Err: syscall.ETIMEDOUT}}, "timeout"},
		{"EOF", io.EOF, "eof"},
		{"意外EOF", io.ErrUnexpectedEOF, "eof"},
		{"nil", nil, "nil"},
	}
	for _, c := range cases {
		if got := errKind(c.err); got != c.want {
			t.Errorf("%s: errKind = %q，期望 %q", c.name, got, c.want)
		}
	}
}

// TestErrKind_未知errno不得误判 是**真有牙**的一条：自定义 errno（不属于任何已知常量）
// 必须落到 errno<N> 而**不是**被兜底的 "other" 蒙对。
//
// 为什么这条能区分结构化与子串：自定义 errno 的文本是 "unknown error 12345"，
// 子串兜底只会给 "other"。⇒ 谁把 errno 判断去掉，这条立刻红
// （与上面那批"两种实现都能过"的用例不同）。
func TestErrKind_未知errno不得误判(t *testing.T) {
	unknown := syscall.Errno(12345)
	err := &net.OpError{Op: "dial", Net: "tcp",
		Err: &os.SyscallError{Syscall: "connect", Err: unknown}}
	got := errKind(err)
	if got != "errno12345" {
		t.Fatalf("未知 errno 应归类为 errno12345（结构化判定），得到 %q", got)
	}
	if strings.Contains(err.Error(), "refused") && got == "refused" {
		t.Fatal("不该被子串兜底蒙对")
	}
}

// Test判据一_无悬挂 判据一的真判据：transport:* 出现即算悬挂/连接异常。
func Test判据一_无悬挂(t *testing.T) {
	clean := []outcome{{ok: true, kind: "ok:V1", detail: "", ms: 1}, {ok: false, kind: "http503/busy"}}
	if n := countTransport(clean); n != 0 {
		t.Fatalf("无 transport 项时不应判悬挂，得到 %d", n)
	}

	dirty := []outcome{{ok: true, kind: "ok:V1", detail: "", ms: 1}, {ok: false, kind: "transport:timeout"}}
	if n := countTransport(dirty); n != 1 {
		t.Fatalf("有 1 项 transport 应判 1 处悬挂，得到 %d", n)
	}
}

// Test判据二_明确错误码 判据二：失败项必须以 http 开头才是"有明确错误码"。
// transport:* 与空响应都算"没有明确错误码"——这正是本工具存在的理由。
func Test判据二_明确错误码(t *testing.T) {
	good := []outcome{
		{ok: true, kind: "ok:V1", detail: "", ms: 1},
		{ok: false, kind: "http503/busy"},
		{ok: false, kind: "http500/load-error"},
	}
	if n := countVague(good); n != 0 {
		t.Fatalf("http* 失败应算「有明确错误码」，得到 %d 处不明确", n)
	}

	bad := []outcome{
		{ok: false, kind: "transport:reset"},
		{ok: false, kind: "http400"},
	}
	if n := countVague(bad); n != 1 {
		t.Fatalf("transport 项应算「无明确错误码」，得到 %d 处", n)
	}
}

// Test判据三_成功率 允许替换**瞬间**至多 2 次失败，其余必须成功。
func Test判据三_成功率(t *testing.T) {
	if !successOK(10, 12) {
		t.Error("10/12 应通过（12 减 2）")
	}
	if !successOK(12, 12) {
		t.Error("12/12 应通过")
	}
	if successOK(9, 12) {
		t.Error("9/12 不该通过（超过 2 次失败）")
	}
}

func countTransport(list []outcome) int {
	n := 0
	for _, r := range list {
		if strings.HasPrefix(r.kind, "transport:") {
			n++
		}
	}
	return n
}

func countVague(list []outcome) int {
	n := 0
	for _, r := range list {
		if !r.ok && !strings.HasPrefix(r.kind, "http") {
			n++
		}
	}
	return n
}

func successOK(okc, total int) bool { return okc >= total-2 }

// TestJava源码两版本 两个版本必须**返回值不同**，否则"替换后自愈"证不出来。
func TestJava源码两版本(t *testing.T) {
	if strings.Contains(javaV1, "V2-REPLACED") {
		t.Error("V1 源码里不该含 V2 的返回值")
	}
	if !strings.Contains(javaV2, "V2-REPLACED") {
		t.Error("V2 源码应含 V2-REPLACED")
	}
	if javaV1 == javaV2 {
		t.Fatal("两个版本源码必须不同")
	}
	// 都应是 package rt + class Tools（调用路径 /rt.Tools/who 依赖它）
	for i, src := range []string{javaV1, javaV2} {
		if !strings.Contains(src, "package rt;") || !strings.Contains(src, "class Tools") {
			t.Errorf("版本 %d 的源码结构不对（调用路径会是 /rt.Tools/who）", i+1)
		}
		if !strings.Contains(src, `public String who()`) {
			t.Errorf("版本 %d 缺 who() 方法（调用路径末尾是 /who）", i+1)
		}
	}
}

// TestJavaArgs_顺序 **-D 必须在 -jar 之前**。
//
// 这是迁移中实测栽过的一个**静默失败**：把 -D 写进 cmd.Env 当字符串
// （或放在 -jar 之后），JVM 根本不认——挡板照 yaml 绑 19999，bind 失败只打
// 一行 ERROR 不退出，而 waitPort 还在等另一个端口。症状是"挡板没起来"，
// 真因是端口没对上，极难定位。
// 这条测试把参数构造逻辑钉死，断错顺序立刻红。
func TestJavaArgs_顺序(t *testing.T) {
	args := javaArgs(11500, 11501, 3)

	jarIdx, dashDIdx := -1, -1
	for i, a := range args {
		if a == "-jar" && jarIdx < 0 {
			jarIdx = i
		}
		if strings.HasPrefix(a, "-Dhermitix.") && dashDIdx < 0 {
			dashDIdx = i
		}
	}
	if jarIdx < 0 {
		t.Fatal("参数里没有 -jar")
	}
	if dashDIdx < 0 {
		t.Fatal("参数里没有 -Dhermitix.* 覆盖")
	}
	if dashDIdx > jarIdx {
		t.Fatalf("-D 必须在 -jar 之前（JVM 参数 vs 应用参数）：-D@%d, -jar@%d", dashDIdx, jarIdx)
	}
	// 两个端口都得覆盖到（只覆盖一个，另一个仍按 yaml，症状同上）
	joined := strings.Join(args, " ")
	for _, want := range []string{
		"-Dhermitix.httpServer.port=11500",
		"-Dhermitix.metrics.port=11501",
		"-Dhermitix.httpServer.extensionsScanIntervalSeconds=3",
	} {
		if !strings.Contains(joined, want) {
			t.Errorf("缺 %s（未覆盖的端口会按 yaml 绑，造成对不上）", want)
		}
	}
}
