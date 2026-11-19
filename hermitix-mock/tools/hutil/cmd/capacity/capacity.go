// Package capacity 按目标 TPS 反推客户端并发（LoadRunner pacing 的实用面）。
//
// 从 `tools/dev/capacity.py` 迁来。
//
// ## 用途
//
// 联调/演练时常问的是这个：「我要模拟下游 **3000 TPS**、每笔响应 **80ms**，
// 客户端该开多少并发？」——这正是 Little 定律的反向用：
//
//	并发 = TPS × (响应延时 + 每请求开销)
//
// 每请求开销已由《平台公共/04》§3.3 实测标定。
//
// ## 这不是服务端容量规划工具
//
// 服务端能撑多少 TPS 取决于它自己的规格（4C8G 裸上限约 87k，见 §3.4）。
// 本工具答的是「客户端侧该给多少并发」。
//
// ## 两种压测口径**差别很大，别混用**
//
//	split   : 客户端独享机器、服务端关容器（§3.4 口径）。实测 4C8G 下开销 0~1.3ms。
//	          estimate
//	samebox : 客户端与服务端同机抢核（§3.3 老口径）。实测小延时下开销约 10ms。
//
// ⇒ 估容量时若你要复现"客户端也在被抢资源"的老环境，用 samebox；
//
//	若客户端有独立机器（正常做法），用 split。
package capacity

import (
	"fmt"
)

// overheadMs 每请求固定开销（客户端视角，毫秒），分两种压测口径。
var overheadMs = map[string]map[string]int{
	"samebox": {"java": 10, "go": 8},
	"split":   {"java": 1, "go": 1},
}

// serverCeiling 4C8G 下零错误可达的服务端 TPS（《04》§3.4/§3.6，服务端 /status 口径）。
// 用于提醒「目标 TPS 是否已超单实例 4C8G 的服务端能力」。
var serverCeiling = map[string]float64{
	"java": 89928,
	"go":   74415,
}

// ConcurrencyFor 按 Little 定律算所需并发。
//
//	并发 = TPS × (延时 + jitter/2 + 开销) / 1000
//
// 抽成导出函数是为了可测（自检与单测都直接调它，不靠"跑一次看输出"）。
func ConcurrencyFor(tps float64, delayMs int, jitterMs int, scope, impl string) (float64, error) {
	if tps <= 0 {
		return 0, fmt.Errorf("tps 须 > 0")
	}
	if delayMs < 0 {
		return 0, fmt.Errorf("delay_ms 须 >= 0")
	}
	overhead, ok := overheadFor(scope, impl)
	if !ok {
		return 0, fmt.Errorf("未知口径/实现: %s/%s", scope, impl)
	}
	effective := float64(delayMs)
	if jitterMs > 0 {
		effective += float64(jitterMs) / 2.0
	}
	return tps * (effective + float64(overhead)) / 1000.0, nil
}

func overheadFor(scope, impl string) (int, bool) {
	m, ok := overheadMs[scope]
	if !ok {
		return 0, false
	}
	v, ok := m[impl]
	return v, ok
}

// PerRequestMs 有效单请求耗时（延时 + jitter/2 + 开销）——展示用。
func PerRequestMs(delayMs, jitterMs, overhead int) float64 {
	ms := float64(delayMs + overhead)
	if jitterMs > 0 {
		ms += float64(jitterMs) / 2.0
	}
	return ms
}
