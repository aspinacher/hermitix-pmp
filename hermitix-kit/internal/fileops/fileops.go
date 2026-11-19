// Package fileops hx file 的纯逻辑层:读/找/验证式替换/追加/复制/删除。
// 蓝本 hermitix-seed tools/cmd/hx-file(应「评审端文件读写通道不稳」而生):
// 替换做成【验证式】——必须命中、命中次数可断言,否则报错且不落盘,
// 「str.replace 静默失败」这类事故在机制上不可能发生。
// 业务失败一律返回错误,由命令层统一映射退出码 2(蓝本契约:成功 0,业务失败 2)。
package fileops

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// Line 一条带行号的文本行(1 起始)。
type Line struct {
	Num  int
	Text string
}

// ReadRange 读取 [from, to] 闭区间(1 起始)的行;from/to 非法时报错。
func ReadRange(path string, from, to int) ([]Line, error) {
	lines, err := readLines(path)
	if err != nil {
		return nil, err
	}
	if to <= 0 {
		to = len(lines) // 止行缺省(0/负)= 到文件尾
	}
	if from < 1 || to > len(lines) || from > to {
		return nil, fmt.Errorf("行区间非法:[%d, %d](文件共 %d 行)", from, to, len(lines))
	}
	out := make([]Line, 0, to-from+1)
	for i := from; i <= to; i++ {
		out = append(out, Line{Num: i, Text: lines[i-1]})
	}
	return out, nil
}

// Find 返回含任一子串的行;一个都没有时报错(找到 0 条对「找」这个动作就是失败)。
func Find(path string, needles []string) ([]Line, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("无法读取 %s:%w", path, err)
	}
	var out []Line
	for i, line := range strings.Split(string(data), "\n") {
		for _, n := range needles {
			if strings.Contains(line, n) {
				out = append(out, Line{Num: i + 1, Text: strings.TrimRight(line, "\r")})
				break
			}
		}
	}
	if len(out) == 0 {
		return nil, fmt.Errorf("未找到任一子串:%v", needles)
	}
	return out, nil
}

// Replace 验证式字面替换:old 必须命中;want 非 nil 时命中数必须等于 *want。
// 不命中/次数不符 → 返回错误且【不写文件】;成功返回命中数。
func Replace(path, old, neu string, want *int) (int, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return 0, fmt.Errorf("无法读取 %s:%w", path, err)
	}
	content := string(data)
	count := strings.Count(content, old)
	if count == 0 {
		return 0, fmt.Errorf("未找到目标串(一处也没匹配)——拒绝静默成功,文件未改动:%s", path)
	}
	if want != nil && count != *want {
		return 0, fmt.Errorf("命中 %d 处,与期望次数 %d 不符——文件未改动:%s", count, *want, path)
	}
	if err := os.WriteFile(path, []byte(strings.ReplaceAll(content, old, neu)), 0o644); err != nil {
		return 0, fmt.Errorf("写回失败:%s:%w", path, err)
	}
	return count, nil
}

// Append 追加文本;文件不存在则创建。
func Append(path, text string) error {
	f, err := os.OpenFile(path, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		return fmt.Errorf("无法打开 %s:%w", path, err)
	}
	defer f.Close()
	if _, err := f.WriteString(text); err != nil {
		return fmt.Errorf("追加失败:%s:%w", path, err)
	}
	return nil
}

// Copy 复制单个文件;目标目录不存在自动创建,目标已存在则覆盖。
func Copy(src, dst string) error {
	data, err := os.ReadFile(src)
	if err != nil {
		return fmt.Errorf("无法读取 %s:%w", src, err)
	}
	if dir := filepath.Dir(dst); dir != "" {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return fmt.Errorf("无法创建目标目录:%w", err)
		}
	}
	if err := os.WriteFile(dst, data, 0o644); err != nil {
		return fmt.Errorf("复制失败:%w", err)
	}
	return nil
}

// Delete 删除单个普通文件;拒绝通配符与目录(只删确切文件,防手滑扩大伤害面)。
func Delete(path string) error {
	if strings.ContainsAny(path, "*?") {
		return fmt.Errorf("delete 拒绝通配符(只删确切文件):%s", path)
	}
	info, err := os.Stat(path)
	if err != nil {
		return fmt.Errorf("文件不存在:%s", path)
	}
	if info.IsDir() {
		return fmt.Errorf("delete 拒绝目录(只删普通文件):%s", path)
	}
	if err := os.Remove(path); err != nil {
		return fmt.Errorf("删除失败:%s:%w", path, err)
	}
	return nil
}

// readLines 读全文并按 \n 切行(与蓝本同口径:先去掉结尾换行再切)。
func readLines(path string) ([]string, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("无法读取 %s:%w", path, err)
	}
	return strings.Split(strings.TrimRight(string(data), "\n"), "\n"), nil
}
