package e2esmoke

import (
	"encoding/base64"
	"net"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// TestFakeUpstream_按端口回不同体 是拦截分流判据的地基：
// 两个假上游必须回**不同**体，否则「分流到 B」证明不了（都回同一份就分不出来）。
func TestFakeUpstream_按端口回不同体(t *testing.T) {
	p1 := freePort(t)
	p2 := freePort(t)

	up1, err := startFakeUpstream(p1, "UPSTREAM_OK")
	if err != nil {
		t.Fatalf("起上游1 失败: %v", err)
	}
	defer up1.stop()
	up2, err := startFakeUpstream(p2, "UPSTREAM_B")
	if err != nil {
		t.Fatalf("起上游2 失败: %v", err)
	}
	defer up2.stop()

	// 等两个都在听
	if !waitPort(p1, 3*time.Second) || !waitPort(p2, 3*time.Second) {
		t.Fatal("假上游未就绪")
	}

	b1, err := localGet(p1, "/", 3*time.Second, nil)
	if err != nil {
		t.Fatalf("打上游1 失败: %v", err)
	}
	b2, err := localGet(p2, "/", 3*time.Second, nil)
	if err != nil {
		t.Fatalf("打上游2 失败: %v", err)
	}
	if b1 == b2 {
		t.Fatalf("两个上游回了同一份体（%q）——分流判据会失效", b1)
	}
	if b1 != "UPSTREAM_OK" || b2 != "UPSTREAM_B" {
		t.Fatalf("上游应回各自 tag，得到 %q / %q", b1, b2)
	}
}

// TestLocalGet_带头 拦截分流正是靠 x-target 头，故带头请求必须真的送到。
func TestLocalGet_带头(t *testing.T) {
	p := freePort(t)
	var got string
	ln, err := net.Listen("tcp", addr(p))
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		buf := make([]byte, 512)
		n, _ := c.Read(buf)
		got = string(buf[:n])
		_, _ = c.Write([]byte("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"))
		_ = c.Close()
	}()

	if _, err := localGet(p, "/api/route", 3*time.Second, map[string]string{"x-target": "B"}); err != nil {
		t.Fatalf("请求失败: %v", err)
	}
	time.Sleep(150 * time.Millisecond)
	// **头名大小写不敏感**：Go 的 http.Client 会把它 Canonical 化成 X-Target，
	// 而 HTTP 规范与服务端都不区分大小写。断言必须大小写不敏感——
	// 否则会把"Go 规范化了头名"误判成"头没送到"（本测试第一版正是这么栽的）。
	if !strings.Contains(strings.ToLower(got), "x-target") {
		t.Fatalf("服务端未收到 x-target 头（大小写不敏感），实际:\n%s", got)
	}
}

// TestReadUntilNULL_STOMP按NULL分帧 帧内可能含 \n，不能按行切。
func TestReadUntilNULL_STOMP按NULL分帧(t *testing.T) {
	c1, c2 := net.Pipe()
	go func() {
		_, _ = c1.Write([]byte("MESSAGE\ndestination:/q\ncorrelation-id:corr-1\n\n{\"a\":1}\x00"))
		_ = c1.Close()
	}()
	got := readUntilNULL(c2)
	want := "MESSAGE\ndestination:/q\ncorrelation-id:corr-1\n\n{\"a\":1}\x00"
	if got != want {
		t.Fatalf("应按 NULL 分帧且保留内部换行，得到 %q", got)
	}
}

// TestWaitRecordFile_轮询到才返回 落盘有节拍，不能赌同步。
func TestWaitRecordFile_轮询到才返回(t *testing.T) {
	dir := t.TempDir()
	// 起一个 150ms 后才落文件的 goroutine
	go func() {
		time.Sleep(150 * time.Millisecond)
		_ = os.WriteFile(filepath.Join(dir, "records-2026-01-01.jsonl"), []byte("{}\n"), 0o644)
	}()
	got := waitRecordFile(dir, 3*time.Second)
	if got == "" {
		t.Fatal("轮询应等到后落下的记录文件")
	}
	if filepath.Base(got) != "records-2026-01-01.jsonl" {
		t.Fatalf("文件名不对: %s", got)
	}
}

// TestWaitRecordFile_超时返回空 别让找不到文件变成无限等。
func TestWaitRecordFile_超时返回空(t *testing.T) {
	dir := t.TempDir()
	start := time.Now()
	if got := waitRecordFile(dir, 300*time.Millisecond); got != "" {
		t.Fatalf("无文件应返回空，得到 %q", got)
	}
	if time.Since(start) > 2*time.Second {
		t.Fatal("超时未生效：等太久了")
	}
}

// TestContains_Base64判据 记录判据是"含某段 Base64"，顺手验一下编码一致。
func TestContains_Base64判据(t *testing.T) {
	want := base64.StdEncoding.EncodeToString([]byte("UPSTREAM_OK"))
	if !contains([]string{"x" + want + "y"}, want) {
		t.Fatal("应能在一段记录里找到 Base64 子串")
	}
	if contains([]string{"nope"}, want) {
		t.Fatal("不该误命中")
	}
}

// freePort 挑一个空闲端口（让内核分配，避免与其它测试/进程争抢）。
func freePort(t *testing.T) int {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("挑空闲端口失败: %v", err)
	}
	defer ln.Close()
	return ln.Addr().(*net.TCPAddr).Port
}

func addr(port int) string { return "127.0.0.1:" + itoa(port) }
