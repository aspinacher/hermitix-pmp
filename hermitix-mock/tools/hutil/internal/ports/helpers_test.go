package ports

import (
	"net"
	"strconv"
	"testing"
)

// listenLoopback 在本机回环起一个 listener，返回关闭函数由调用方 defer。
func listenLoopback(t *testing.T) (net.Listener, error) {
	t.Helper()
	// 端口 0 = 让内核挑一个空闲端口，避免与其它测试/进程争抢。
	return net.Listen("tcp", "127.0.0.1:0")
}

// portOf 从 listener 取出实际端口。
func portOf(t *testing.T, ln net.Listener) int {
	t.Helper()
	_, portStr, err := net.SplitHostPort(ln.Addr().String())
	if err != nil {
		t.Fatalf("解析 listener 地址失败: %v", err)
	}
	p, err := strconv.Atoi(portStr)
	if err != nil {
		t.Fatalf("端口不是数字: %q", portStr)
	}
	return p
}
