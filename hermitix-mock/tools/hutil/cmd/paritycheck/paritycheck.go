// Package paritycheck 三前端的**响应保真度**验证（《02》§8 第 3 条）：
// 同一 jar、同一入参，Go / Rust / OpenResty 三种前端拿到的 JSON 必须一致。
//
// 从 `tools/dev/parity_check.py` 迁来。
//
// ## 为什么值得单独一个
//
// 这是"多语言重构"最要紧的一条不变量。三种前端各自实现 JSON 编码，
// 任何一处的键序/转义/数值格式偏差，都会让被挡系统看到"同一个方法返回不同东西"——
// 而那种 bug 在联调现场极难定位（"我这边明明是好的"）。
//
// ## 做法
//
//  1. 现建一个共用扩展 jar（把要在三侧调用的方法集中在一处，排除"方法不同"的干扰）；
//  2. 起真 Java 挡板（开 extensionsEnabled）+ nginx 容器；
//  3. 分别经 Go 客户端、Rust 客户端、nginx 调**同一个方法、同一个入参**；
//  4. 断言三方响应一致（也各自与直连比对）。
//
// ## 在 main 上的行为：**指路 + exit 3**
//
// 三条语言实现的源码在 `preview/multi-lang` 分支。Python 版在 main 上跑会
// **抛 RuntimeError 堆栈**（`impl/openresty/conf/nginx-integration.conf 不存在`），
// 而且**在此之前已经把 parity.jar 造进了共享的 extensions 目录**——留下一颗
// 污染下一轮的种子（我因此额外清了一次 `extensions/unpacked/parity`）。
//
// 本实现**在任何副作用之前**先检查前置条件，然后指路 + exit 3。
package paritycheck

import (
	"fmt"
	"os"
	"path/filepath"
)

// 端口。
const (
	stubPort    = 11000
	nginxPort   = 18090
	metricsPort = 19999
)

// previewBranch 三条语言实现所在分支。
const previewBranch = "preview/multi-lang"

// workDir .tmp/parity。
func workDir() string { return filepath.Join(".tmp", "parity") }

// langDir 语言实现根（`impl/<lang>`）。
func langDir(lang string) string { return filepath.Join("impl", lang) }

// requireLangImpls main 上没有语言实现时，**在任何副作用之前**指路。
//
// 返回 nil 表示可以继续（检查通过）；否则已打印指引，调用方应 exit 3。
func requireLangImpls() error {
	var missing []string
	for _, f := range []string{
		"go/go.mod",
		"go/internal/api/client.go",
		"rust/Cargo.toml",
		"rust/src/api/client.rs",
		"openresty/conf/nginx-integration.conf",
	} {
		if !fileExists(filepath.Join("impl", f)) {
			missing = append(missing, "impl/"+f)
		}
	}
	if len(missing) == 0 {
		return nil
	}
	fmt.Fprintf(os.Stderr,
		"三条语言实现不在 main 上（main 只保留仓库根 Maven 工程），缺 %d 个前置文件。\n", len(missing))
	for _, m := range missing {
		fmt.Fprintf(os.Stderr, "  缺: %s\n", m)
	}
	fmt.Fprintf(os.Stderr, "它们整体维护在 %s 分支：git checkout %s 再跑。\n",
		previewBranch, previewBranch)
	return errNotApplicable
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
