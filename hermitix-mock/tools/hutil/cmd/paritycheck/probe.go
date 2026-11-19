package paritycheck

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"strings"
	"time"
)

// ---- 传输层小工具 ----

// waitPort 等端口可服务。
func waitPort(port int, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		c, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 500*time.Millisecond)
		if err != nil {
			time.Sleep(200 * time.Millisecond)
			continue
		}
		_ = c.SetDeadline(time.Now().Add(1500 * time.Millisecond))
		if tcp, ok := c.(*net.TCPConn); ok {
			_ = tcp.CloseWrite()
		}
		buf := make([]byte, 64)
		_, _ = c.Read(buf)
		_ = c.Close()
		return true
	}
	return false
}

// httpPost 打一个 POST 并读完整响应（Content-Length 精确读）。
func httpPost(port int, path, body string, headers map[string]string, timeout time.Duration) (int, string) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), timeout)
	if err != nil {
		return 0, err.Error()
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(timeout))

	var b strings.Builder
	b.WriteString(fmt.Sprintf("POST %s HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n", path))
	for k, v := range headers {
		b.WriteString(k + ": " + v + "\r\n")
	}
	b.WriteString("Content-Length: " + fmt.Sprint(len(body)) + "\r\n\r\n")
	b.WriteString(body)
	if _, err := c.Write([]byte(b.String())); err != nil {
		return 0, err.Error()
	}

	var raw bytesBuffer
	tmp := make([]byte, 8192)
	for {
		n, err := c.Read(tmp)
		if n > 0 {
			raw.Write(tmp[:n])
		}
		if err != nil {
			if err == io.EOF {
				break
			}
			return 0, err.Error()
		}
	}
	head, body2 := splitHTTP(raw.Bytes())
	return statusOf(head), body2
}

// splitHTTP 按 CRLF CRLF 切头/体；找不到分隔返回 (全文, "")。
func splitHTTP(raw []byte) (string, string) {
	s := string(raw)
	if i := strings.Index(s, "\r\n\r\n"); i >= 0 {
		return s[:i], s[i+len("\r\n\r\n"):]
	}
	return s, ""
}

func statusOf(head string) int {
	for _, line := range strings.Split(head, "\r\n") {
		if strings.HasPrefix(line, "HTTP/") {
			f := strings.Fields(line)
			if len(f) >= 2 {
				var n int
				if _, err := fmt.Sscanf(f[1], "%d", &n); err == nil {
					return n
				}
			}
		}
	}
	return 0
}

// ---- STOMP ----

// stompFrame 读一整帧（NULL 结尾），切成 (命令, 头, 体)。
func stompFrame(r io.Reader) (string, map[string]string, string, error) {
	var buf []byte
	tmp := make([]byte, 4096)
	for {
		n, err := r.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
			if idx := indexByte(buf, 0); idx >= 0 {
				return parseStomp(buf[:idx])
			}
		}
		if err != nil {
			return "", nil, "", err
		}
		if len(buf) > 1<<20 {
			return "", nil, "", fmt.Errorf("STOMP 帧超过 1MB")
		}
	}
}

func parseStomp(raw []byte) (string, map[string]string, string, error) {
	text := string(raw)
	head, body, _ := strings.Cut(text, "\n\n")
	lines := strings.Split(head, "\n")
	// 注意：`len(lines) == 0` 那个分支是**死守卫**——strings.Split 对任意输入
	// （含空串）至少返回一个元素，永远不为 0。留着只作纵深防御，不声称它可达；
	// 反向注入也测不到它（测不可达代码是浪费时间）。
	hdrs := map[string]string{}
	for _, ln := range lines[1:] {
		if k, v, ok := strings.Cut(ln, ":"); ok {
			hdrs[k] = v
		}
	}
	if len(lines) == 0 {
		return "", nil, "", fmt.Errorf("空 STOMP 帧")
	}
	return lines[0], hdrs, body, nil
}

// ---- fixed-header ----

// fixedReq 构造 fixed-header 请求帧：
//
//	magic AA55 | ver(1B) | msgType(1B) | length(4B BE) | body
func fixedReq(msgType int, body []byte) []byte {
	frame := make([]byte, 0, 8+len(body))
	frame = binary.BigEndian.AppendUint16(frame, 0xAA55)
	frame = append(frame, 1, byte(msgType))
	var lb [4]byte
	binary.BigEndian.PutUint32(lb[:], uint32(len(body)))
	frame = append(frame, lb[:]...)
	return append(frame, body...)
}

// fixedRead 读一整帧（头 + 体）。
func fixedRead(r io.Reader) ([]byte, error) {
	head := make([]byte, 8)
	if err := readN(r, head); err != nil {
		return nil, err
	}
	n := binary.BigEndian.Uint32(head[4:8])
	body := make([]byte, n)
	if err := readN(r, body); err != nil {
		return nil, err
	}
	return append(head, body...), nil
}

func readN(r io.Reader, buf []byte) error {
	total := 0
	for total < len(buf) {
		n, err := r.Read(buf[total:])
		if n > 0 {
			total += n
		}
		if err != nil {
			if err == io.EOF && total == len(buf) {
				return nil
			}
			return err
		}
	}
	return nil
}

func indexByte(b []byte, c byte) int {
	for i, x := range b {
		if x == c {
			return i
		}
	}
	return -1
}
