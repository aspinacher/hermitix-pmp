// Package testreport 单测报告汇总（配套工具）：扫 surefire 报告目录，
// 输出用例总数与失败/错误清单（UTF-8 直读直出）。
//
// 背景（2026-11-12）：全量单测排查失败时反复用 shell 单行命令读 surefire 文本，
// 编码/转义/截断连环踩坑（中文乱码、正则截断、管道吞输出）。固化成 Go 子命令后：
// hutil test-report 一条命令出结果，hutil test-stable 连续多轮验证稳定。
//
// 退出码 0 = 全绿；1 = 有失败/错误或读不到报告。
package testreport

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"

	"hermitix/hutil/internal/paths"
)

var runLineRe = regexp.MustCompile(`Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)`)

type report struct {
	file                             string
	tests, failures, errors, skipped int
	methods                          []string // 失败/错误的用例行
	messages                         []string // 断言/异常摘要行
}

func Run(_ []string) int {
	dir := paths.Join(paths.JavaDir, "target", "surefire-reports")
	entries, err := os.ReadDir(dir)
	if err != nil {
		fmt.Println("读不到 surefire 报告目录（先跑 hutil build test）:", dir)
		return 1
	}

	var reports []report
	total, failures, errors := 0, 0, 0
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".txt") {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(dir, e.Name()))
		if err != nil {
			continue
		}
		text := string(raw)
		m := runLineRe.FindStringSubmatch(text)
		if m == nil {
			continue
		}
		r := report{file: e.Name()}
		r.tests, _ = strconv.Atoi(m[1])
		r.failures, _ = strconv.Atoi(m[2])
		r.errors, _ = strconv.Atoi(m[3])
		if r.failures > 0 || r.errors > 0 {
			r.methods, r.messages = failureDetails(text)
		}
		total += r.tests
		failures += r.failures
		errors += r.errors
		reports = append(reports, r)
	}
	sort.Slice(reports, func(i, j int) bool { return reports[i].file < reports[j].file })

	fmt.Printf("== 单测报告汇总（%d 个测试类）==\n", len(reports))
	fmt.Printf("用例总数 %d | 失败 %d | 错误 %d\n", total, failures, errors)
	if failures == 0 && errors == 0 {
		fmt.Println("全绿")
		return 0
	}
	for _, r := range reports {
		if r.failures == 0 && r.errors == 0 {
			continue
		}
		fmt.Println("--", r.file)
		for _, m := range r.methods {
			fmt.Println("  ", m)
		}
		for _, msg := range r.messages {
			fmt.Println("  ", msg)
		}
	}
	return 1
}

// 从报告文本提取失败用例行与断言/异常摘要（跳过堆栈行）。
func failureDetails(text string) (methods, messages []string) {
	lines := strings.Split(text, "\n")
	expectDetail := false
	for _, line := range lines {
		t := strings.TrimRight(line, "\r")
		if strings.Contains(t, "<<< FAILURE!") || strings.Contains(t, "<<< ERROR!") {
			if i := strings.Index(t, " -- Time elapsed"); i >= 0 {
				t = strings.TrimSpace(t[:i])
			}
			methods = append(methods, t)
			expectDetail = true
			continue
		}
		if !expectDetail || strings.HasPrefix(t, "\tat ") || strings.TrimSpace(t) == "" {
			continue
		}
		// 断言/异常摘要行（首条即足够定位；后续堆栈跳过）
		if strings.Contains(t, "Error") || strings.Contains(t, "Exception") || strings.HasPrefix(t, "com.") {
			if len(t) > 240 {
				t = t[:240] + "…"
			}
			messages = append(messages, t)
			expectDetail = false
		}
	}
	return methods, messages
}
