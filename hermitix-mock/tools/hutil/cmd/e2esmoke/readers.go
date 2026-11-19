package e2esmoke

import (
	"io"
	"net"
	"net/http"
)

// readAll 读 HTTP 响应体并关闭，返回文本（UTF-8）。
//
// 每个调用点都会调，收成一处免得四处 defer resp.Body.Close() 漏一个
// （漏一个就泄漏一个连接，六项 e2e 跑下来会攒十几个）。
func readAll(resp *http.Response) string {
	if resp == nil || resp.Body == nil {
		return ""
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(resp.Body)
	if err != nil && len(b) == 0 {
		return ""
	}
	return string(b)
}

// readUntilNULL 读到 STOMP 帧尾（NULL, 0x00）或连接关闭/出错为止。
//
// 不用 bufio.Scanner：帧内可能含任意字节（含 \n），Scanner 按行切会切坏；
// 按 NULL 分帧正是 STOMP 的帧界。
func readUntilNULL(conn net.Conn) string {
	var buf []byte
	tmp := make([]byte, 4096)
	for {
		n, err := conn.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
			for _, b := range buf {
				if b == 0x00 {
					return string(buf)
				}
			}
		}
		if err != nil {
			return string(buf)
		}
		if len(buf) > 1<<20 { // 1MB 上限：防失控上游把内存吃穿
			return string(buf)
		}
	}
}
