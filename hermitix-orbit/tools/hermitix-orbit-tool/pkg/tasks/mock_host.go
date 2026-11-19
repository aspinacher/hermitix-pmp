package tasks

import (
	"net"
	"strconv"
	"strings"
)

// mockBindAddr 冒烟自带的 mock 服务**监听**的地址。
//
// 绑 `0.0.0.0` 而不是 `127.0.0.1`：后者只有宿主能连——平台跑在**容器**里时，
// 它看到的 127.0.0.1 是容器自己，于是 webhook / 假 SMTP / 市场 stub / 外部工单 stub
// 全部 ConnectException，看着像平台缺陷，其实是「冒烟与容器网络不匹配」。
const mockBindAddr = "0.0.0.0:0"

// mockHost 平台侧应该用哪个主机名**回连**冒烟的 mock。
//
// <p>默认 `host.docker.internal`（Docker Desktop 提供的「指向宿主」的名字，容器内可解析，
// 实测可用）。**为什么不按 --base 里是不是 localhost 来判**：冒烟现在 `--base` 必填、
// 不再本地起服务（见 api_smoke.go 头部），而本项目的部署就是**容器**——`--base
// http://localhost:8080` 里的 localhost 是**宿主机的发布端口**，平台其实在容器里。
// 按 localhost 判会得出「平台在本机」的错误结论，播报 127.0.0.1，容器连不上自己。</p>
//
// <p>覆盖：`--smoke.mockHost=<主机名>`（非 Docker Desktop 的运行时用）。</p>
func mockHost(c *Checks) string {
	if h := strings.TrimSpace(c.mockHostOverride); h != "" {
		return h
	}
	return defaultMockHost
}

// defaultMockHost 默认播报给平台的主机名。集中一处，便于将来按运行时替换。
const defaultMockHost = "host.docker.internal"

// mockURLOf 由**监听器**拼出「平台可回连」的地址：端口取自实际监听，主机取自 mockHost。
//
// 为什么不直接用 `listener.Addr().String()`：绑 0.0.0.0 之后它长成 `0.0.0.0:port`（或 `[::]:port`），
// 那是「监听地址」不是「可连接地址」，播报给平台等于让它往一个通配地址发请求。
func mockURLOf(c *Checks, listener net.Listener, scheme string) string {
	return mockURLWithHost(mockHost(c), listener, scheme)
}

// mockURLWithHost 同上，但主机名由调用方给（stub 的 url() 方法拿不到 *Checks，改由构造时记下）。
func mockURLWithHost(host string, listener net.Listener, scheme string) string {
	if listener == nil || host == "" {
		return ""
	}
	addr, ok := listener.Addr().(*net.TCPAddr)
	if !ok {
		return ""
	}
	return scheme + "://" + net.JoinHostPort(host, strconv.Itoa(addr.Port))
}
