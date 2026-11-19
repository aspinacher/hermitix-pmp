// hx-edit 结构化文件编辑器：从 JSON 规格文件读取编辑操作并逐一**验证式**执行。
//
// 为什么存在：交互工具通道不稳 + 中文经命令行参数会被 GBK 损耗（实测两次
// 静默写坏文件），而用 shell 拼接命令本身又会吞掉引号（同样实测踩过）。
// 本工具的解法：**规格写在 JSON 文件里**（非 ASCII 一律 \uXXXX，encoding/json
// 原生解码），执行逻辑全在 Go 内，不经过任何 shell 参数解析。
//
// 用法：hx-edit apply <spec.json>
//
// 规格（JSON 数组）：
//
//	[{"op":"replace","file":"...","find":"...","replace":"...","expect":1},
//	 {"op":"append","file":"...","text":"..."},
//	 {"op":"verify","file":"...","contains":"..."}]
//
// replace：find 必须命中；给了 expect 则命中次数必须相等，否则该文件不改动。
// append：追加到文末（文件不存在则创建）；text 里 \n 会按目标文件行尾风格对齐。
// verify：文件必须含 contains，否则失败。
// 对 CRLF 文件自动把规格里的 \n 对齐为 \r\n 再匹配（find/replace/text 同时对齐）。
// 任一操作失败即停止并以退出码 2 结束（已完成的操作不回滚——每个操作自身带验证）。
package main

import (
	"encoding/json"
	"fmt"
	"os"
	"strings"
)

type editOp struct {
	Op       string `json:"op"`
	File     string `json:"file"`
	Find     string `json:"find"`
	Replace  string `json:"replace"`
	Text     string `json:"text"`
	Contains string `json:"contains"`
	Expect   *int   `json:"expect"`
}

func main() {
	os.Exit(run(os.Args[1:]))
}

// run 与 main 共用入口；参数是已切好的 argv（测试直接调用它）。
func run(args []string) int {
	if len(args) != 2 || args[0] != "apply" {
		fmt.Fprintln(os.Stderr, "用法: hx-edit apply <spec.json>")
		return 2
	}
	spec, err := os.ReadFile(args[1])
	if err != nil {
		fmt.Fprintln(os.Stderr, "无法读规格：", err)
		return 2
	}
	var ops []editOp
	if err := json.Unmarshal(spec, &ops); err != nil {
		fmt.Fprintln(os.Stderr, "规格不是合法 JSON 数组：", err)
		return 2
	}
	for i, op := range ops {
		if msg := apply(op); msg != "" {
			fmt.Fprintf(os.Stderr, "操作 %d 失败：%s\n", i+1, msg)
			return 2
		}
		fmt.Printf("OK %d %s %s\n", i+1, op.Op, op.File)
	}
	return 0
}

func apply(op editOp) string {
	switch op.Op {
	case "replace":
		return applyReplace(op)
	case "append":
		return applyAppend(op)
	case "verify":
		return applyVerify(op)
	default:
		return "未知操作：" + op.Op
	}
}

func applyReplace(op editOp) string {
	if op.File == "" || op.Find == "" {
		return "replace 缺 file/find"
	}
	data, err := os.ReadFile(op.File)
	if err != nil {
		return "无法读 " + op.File + "：" + err.Error()
	}
	content := string(data)
	aligned := alignNewlines(content, op.Find, op.Replace)
	find, replace := aligned[0], aligned[1]
	count := strings.Count(content, find)
	if count == 0 {
		return "未命中（0 处），文件未改动：" + op.File
	}
	if op.Expect != nil && count != *op.Expect {
		return fmt.Sprintf("命中 %d 处与期望 %d 不符，文件未改动：%s", count, *op.Expect, op.File)
	}
	if err := os.WriteFile(op.File,
		[]byte(strings.ReplaceAll(content, find, replace)), 0o644); err != nil {
		return "写回失败：" + err.Error()
	}
	return ""
}

func applyAppend(op editOp) string {
	if op.File == "" {
		return "append 缺 file"
	}
	f, err := os.OpenFile(op.File, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		return "无法打开 " + op.File + "：" + err.Error()
	}
	defer f.Close()
	if _, err := f.WriteString(op.Text); err != nil {
		return "追加失败：" + err.Error()
	}
	return ""
}

func applyVerify(op editOp) string {
	data, err := os.ReadFile(op.File)
	if err != nil {
		return "无法读 " + op.File + "：" + err.Error()
	}
	if !strings.Contains(string(data), op.Contains) {
		return "验证失败（不含目标文本）：" + op.File
	}
	return ""
}

// alignNewlines：CRLF 文件把规格里的 \n 对齐为 \r\n（保持文件行尾风格，
// 免得文本模式写回把 LF 全变成 CRLF——CLAUDE.md 坑 7）。
func alignNewlines(content string, parts ...string) []string {
	out := make([]string, len(parts))
	crlf := strings.Contains(content, "\r\n")
	for i, p := range parts {
		if crlf {
			out[i] = strings.ReplaceAll(p, "\n", "\r\n")
		} else {
			out[i] = p
		}
	}
	return out
}
