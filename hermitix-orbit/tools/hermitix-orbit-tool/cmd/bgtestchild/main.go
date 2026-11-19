// Command bgtestchild 是 bg 包的**测试替身**：一个独立的小程序，
// 用来当「后台任务的子进程」——它认 bg 的状态约定（读环境变量、退出前写退出码）。
//
// 为什么要有它：bg 的退出码约定是「**子进程自己**在退出前把退出码写进状态文件」。
// 工具的主程序就是这么做的（见 cmd/hermitix-orbit-tool/main.go）。但测试若拿
// **测试二进制自己**当子进程，那个二进制会把参数当成「测试名过滤器」又跑一遍
// 匹配用例 → 指数级增殖（实测一次跑出 14 万个临时目录，C 盘被塞满、JVM 起不来）。
//
// 故用**独立程序**当子进程：它不认测试名、不会递归；退出码也由它按约定写回。
//
// 用法：bgtestchild <退出码> [要睡的秒数]
//   退出码写进环境变量 HERMITIX_BG_STATUS 指向的文件（若该变量存在）。
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"hermitix-orbit/tool/pkg/bg"
)

func main() {
	code := 0
	if len(os.Args) > 1 {
		if n, err := strconv.Atoi(os.Args[1]); err == nil {
			code = n
		}
	}
	// 睡一会儿：用来测「还在跑」与「被强杀」。
	if len(os.Args) > 2 {
		if secs, err := strconv.Atoi(os.Args[2]); err == nil && secs > 0 {
			time.Sleep(time.Duration(secs) * time.Second)
		}
	}
	// 退出码写进状态文件（约定见 pkg/bg）。
	if path := os.Getenv(bg.StatusEnvVar); path != "" {
		_ = bg.WriteExit(path, code)
	}
	fmt.Printf("bgtestchild exit=%d\n", code)
	os.Exit(code)
}
