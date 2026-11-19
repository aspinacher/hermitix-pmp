// Package netlocal 本机 HTTP 访问：**显式不走代理**。
//
// 从 `tools/utils/net.py` 的 `open_local` 迁来。
//
// ## 为什么需要它（一个真实踩过的坑）
//
// 内网环境普遍配置 HTTP 代理（`HTTP_PROXY` 或 Windows 注册表系统代理）。
// Python 的 `urllib` 默认把代理用在**所有**请求上——**包括打向 127.0.0.1 的**，
// 于是本机验证脚本会因为「代理连不上自己」而超时或拿到代理错误页，
// **表现得像被测服务有问题**（本项目实测栽过：urllib 读注册表代理，
// 打 127.0.0.1 拿到 ConnectionRefused，而同刻 raw-socket 直连成功）。
//
// ## Go 侧的现状与为何仍显式禁用
//
// 实测（2026-11-11）：Go 的 `http.ProxyFromEnvironment` 对 `127.0.0.1` / `localhost`
// **默认 bypass**（返回 nil），对外网 IP 才走代理。也就是说 Go 天生不中这个坑。
//
// 但这里仍显式设 `Proxy: nil`，理由是**不依赖默认行为**：
//   - 将来若有人设了 `NO_PROXY`/`no_proxy` 或改变了判断，本机验证不该被间接影响；
//   - 「本机访问不走代理」是**意图**，显式写出来比「恰好默认如此」更耐久。
package netlocal

import (
	"net/http"
	"time"
)

// newClient 造一个不走代理、带超时的 HTTP 客户端。
//
// 每次调用造一个新的：client 无状态，且 Timeout 随调用点而异（有的 5s、有的 8s）。
// 共享一个默认 client 反而要把超时塞进 context，更绕。
func newClient(timeout time.Duration) *http.Client {
	return &http.Client{
		Timeout: timeout,
		// Proxy: nil = 绝不走任何代理（含环境变量与系统代理）。
		// 这是 open_local 的 Go 等价物。
		Transport: &http.Transport{Proxy: nil},
	}
}

// Get 发一个本机 GET 请求，返回响应与错误。
//
// 调用方负责 resp.Body.Close()。
func Get(url string, timeout time.Duration) (*http.Response, error) {
	return newClient(timeout).Get(url)
}

// Do 发一个已构造好的请求（用于带头/带体的场景）。
func Do(req *http.Request, timeout time.Duration) (*http.Response, error) {
	return newClient(timeout).Do(req)
}
