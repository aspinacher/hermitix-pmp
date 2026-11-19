// Package gendecl 的 CLI 入口。
package gendecl

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

// Run CLI 入口。
//
//	gendecl <records-*.jsonl> [--index N] [--out <目录>] [--name <交易名>]
//	默认取第 1 条（--index 0）；--out 默认 .tmp/gen
func Run(args []string) int {
	var recordsPath string
	index := 0
	outDir := ""
	name := ""

	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() (string, bool) {
			if i+1 < len(args) {
				i++
				return args[i], true
			}
			return "", false
		}
		switch {
		case a == "-h" || a == "--help":
			usage()
			return 0
		case a == "--index":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--index 需要一个整数")
				return 2
			}
			n, err := atoi(v)
			if err != nil {
				fmt.Fprintf(os.Stderr, "--index 参数不是整数: %s\n", v)
				return 2
			}
			index = n
		case strings.HasPrefix(a, "--index="):
			n, err := atoi(strings.TrimPrefix(a, "--index="))
			if err != nil {
				fmt.Fprintf(os.Stderr, "--index 参数不是整数\n")
				return 2
			}
			index = n
		case a == "--out":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--out 需要一个路径")
				return 2
			}
			outDir = v
		case strings.HasPrefix(a, "--out="):
			outDir = strings.TrimPrefix(a, "--out=")
		case a == "--name":
			v, ok := next()
			if !ok {
				fmt.Fprintln(os.Stderr, "--name 需要一个值")
				return 2
			}
			name = v
		case strings.HasPrefix(a, "--name="):
			name = strings.TrimPrefix(a, "--name=")
		case strings.HasPrefix(a, "-"):
			fmt.Fprintf(os.Stderr, "未知参数: %s\n\n", a)
			usage()
			return 2
		default:
			if recordsPath != "" {
				fmt.Fprintf(os.Stderr, "只接受一个录制文件（已有 %s，又来 %s）\n", recordsPath, a)
				return 2
			}
			recordsPath = a
		}
	}

	if recordsPath == "" {
		fmt.Fprintln(os.Stderr, "✗ 缺录制文件路径")
		usage()
		return 1
	}
	if name == "" {
		name = "decl"
	}

	recs, err := loadRecords(recordsPath)
	if err != nil {
		fmt.Printf("✗ 读录制文件失败: %v\n", err)
		return 1
	}
	if len(recs) == 0 {
		fmt.Printf("✗ 录制文件里没有记录: %s\n", recordsPath)
		return 1
	}
	if index < 0 || index >= len(recs) {
		fmt.Printf("✗ --index %d 越界（共 %d 条）\n", index, len(recs))
		return 1
	}

	rec := recs[index]
	tx, note := Generate(rec)

	group := rec.Group
	if group == "" {
		group = "gen"
	}
	if outDir == "" {
		outDir = filepath.Join(".tmp", "gen")
	}
	dstDir := filepath.Join(outDir, group, name)
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		fmt.Printf("✗ 建输出目录失败: %v\n", err)
		return 1
	}

	var text strings.Builder
	text.WriteString("# 由 proxyServer 录制生成（《05-声明式交易》§9 L0）——回显字段已尽量改成 ${...}\n")
	if note != "" {
		text.WriteString("# 注：" + note + "\n")
	}
	text.WriteString(EmitYAML(tx))

	out := filepath.Join(dstDir, "transaction.yaml")
	if err := os.WriteFile(out, []byte(text.String()), 0o644); err != nil {
		fmt.Printf("✗ 写文件失败: %v\n", err)
		return 1
	}
	fmt.Printf("✓ 生成 %s\n", out)
	fmt.Print(text.String())
	return 0
}

// loadRecords 读 records-*.jsonl：一行一条，**空行跳过、坏行报错**
// （静默跳过坏行会让"第 N 条"错位到别的记录上，比报错更糟）。
func loadRecords(p string) ([]Record, error) {
	raw, err := os.ReadFile(p)
	if err != nil {
		return nil, err
	}
	var recs []Record
	for i, line := range strings.Split(string(raw), "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		var r Record
		if err := json.Unmarshal([]byte(line), &r); err != nil {
			return nil, fmt.Errorf("第 %d 行不是合法 JSON: %v", i+1, err)
		}
		recs = append(recs, r)
	}
	return recs, nil
}

func atoi(s string) (int, error) {
	var n int
	_, err := fmt.Sscanf(strings.TrimSpace(s), "%d", &n)
	return n, err
}

func sortStrings(s []string) { sort.Strings(s) }

func usage() {
	fmt.Println("用法: hutil gendecl <records-*.jsonl> [--index N] [--out <目录>] [--name <交易名>]")
	fmt.Println()
	fmt.Println("  records     proxyServer 录制文件（records-*.jsonl）")
	fmt.Println("  --index N   取第 N 条（0-based，默认 0）")
	fmt.Println("  --out 目录  输出目录（默认 .tmp/gen）")
	fmt.Println("  --name 名   交易名（默认 decl）")
	fmt.Println()
	fmt.Println("生成声明式 transaction.yaml：路由 method/path + 响应 status/headers/体；")
	fmt.Println("响应里与请求同值的字符串会被改写成 ${...}（query/header/body 字段）。")
	fmt.Println("路径参数名无法从单条录制推断，保持字面并在注释里提醒手改。")
}
