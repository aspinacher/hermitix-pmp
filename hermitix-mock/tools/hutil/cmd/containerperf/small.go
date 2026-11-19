// Package containerperf 的公共小工具（刻意集中一处，避免每个文件各带一份 import）。
package containerperf

import (
	"encoding/json"
	"os/exec"
	"time"

	"hermitix/hutil/internal/gobuild"
)

func jsonUnmarshal(s string, v any) error { return json.Unmarshal([]byte(s), v) }

// execGo 走限并发环境（**内存护栏**：go build 默认按核数并行，峰值数 GB）。
func execGo(args ...string) *exec.Cmd {
	cmd := exec.Command("go", args...)
	cmd.Env = gobuild.Env()
	return cmd
}

func secs(f float64) time.Duration { return time.Duration(f * float64(time.Second)) }

func maxInt(a, b int) int {
	if b > a {
		return b
	}
	return a
}

func tailStr(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[len(s)-n:]
}

// cfg 命令行配置。
type cfg struct {
	delays    []int
	levels    []int
	duration  float64
	warmup    float64
	repeats   int
	probeSecs float64
	cpus      string
	memory    string
	keep      bool
}
