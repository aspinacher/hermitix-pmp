package loadtest

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"strings"
	"time"
)

// driver 一次 roundtrip 的抽象（每线程一个实例、各自独立连接）。
type driver interface {
	roundtrip() error
	close()
}

// httpDriver HTTP/1.1 keep-alive（连接复用）——手工写请求而非 http.Client，
// 是因为要**精确控制每请求耗时测量**，且避免 Client 的重定向/连接池干扰。
type httpDriver struct {
	conn net.Conn
	host string
	path string
}

func newHTTPDriver(port int, path string) (*httpDriver, error) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", HOST, port), 10*time.Second)
	if err != nil {
		return nil, err
	}
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	return &httpDriver{conn: c, host: HOST, path: path}, nil
}

func (d *httpDriver) roundtrip() error {
	req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: keep-alive\r\n\r\n",
		d.path, d.host)
	if _, err := d.conn.Write([]byte(req)); err != nil {
		return err
	}
	// 读到响应结束：按 Content-Length 精确读（见 readHTTPResponse）。
	_, err := readHTTPResponse(d.conn)
	return err
}

func (d *httpDriver) close() { _ = d.conn.Close() }

// readHTTPResponse 读一个完整 HTTP 响应。
//
// **必须按 Content-Length 精确读**：本仓曾在此栽过——响应不带 Connection 头时
// （HTTP/1.1 默认 keep-alive）连接不关，`read_to_string` 式读法会干等到超时
// （见项目记忆「HTTP/1.1 客户端别用 read_to_string 读响应」）。
func readHTTPResponse(r io.Reader) (string, error) {
	buf := make([]byte, 0, 4096)
	tmp := make([]byte, 4096)
	// 先读到 \r\n\r\n（头结束）
	headEnd := -1
	for headEnd < 0 {
		n, err := r.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
			if i := indexOf(buf, "\r\n\r\n"); i >= 0 {
				headEnd = i + 4
			}
		}
		if err != nil {
			if err == io.EOF && headEnd >= 0 {
				break
			}
			return "", err
		}
	}
	head := string(buf[:headEnd])
	body := append([]byte{}, buf[headEnd:]...)

	cl := headerInt(head, "content-length")
	if cl >= 0 {
		for len(body) < cl {
			n, err := r.Read(tmp)
			if n > 0 {
				body = append(body, tmp[:n]...)
			}
			if err != nil {
				break
			}
		}
	}
	// chunked / 204 等无 Content-Length：读到 EOF 即可（那种响应本来就会关连接）
	return head, nil
}

func headerInt(head, name string) int {
	for _, line := range strings.Split(head, "\r\n") {
		if i := strings.IndexByte(line, ':'); i > 0 {
			if strings.EqualFold(strings.TrimSpace(line[:i]), name) {
				var n int
				if _, err := fmt.Sscanf(strings.TrimSpace(line[i+1:]), "%d", &n); err == nil {
					return n
				}
			}
		}
	}
	return -1
}

// tcpDriver fixed-header 编解码（与 scripts/tcpServer/echo 一致）：
//
//	magic AA55 | ver(1B) | msgType(1B) | length(4B BE) | body
type tcpDriver struct {
	conn  net.Conn
	frame []byte
}

func newTCPDriver(port int, payload []byte) (*tcpDriver, error) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", HOST, port), 10*time.Second)
	if err != nil {
		return nil, err
	}
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	frame := make([]byte, 0, 8+len(payload))
	frame = binary.BigEndian.AppendUint16(frame, 0xAA55)
	frame = append(frame, 1, 1)
	var lb [4]byte
	binary.BigEndian.PutUint32(lb[:], uint32(len(payload)))
	frame = append(frame, lb[:]...)
	frame = append(frame, payload...)
	return &tcpDriver{conn: c, frame: frame}, nil
}

func (d *tcpDriver) roundtrip() error {
	if _, err := d.conn.Write(d.frame); err != nil {
		return err
	}
	head := make([]byte, 8)
	if err := readN(d.conn, head); err != nil {
		return err
	}
	blen := binary.BigEndian.Uint32(head[4:8])
	if blen > 0 {
		body := make([]byte, blen)
		if err := readN(d.conn, body); err != nil {
			return err
		}
	}
	return nil
}

func (d *tcpDriver) close() { _ = d.conn.Close() }

// mqDriver STOMP 1.2：CONNECT 握手一次，之后循环 SEND（带 reply-to）→ 等 MESSAGE 回帧。
type mqDriver struct {
	conn   net.Conn
	prefix []byte
}

func newMQDriver(port, seq int) (*mqDriver, error) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", HOST, port), 10*time.Second)
	if err != nil {
		return nil, err
	}
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	d := &mqDriver{conn: c}
	if _, err := c.Write([]byte("CONNECT\naccept-version:1.2\nhost:t\n\n\x00")); err != nil {
		_ = c.Close()
		return nil, err
	}
	if err := d.readFrame(); err != nil {
		_ = c.Close()
		return nil, err
	}
	// 每个驱动用独立 reply-to / correlation-id，避免多连接间串台
	d.prefix = []byte(fmt.Sprintf("SEND\ndestination:%s\nreply-to:/temp-queue/load%d\n"+
		"correlation-id:c%d\n\n", mqDestination, seq, seq))
	return d, nil
}

func (d *mqDriver) roundtrip() error {
	if _, err := d.conn.Write(append(d.prefix, []byte("{\"acct\":\"622200001\"}\x00")...)); err != nil {
		return err
	}
	return d.readFrame()
}

// readFrame 读到 STOMP 帧尾 NULL(0x00)。
//
// 不用按行切：帧内可能含任意字节（含 \n），按 NULL 分帧才是 STOMP 的帧界。
func (d *mqDriver) readFrame() error {
	var buf []byte
	tmp := make([]byte, 4096)
	for {
		n, err := d.conn.Read(tmp)
		if n > 0 {
			buf = append(buf, tmp[:n]...)
			for _, b := range buf {
				if b == 0 {
					return nil
				}
			}
		}
		if err != nil {
			return err
		}
		if len(buf) > 1<<20 { // 1MB 上限，防失控对端吃穿内存
			return fmt.Errorf("STOMP 帧超过 1MB")
		}
	}
}

func (d *mqDriver) close() { _ = d.conn.Close() }

// readN 精确读 n 字节（TCP 半包/粘包必须按长度收）。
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

func indexOf(b []byte, s string) int {
	t := []byte(s)
	if len(t) == 0 || len(b) < len(t) {
		return -1
	}
	for i := 0; i+len(t) <= len(b); i++ {
		ok := true
		for j := range t {
			if b[i+j] != t[j] {
				ok = false
				break
			}
		}
		if ok {
			return i
		}
	}
	return -1
}
