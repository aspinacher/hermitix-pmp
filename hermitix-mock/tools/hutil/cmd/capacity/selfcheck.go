package capacity

import (
	"fmt"
	"io"
)

// selfCase 一条实测对拍数据（取自《04》§3.4 的 4C8G 容器化扫描，split 口径、零错误档）。
type selfCase struct {
	tps         float64
	delayMs     int
	jitterMs    int
	scope, impl string
	wantConc    int
	tolerance   float64 // 百分比
}

// selfCases 客户端 TPS 与并发严格满足 Little 定律的实测档。
//
// 这些数字是**回归护栏**：若它们挂了，说明 overheadMs 的标定与实现脱节了
// （Python 版曾把 samebox 的 10ms 误用到 split，正是这类错）。
var selfCases = []selfCase{
	{2048.0, 500, 0, "split", "java", 1024, 1.0},
	{20070.7, 50, 0, "split", "java", 1024, 1.0},
	{10165.4, 100, 0, "split", "java", 1024, 1.0},
	{5120.0, 200, 0, "split", "java", 1024, 1.0},
	{19964.6, 50, 0, "split", "go", 1024, 1.0},
}

// SelfCheck 用实测数据对拍计算口径。返回 0=全部吻合 / 1=有偏差。
func SelfCheck(w io.Writer) int {
	bad := 0
	for _, c := range selfCases {
		got, err := ConcurrencyFor(c.tps, c.delayMs, c.jitterMs, c.scope, c.impl)
		if err != nil {
			fmt.Fprintf(w, "  FAIL %v\n", err)
			bad++
			continue
		}
		off := abs(got-float64(c.wantConc)) / float64(c.wantConc) * 100
		flag := "OK  "
		if off > c.tolerance {
			flag = "FAIL"
			bad++
		}
		fmt.Fprintf(w, "  %s tps=%-9.1f delay=%-4d %s/%s -> 并发 %.0f（期望 %d，偏差 %.2f%%）\n",
			flag, c.tps, c.delayMs, c.scope, c.impl, got, c.wantConc, off)
	}
	if bad > 0 {
		fmt.Fprintf(w, "自检未通过 %d 条\n", bad)
		return 1
	}
	fmt.Fprintf(w, "自检通过：%d 条实测口径全部吻合（Little 定律）\n", len(selfCases))
	return 0
}

func abs(f float64) float64 {
	if f < 0 {
		return -f
	}
	return f
}
