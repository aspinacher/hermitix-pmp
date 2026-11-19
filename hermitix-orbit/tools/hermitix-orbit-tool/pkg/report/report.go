// Package report 生成 PASS/FAIL 风格的检查清单。
//
// 统一各任务（compliance / coverage / api_smoke…）的输出面孔：CI 日志因此长期一致，
// 也让人一眼能扫出哪几项没过。
package report

import "fmt"

// Result 是一条检查结果。
type Result struct {
	Name   string
	Passed bool
	Detail string
}

// Check 快速构造一条结果。
func Check(name string, passed bool, detail string) Result {
	return Result{Name: name, Passed: passed, Detail: detail}
}

// Summary 打印全部结果，返回未通过条数（0 表示全过，可直接作进程退出码参考）。
func Summary(results []Result) int {
	failed := 0
	width := 0
	for _, r := range results {
		if len(r.Name) > width {
			width = len(r.Name)
		}
	}
	for _, r := range results {
		mark := "PASS"
		if !r.Passed {
			mark = "FAIL"
			failed++
		}
		fmt.Printf("  [%s] %-*s  %s\n", mark, width, r.Name, r.Detail)
	}
	fmt.Println()
	if failed == 0 {
		fmt.Printf("[info] 通过 %d/%d\n", len(results), len(results))
	} else {
		fmt.Printf("[fail] %d 项未通过\n", failed)
	}
	return failed
}

// Header 打印分节标题。
func Header(title string) {
	fmt.Printf("\n=== %s ===\n", title)
}

// Info 打印普通信息。
func Info(format string, args ...any) {
	fmt.Printf("[info] "+format+"\n", args...)
}

// Fail 打印错误信息到标准错误。
func Fail(format string, args ...any) {
	fmt.Printf("[fail] "+format+"\n", args...)
}
