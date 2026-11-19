// Package teststable 连续 N 轮跑全量单测：验证「间歇失败」是否已修复——
// 任一轮失败立即停止并输出失败报告汇总（hutil test-report 的解析逻辑）。
//
// 用法: hutil test-stable [-n 轮数] [-t 测试类]
//
//	-n 轮数：连续跑的轮数（缺省 3；每轮即 hutil build test 的完整流程）
//	-t 测试类：透传给 hutil build test 的类名过滤（缺省空=全量）
//
// 未识别的参数会告警而非静默吞掉——静默吞曾让「以为只跑一类」的调用
// 白跑全量 3 轮（2026-11-17 实测 236s 的教训）。
package teststable

import (
	"fmt"
	"os"
	"os/exec"
	"strconv"
	"strings"

	"hermitix/hutil/cmd/testreport"
)

/** 解析 test-stable 自己的参数；未知参数收集到 unknown 供告警（不参与执行）。 */
func parseArgs(args []string) (n int, t string, unknown []string) {
	n = 3
	for i := 0; i < len(args); i++ {
		switch args[i] {
		case "-n":
			if i+1 < len(args) {
				if v, err := strconv.Atoi(args[i+1]); err == nil && v > 0 {
					n = v
				}
				i++
			}
		case "-t":
			if i+1 < len(args) {
				t = args[i+1]
				i++
			}
		default:
			unknown = append(unknown, args[i])
		}
	}
	return n, t, unknown
}

func Run(args []string) int {
	n, t, unknown := parseArgs(args)
	for _, u := range unknown {
		fmt.Printf("!! 未识别的参数 %q 已忽略（test-stable 只支持 -n / -t）\n", u)
	}

	self, err := os.Executable()
	if err != nil {
		fmt.Println("取可执行路径失败:", err)
		return 1
	}
	inner := []string{"build", "test"}
	if t != "" {
		inner = append(inner, "-t", t)
	}
	for r := 1; r <= n; r++ {
		fmt.Printf("== test-stable 第 %d/%d 轮 ==\n", r, n)
		cmd := exec.Command(self, inner...)
		cmd.Stdout = os.Stdout
		cmd.Stderr = os.Stderr
		if err := cmd.Run(); err != nil {
			fmt.Printf("!! 第 %d/%d 轮失败——失败明细：\n", r, n)
			testreport.Run(nil)
			return 1
		}
	}
	fmt.Printf("test-stable：%d 轮全绿\n", n)
	return 0
}

// 供 main.go 的帮助文本用（如有）。
func Usage() string {
	return strings.TrimSpace("hutil test-stable [-n 轮数] [-t 测试类]\n")
}
