package e2esmoke

import (
	"fmt"
	"os"

	"hermitix/hutil/internal/proc"
)

// Run 入口：顺序跑六项，每项起真进程、验完就停。
//
// 顺序即 Python 版的顺序（输出稳定、可与历史比对）。
func Run(_ []string) int {
	// **并发闸（L4）**：冒烟要 clean+package+起六个真进程——与任何构建/打包并发会互相撕。
	releaseGate, err := proc.AcquireGate("e2e-smoke")
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	defer releaseGate()

	jar, ok := mustJar()
	if !ok {
		return 1
	}
	_ = jar

	var results []result
	fmt.Println("== 端到端冒烟（真实进程）==")

	checkHTTP(&results)
	checkMQ(&results)
	checkTCP(&results)
	checkJOB(&results)
	checkWAR(&results)
	checkPROXY(&results)
	checkFILE(&results)
	checkMQTT(&results)

	for _, r := range results {
		mark := "PASS"
		if !r.ok {
			mark = "FAIL"
		}
		info := r.info
		if len(info) > 90 {
			info = info[:90] + "…"
		}
		fmt.Printf("  %s  %s  | %s\n", mark, r.name, info)
	}

	passed := 0
	for _, r := range results {
		if r.ok {
			passed++
		}
	}
	allOK := passed == len(results)
	fmt.Printf("\n冒烟：%d/%d 通过\n", passed, len(results))

	if !allOK {
		fmt.Fprintln(os.Stderr, "\n有失败项。常见成因：")
		fmt.Fprintln(os.Stderr, "  1. 端口被别的进程占着（先看各项的『已被占用』提示）——")
		fmt.Fprintln(os.Stderr, "     占着会让断言打到旧进程上，报错具有误导性；")
		fmt.Fprintln(os.Stderr, "  2. fat jar 不是本次打的：跑 hutil build clean 再 build package；")
		fmt.Fprintln(os.Stderr, "  3. 具体日志见 .tmp/e2e-<mode>.log。")
		return 1
	}
	return 0
}
