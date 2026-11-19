// Package netlocal 本机 HTTP 访问:显式不走代理。
//
// 提炼自 hermitix-mock tools/hutil internal/netlocal(原 Python tools/utils/net.py 的
// open_local)。为什么需要(蓝本真实踩坑):内网环境普遍配置 HTTP 代理,Python urllib
// 默认把代理用在所有请求上——包括打向 127.0.0.1 的,于是本机验证脚本会因为
// 「代理连不上自己」而超时,表现得像被测服务有问题。
//
// Go 的 http.ProxyFromEnvironment 对 127.0.0.1/localhost 默认 bypass,但这里仍显式
// 设 Proxy: nil——「本机访问不走代理」是意图,显式写出来比「恰好默认如此」更耐久。
package netlocal

import (
	"net/http"
	"time"
)

// newClient 造一个不走代理、带超时的 HTTP 客户端。
// 每次调用造一个新的:client 无状态,且 Timeout 随调用点而异。
func newClient(timeout time.Duration) *http.Client {
	return &http.Client{
		Timeout: timeout,
		// Proxy: nil = 绝不走任何代理(含环境变量与系统代理)。
		Transport: &http.Transport{Proxy: nil},
	}
}

// Get 发一个本机 GET 请求,返回响应与错误。调用方负责 resp.Body.Close()。
func Get(url string, timeout time.Duration) (*http.Response, error) {
	return newClient(timeout).Get(url)
}

// Do 发一个已构造好的请求(用于带头/带体的场景)。
func Do(req *http.Request, timeout time.Duration) (*http.Response, error) {
	return newClient(timeout).Do(req)
}
