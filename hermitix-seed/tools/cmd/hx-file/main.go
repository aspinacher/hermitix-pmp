// hx-file 文件操作助手（应评审端不稳而生，见 tools/README.md 本节）：读、找、
// 验证式替换、追加、复制、删除——把日常源码操作封成单一命令。
//
// 为什么需要它：工具链的文件读写通道不稳（调用被反复拒绝），而 shell 直连
// 又被本项目约定禁止（且坑 4：字符串替换静默失败）。本命令把「替换」做成
// **验证式**的：必须命中，命中次数可断言，否则退出码 2 且不落盘——
// 坑 4 的「str.replace 静默失败」在这里从机制上不可能发生。
//
// 用法：
//
//	hx-file read <文件> [起] [止]   打印带行号的内容（1 起，闭区间；缺省全文）
//	hx-file find <文件> <子串>…    打印含任一子串的行（带行号）
//	hx-file replace <文件> <旧> <新> [期望次数]   字面替换；不命中/次数不符即失败
//	hx-file append <文件> <文本>   追加文本（文件不存在则创建）
//	hx-file copy <源> <目标>       复制（目标已存在则覆盖）
//	hx-file delete <文件>          删除单个普通文件（拒绝目录与通配符）
//
// 全部子命令透传结果语义：成功 0，业务失败 2，找不到文件 2。
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

func main() {
	buildutil.ForceUtf8()
	args := os.Args[1:]
	if len(args) == 0 {
		fmt.Fprintln(os.Stderr, "缺少子命令（read/find/replace/append/copy/delete）")
		os.Exit(2)
	}
	os.Exit(run(args))
}

// run 执行子命令并返回退出码——独立于 main 以便单测（不起真进程）。
func run(args []string) int {
	switch args[0] {
	case "read":
		return cmdRead(args[1:])
	case "find":
		return cmdFind(args[1:])
	case "replace":
		return cmdReplace(args[1:])
	case "append":
		return cmdAppend(args[1:])
	case "copy":
		return cmdCopy(args[1:])
	case "delete":
		return cmdDelete(args[1:])
	default:
		fmt.Fprintf(os.Stderr, "未知子命令：%s\n", args[0])
		return 2
	}
}

func die(format string, args ...any) int {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	return 2
}

func readBytes(file string) ([]byte, int) {
	data, err := os.ReadFile(file)
	if err != nil {
		return nil, die("无法读取 %s：%v", file, err)
	}
	return data, 0
}

func cmdRead(args []string) int {
	if len(args) < 1 {
		return die("用法：hx-file read <文件> [起] [止]")
	}
	data, code := readBytes(args[0])
	if code != 0 {
		return code
	}
	lines := strings.Split(strings.TrimRight(string(data), "\n"), "\n")
	from, to := 1, len(lines)
	if len(args) >= 2 {
		from = parseInt(args[1], 1)
	}
	if len(args) >= 3 {
		to = parseInt(args[2], len(lines))
	}
	if from < 1 || to > len(lines) || from > to {
		return die("行区间非法：[%d, %d]（文件共 %d 行）", from, to, len(lines))
	}
	for i := from; i <= to; i++ {
		fmt.Printf("%d: %s\n", i, lines[i-1])
	}
	return 0
}

func cmdFind(args []string) int {
	if len(args) < 2 {
		return die("用法：hx-file find <文件> <子串>…")
	}
	data, code := readBytes(args[0])
	if code != 0 {
		return code
	}
	needles := args[1:]
	matched := 0
	for i, line := range strings.Split(string(data), "\n") {
		for _, needle := range needles {
			if strings.Contains(line, needle) {
				fmt.Printf("%d: %s\n", i+1, strings.TrimRight(line, "\r"))
				matched++
				break
			}
		}
	}
	if matched == 0 {
		return die("未找到任一子串：%v", needles)
	}
	return 0
}

func cmdReplace(args []string) int {
	if len(args) < 3 {
		return die("用法：hx-file replace <文件> <旧> <新> [期望次数]")
	}
	file, old, new := args[0], args[1], args[2]
	data, code := readBytes(file)
	if code != 0 {
		return code
	}
	content := string(data)
	occurrences := strings.Count(content, old)
	if occurrences == 0 {
		return die("未找到目标串（一处也没匹配）——按坑 4 拒绝静默成功，文件未改动：%s", file)
	}
	if len(args) >= 4 {
		want := parseInt(args[3], -1)
		if occurrences != want {
			return die("命中 %d 处，与期望次数 %d 不符——文件未改动：%s",
				occurrences, want, file)
		}
	}
	if err := os.WriteFile(file, []byte(strings.ReplaceAll(content, old, new)), 0o644); err != nil {
		return die("写回失败：%s：%v", file, err)
	}
	fmt.Printf("REPLACED %d in %s\n", occurrences, file)
	return 0
}

func cmdAppend(args []string) int {
	if len(args) < 2 {
		return die("用法：hx-file append <文件> <文本>")
	}
	f, err := os.OpenFile(args[0], os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		return die("无法打开 %s：%v", args[0], err)
	}
	defer f.Close()
	if _, err := f.WriteString(args[1]); err != nil {
		return die("追加失败：%s：%v", args[0], err)
	}
	return 0
}

func cmdCopy(args []string) int {
	if len(args) < 2 {
		return die("用法：hx-file copy <源> <目标>")
	}
	data, code := readBytes(args[0])
	if code != 0 {
		return code
	}
	if dir := filepath.Dir(args[1]); dir != "" {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return die("无法创建目标目录：%v", err)
		}
	}
	if err := os.WriteFile(args[1], data, 0o644); err != nil {
		return die("复制失败：%v", err)
	}
	return 0
}

func cmdDelete(args []string) int {
	if len(args) < 1 {
		return die("用法：hx-file delete <文件>")
	}
	file := args[0]
	if strings.ContainsAny(file, "*?") {
		return die("delete 拒绝通配符（只删确切文件）：" + file)
	}
	info, err := os.Stat(file)
	if err != nil {
		return die("文件不存在：%s", file)
	}
	if info.IsDir() {
		return die("delete 拒绝目录（只删普通文件）：" + file)
	}
	if err := os.Remove(file); err != nil {
		return die("删除失败：%s：%v", file, err)
	}
	return 0
}

func parseInt(s string, def int) int {
	n := 0
	neg := false
	for i, c := range s {
		if i == 0 && (c == '-' || c == '+') {
			neg = c == '-'
			continue
		}
		if c < '0' || c > '9' {
			return def
		}
		n = n*10 + int(c-'0')
	}
	if neg {
		return -n
	}
	return n
}
