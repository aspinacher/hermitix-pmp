package paritycheck

import (
	"errors"
	"fmt"
	"os"
)

// Run CLI 入口。
//
// 目前实现「前置检查 + 建夹具 jar」部分；三端互调（Go/Rust 客户端 + nginx）
// 尚未迁移——那需要 `impl/{go,rust,openresty}`，而它们在 `preview/multi-lang` 分支。
func Run(args []string) int {
	for _, a := range args {
		switch a {
		case "-h", "--help":
			usage()
			return 0
		default:
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		}
	}

	// **在任何副作用之前**检查前置条件
	if err := requireLangImpls(); err != nil {
		if errors.Is(err, errNotApplicable) {
			return exitNotApplicable
		}
		fmt.Fprintln(os.Stderr, err)
		return 1
	}

	fmt.Println("三条语言实现在，但三端互调尚未迁移；请用 Python 版：")
	fmt.Println("  python -m tools.dev.parity_check")
	return 1
}

func usage() {
	fmt.Println("用法: hutil parity-check")
	fmt.Println()
	fmt.Println("验三前端响应保真度：同一 jar、同一入参，Go / Rust / nginx 拿到的")
	fmt.Println("JSON 必须一致（解码后口径：键序/转义被整平，数组序不整平）。")
	fmt.Println()
	fmt.Println("需要 impl/{go,rust,openresty}（在 preview/multi-lang 分支）。")
}

const exitNotApplicable = 3
