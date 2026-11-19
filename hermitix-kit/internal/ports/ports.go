// Package ports 端口三件套:谁在监听 / 是否占用 / 等端口可连接。
//
// 提炼自 hermitix-mock tools/hutil internal/ports(蓝本从 Python tools/utils/process.py
// 迁来)。三条判据的口径必须逐个保留,它们各有实测来历:
// 判端口看 LISTENING,别只信 connect 探测——Windows 的 TIME_WAIT 残留端口会骗过 connect。
package ports

import (
	"fmt"
	"net"
	"os/exec"
	"sort"
	"strconv"
	"strings"
	"time"
)

// Holders 谁在监听这个端口:返回 PID 列表(拿不到 PID 时返回 ["?"])。
//
// Windows 只有 netstat -ano 能给出「端口 → PID」;探测失败(netstat 跑不起来)时
// 静默返回空列表——预检降级为「不阻塞启动」,比误报占用更安全
// (误报会挡住一次正常启动,属更难排查的方向性错误)。
//
// 判据:行里必须含 "LISTENING",且 local 列的端口恰好相等。
// local 形如 0.0.0.0:11000 / [::]:11000 / 127.0.0.1:19999。
func Holders(port int) []string {
	out, err := exec.Command("netstat", "-ano").Output()
	if err != nil {
		return nil
	}
	pids := map[string]bool{}
	for _, line := range strings.Split(string(out), "\n") {
		if !strings.Contains(line, "LISTENING") {
			continue
		}
		parts := strings.Fields(line)
		if len(parts) < 5 {
			continue
		}
		local := parts[1]
		if idx := strings.LastIndex(local, ":"); idx >= 0 {
			if local[idx+1:] == strconv.Itoa(port) {
				pids[parts[len(parts)-1]] = true
			}
		}
	}
	if len(pids) == 0 {
		return nil
	}
	res := make([]string, 0, len(pids))
	for p := range pids {
		res = append(res, p)
	}
	sort.Strings(res)
	return res
}

// InUse 端口是否已被监听。探测失败时返回 false——宁可不拦截。
// 两步:先试着 bind(bind 成功 = 没人占);bind 失败再用 netstat 二次确认
// ——bind 失败不一定真被占(可能是权限/保留端口),误报比漏报更糟。
func InUse(port int) bool {
	ln, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", port))
	if err == nil {
		_ = ln.Close()
		return false
	}
	return len(Holders(port)) > 0
}

// WaitPort 等 TCP 端口可连接。
//
// 参数全部由调用方给、不设全局默认值:蓝本三个调用方的阈值是各自按被测对象
// 标定过的,合成一个全局默认会静默改变行为(memory 里记着「等待逻辑别自己发明」)。
// dial-timeout 与 interval 刻意分开:原 Python 实现是单次连接 0.5s、轮询 0.25s。
func WaitPort(port int, timeout time.Duration, host string, interval, dialTimeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for {
		conn, err := net.DialTimeout("tcp", net.JoinHostPort(host, strconv.Itoa(port)), dialTimeout)
		if err == nil {
			_ = conn.Close()
			return true
		}
		if !time.Now().Add(interval).Before(deadline) {
			return false
		}
		time.Sleep(interval)
	}
}

// Describe 一行可读的占用描述(给 run 预检报错用)。
func Describe(port int) string {
	h := Holders(port)
	if len(h) == 0 {
		return "未知进程"
	}
	return "PID " + strings.Join(h, "、PID ")
}
