package main

import (
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"testing"
)

// 为什么给 testkit 写 Go 单测：此前它的行为只由**一次性 Python 脚本**验证过
// （13 例、不入库、会腐烂）。testkit 是三处工具共用的原语，退出码契约
// （0=通 / 1=不通 / 2=参数错 / 3=utf8 坏字节）必须被固化看守。

var binPath string

// TestMain 里构建一次，供全部测试函数共用。
// 注意：Windows 上 go build -o 要求目标带 .exe 后缀，否则 exec 找不到可执行文件。
func TestMain(m *testing.M) {
	dir, err := os.MkdirTemp("", "testkit-bin")
	if err != nil {
		panic(err)
	}
	defer os.RemoveAll(dir)

	name := "testkit"
	if runtime.GOOS == "windows" {
		name += ".exe"
	}
	binPath = filepath.Join(dir, name)
	cmd := exec.Command("go", "build", "-o", binPath, ".")
	if out, err := cmd.CombinedOutput(); err != nil {
		panic("build testkit failed: " + err.Error() + "\n" + string(out))
	}
	os.Exit(m.Run())
}

func runTK(t *testing.T, args ...string) (int, string) {
	t.Helper()
	cmd := exec.Command(binPath, args...)
	out, err := cmd.CombinedOutput()
	code := 0
	if ee, ok := err.(*exec.ExitError); ok {
		code = ee.ExitCode()
	} else if err != nil {
		t.Fatalf("run: %v", err)
	}
	return code, string(out)
}

func TestWaitPortRejectsBadArgs(t *testing.T) {
	cases := [][]string{
		{"wait-port"},                                    // 缺 -port
		{"wait-port", "-port", "0"},                      // 越界
		{"wait-port", "-port", "70000"},                  // 越界
		{"wait-port", "-port", "19999", "-timeout", "0"}, // 超时必须 >0
		{"wait-port", "-port", "19999", "-interval", "0"},
		{"wait-port", "-port", "19999", "-dial-timeout", "-1"},
	}
	for _, c := range cases {
		code, out := runTK(t, c...)
		if code != 2 {
			t.Errorf("%v: 期望 exit 2，实得 %d\n%s", c, code, out)
		}
	}
}

func TestWaitPortUnreachable(t *testing.T) {
	// 占一个端口再关掉，得到一个"没人听"的端口（比写死 19999 稳——那端口可能真有人听）
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	port := ln.Addr().(*net.TCPAddr).Port
	ln.Close()

	code, out := runTK(t, "wait-port", "-port", strconv.Itoa(port), "-timeout", "1")
	if code != 1 {
		t.Errorf("端口已关闭应 exit 1，实得 %d\n%s", code, out)
	}
}

func TestUtf8RoundTrip(t *testing.T) {
	cmd := exec.Command(binPath, "utf8")
	cmd.Stdin = strings.NewReader("你好，世界 🚀\n")
	out, err := cmd.Output()
	if err != nil {
		t.Fatalf("合法 UTF-8 应 exit 0: %v", err)
	}
	if string(out) != "你好，世界 🚀\n" {
		t.Errorf("透传应逐字节一致: %q", out)
	}
}

func TestUtf8RejectsBadBytes(t *testing.T) {
	for _, bad := range []string{"\xff\xfe", "abc\x80def"} {
		cmd := exec.Command(binPath, "utf8")
		cmd.Stdin = strings.NewReader(bad)
		out, err := cmd.Output()
		if err == nil {
			t.Errorf("%q 应被拒绝（exit 3），实得 0", bad)
			continue
		}
		if ee, ok := err.(*exec.ExitError); !ok || ee.ExitCode() != 3 {
			t.Errorf("%q 应 exit 3，实得 %v", bad, err)
		}
		if len(out) != 0 {
			t.Errorf("%q 被拒时不应写 stdout，实得 %q", bad, out)
		}
	}
}

func TestUnknownSubcommand(t *testing.T) {
	for _, c := range [][]string{{}, {"bogus"}} {
		code, _ := runTK(t, c...)
		if code != 2 {
			t.Errorf("%v 应 exit 2，实得 %d", c, code)
		}
	}
}
