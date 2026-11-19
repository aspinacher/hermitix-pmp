// Command hutil 是 Hermitix 的 Go 侧工具总入口：一个二进制 + 子命令。
//
// 为什么单二进制：26 个独立 main 会重复 26 份启动样板（UTF-8、路径解析、退出码），
// 而样板恰是本项目反复栽过的地方（Python build.py 就栽过两处：用了不存在的
// argparse 私有属性、return 被 sys.exit 吞掉）。集中一处，修一次全生效。
//
// 用法: hutil <子命令> [参数...]
package main

import (
	"fmt"
	"os"

	"hermitix/hutil/cmd/build"
	"hermitix/hutil/cmd/capacity"
	"hermitix/hutil/cmd/checkall"
	"hermitix/hutil/cmd/checklang"
	"hermitix/hutil/cmd/containerperf"
	"hermitix/hutil/cmd/cov"
	"hermitix/hutil/cmd/dist"
	"hermitix/hutil/cmd/docs"
	"hermitix/hutil/cmd/e2eext"
	"hermitix/hutil/cmd/e2elangstub"
	"hermitix/hutil/cmd/e2esmoke"
	"hermitix/hutil/cmd/gendecl"
	"hermitix/hutil/cmd/githelper"
	"hermitix/hutil/cmd/loadtest"
	"hermitix/hutil/cmd/newproto"
	"hermitix/hutil/cmd/packaging"
	"hermitix/hutil/cmd/paritycheck"
	"hermitix/hutil/cmd/renameproject"
	"hermitix/hutil/cmd/restartcheck"
	"hermitix/hutil/cmd/run"
	"hermitix/hutil/cmd/testreport"
	"hermitix/hutil/cmd/teststable"
	"hermitix/hutil/cmd/tmpclean"
)

// 子命令表：新工具在这里加一行即可（usage 与分发表同源，不会漂）。
var subcommands = map[string]func([]string) int{
	"container-perf": containerperf.Run,
	"build":          build.Run,
	"capacity":       capacity.Run,
	"check-all":      checkall.Run,
	"check-lang":     checklang.Run,
	"e2e-smoke":      e2esmoke.Run,
	"e2e-ext":        e2eext.Run,
	"gendecl":        gendecl.Run,
	"git":            githelper.Run,
	"e2e-lang-stub":  e2elangstub.Run,
	"load-test":      loadtest.Run,
	"docs":           docs.Run,
	"new-protocol":   newproto.Run,
	"packaging":      packaging.Run,
	"parity-check":   paritycheck.Run,
	"rename":         renameproject.Run,
	"rename-project": renameproject.Run, // 旧名保留（同一实现）
	"restart-check":  restartcheck.Run,
	"run":            run.Run,
	"tmp-clean":      tmpclean.Run,
	"cov":            cov.Run,
	"dist":           dist.Run,
	"test-report":    testreport.Run,
	"test-stable":    teststable.Run,
}

func main() {
	if len(os.Args) < 2 {
		usage()
		os.Exit(2)
	}
	name := os.Args[1]
	switch name {
	case "-h", "--help", "help":
		usage()
		os.Exit(0)
	}
	run, ok := subcommands[name]
	if !ok {
		fmt.Fprintf(os.Stderr, "未知子命令: %s\n\n", name)
		usage()
		os.Exit(2)
	}
	os.Exit(run(os.Args[2:]))
}

func usage() {
	fmt.Println("Hermitix 工具集（Go 版）")
	fmt.Println()
	fmt.Println("用法: hutil <子命令> [参数...]")
	fmt.Println()
	fmt.Println("子命令:")
	for _, n := range sortedNames() {
		fmt.Printf("  %-10s\n", n)
	}
	fmt.Println()
	fmt.Println("查看某子命令的用法: hutil <子命令> --help")
	fmt.Println()
	fmt.Println("（原 Python 入口 `python -m tools.build` 等已由本工具取代；")
	fmt.Println("  若手册里还见 python -m tools.*，那是待更新的旧写法。）")
}
