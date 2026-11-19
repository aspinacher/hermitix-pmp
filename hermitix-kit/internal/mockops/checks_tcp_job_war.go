package mockops

import (
	"encoding/binary"
	"fmt"
	"net"
	"net/http"
	"time"

	"hermitix-kit/internal/netlocal"
)

// checkTCP 起 tcpServer,验 fixed-header 编解码往返。(2 项)
// 帧格式见 mock 仓《挡板运行时/02》:Magic(2B=0xAA55)+Ver(1B)+MsgType(1B)+Length(4B BE)+Body。
func (x *E2E) checkTCP() {
	r := x.start("tcpServer", tcpEchoPort)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(tcpEchoPort, waitPortTCP) {
		x.results = append(x.results, result{"TCP 端口监听", false, fmt.Sprintf("%d 未监听", tcpEchoPort)})
		return
	}
	x.results = append(x.results, result{"TCP 端口监听", true, fmt.Sprintf("%d 在听", tcpEchoPort)})

	body := []byte("ping")
	frame := make([]byte, 0, 8+len(body))
	frame = binary.BigEndian.AppendUint16(frame, 0xAA55)
	frame = append(frame, 1, 1) // Ver, MsgType
	var lenBuf [4]byte
	binary.BigEndian.PutUint32(lenBuf[:], uint32(len(body)))
	frame = append(frame, lenBuf[:]...)
	frame = append(frame, body...)

	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", tcpEchoPort), 5*time.Second)
	if err != nil {
		x.results = append(x.results, result{"TCP 连接", false, err.Error()})
		return
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))

	if _, err := conn.Write(frame); err != nil {
		x.results = append(x.results, result{"TCP fixed-header 回显往返", false, err.Error()})
		return
	}

	head := make([]byte, 8)
	readN := 0
	for readN < 8 {
		n, err := conn.Read(head[readN:])
		if err != nil {
			break
		}
		readN += n
	}
	magic := uint16(0)
	if readN >= 2 {
		magic = binary.BigEndian.Uint16(head[:2])
	}
	blen := uint32(0)
	if readN >= 8 {
		blen = binary.BigEndian.Uint32(head[4:8])
	}

	rbody := make([]byte, 0, blen)
	for uint32(len(rbody)) < blen {
		chunk := make([]byte, blen-uint32(len(rbody)))
		n, err := conn.Read(chunk)
		if n > 0 {
			rbody = append(rbody, chunk[:n]...)
		}
		if err != nil {
			break
		}
	}

	ok := magic == 0xAA55 && len(rbody) > 0
	x.results = append(x.results, result{"TCP fixed-header 回显往返", ok,
		fmt.Sprintf("magic=%04X body=%s", magic, detail(string(rbody), 40))})
}

// checkJOB 起 jobServer,demos 里 heartbeat 每 1 秒触发 → 等「执行完成」标志行。(1 项)
// 等标志而非死等固定秒数:蓝本实测标志 1.11s 就出现,写死 sleep(5) 每轮白等约 3.9s;
// 超时显式给 6s——正常路径 ~1s 收工,失败路径也不白等 15s。
func (x *E2E) checkJOB() {
	r := x.start("jobServer", x.env.MetricsPort)
	if r == nil {
		return
	}
	defer r.stop()

	ok := x.waitLog("jobServer", "执行完成", waitLogJob)
	x.results = append(x.results, result{"JOB fixedRate 任务周期触发", ok,
		fmt.Sprintf("日志含『执行完成』=%v", ok)})
}

// checkWAR 起 warServer(内嵌 Tomcat),wars/demo-war.war 部署到 18000,
// 端口可访问即算通过。(2 项)
func (x *E2E) checkWAR() {
	r := x.start("warServer", x.env.MetricsPort)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(warPort, waitPortLong) {
		x.results = append(x.results, result{"WAR 部署端口监听", false, "18000 未监听"})
		return
	}
	x.results = append(x.results, result{"WAR 部署端口监听", true, "18000 在听"})

	resp, err := get(warPort, "/")
	if err != nil {
		// 连接层失败才算 FAIL;war 已挂载但业务码非 200 仍算「在跑」
		x.results = append(x.results, result{"WAR 部署可访问", false, err.Error()})
		return
	}
	x.results = append(x.results, result{"WAR 部署可访问", true,
		fmt.Sprintf("HTTP %d(war 已挂载,业务码非 200 也算在跑)", resp.StatusCode)})
}

// get 本机 GET,返回响应(调用方负责 readAll 读体与关闭)。
func get(port int, path string) (*http.Response, error) {
	return netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, path), 5*time.Second)
}
