// Package restartcheck 服务化层重启/热替换期间的前端行为验证（《02》§8 第 4 条）。
//
// 从 `tools/dev/restart_check.py` 迁来。
//
// ## 要验两件事，缺一不可
//
//  1. **有明确错误码**——前端不能拿到"连接被重置"这种要靠猜的东西；
//  2. **无悬挂请求**——不能有一端永远等下去（那比报错更坏：占着连接、最终拖垮前端）。
//
// 做法：起真挡板 + 一个真扩展 jar，前端持续调用；中途**替换 jar 让扩展重新装载**
// （走项目自己的热加载通道，与生产同一条路），全程记录每次调用的"状态/耗时"。
//
// 判据：
//   - 整个过程**没有任何一次调用超时**（10s 上限，正常调用远快于它）；
//   - 每次失败都拿到可判别的错误（HTTP 状态码 或 error.type），不是空响应/连接重置；
//   - 替换成功后调用恢复正常（证明"重启"是自愈的，不是一次性搞坏）。
package restartcheck

import (
	"os"
	"path/filepath"
	"strconv"
	"time"
)

// 配置（与 Python 版一致；注释说明取值理由，便于将来核对）。
//
// stubPort / metricsPort 可用环境变量覆盖（HERMITIX_RC_PORT / HERMITIX_RC_METRICS）：
// 本机这两个口常被别的进程占着（Docker Desktop / 残留挡板），硬编码就没法在这台
// 机器上跑通完整场景。覆盖只影响**本工具起的挡板**，不改被测产品。
var (
	stubPort     = envInt("HERMITIX_RC_PORT", 11000)
	metricsPort  = envInt("HERMITIX_RC_METRICS", 19999)
	callTimeout  = 10 * time.Second // 单次调用上限：正常远快于此，超过即视为"悬挂"
	rounds       = 12               // 替换前后的调用轮数
	scanInterval = 3                // 挡板的热扫间隔（秒）
)

func envInt(name string, def int) int {
	if v := os.Getenv(name); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return def
}

// Java 源码：两个版本，靠返回值区分（替换后应出现 V2）。
const (
	javaV1 = `package rt;

public class Tools {
    public String who() { return "V1"; }
}
`
	javaV2 = `package rt;

public class Tools {
    public String who() { return "V2-REPLACED"; }
}
`
)

// workDir .tmp/restart-check（编译中间产物）。
func workDir() string { return filepath.Join(tmpDir(), "restart-check") }

func extDir() string { return filepath.Join(scriptsDir(), "httpServer", "extensions") }

func jarPath() string { return filepath.Join(extDir(), "rt.jar") }

func stubLog() string { return filepath.Join(tmpDir(), "restart-stub.log") }
