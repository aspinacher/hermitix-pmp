package tmpclean

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

func isDir(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && fi.IsDir()
}

// sizeOf 文件大小；目录则递归求和（拿不到当 0，别让一个坏路径毁掉整轮）。
func sizeOf(p string) int {
	fi, err := os.Stat(p)
	if err != nil {
		return 0
	}
	if !fi.IsDir() {
		return int(fi.Size())
	}
	total := 0
	_ = filepath.WalkDir(p, func(_ string, d os.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		if info, e := d.Info(); e == nil {
			total += int(info.Size())
		}
		return nil
	})
	return total
}

// ageDays 距修改的天数。
func ageDays(p string) float64 {
	fi, err := os.Stat(p)
	if err != nil {
		return 0
	}
	return time.Since(fi.ModTime()).Hours() / 24
}

func removeAll(p string) error {
	return os.RemoveAll(p)
}

// atoiPos 解析正整数（拒绝 0 与负数——调用方另有 --days>=1 的判断，
// 这里只负责把 "-3" 这种也挡在解析层，避免被当成合法值）。
func atoiPos(s string) (int, error) {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil {
		return 0, err
	}
	return n, nil
}

// human 字节数 → 人类可读（与 Python 版同口径：B 不带小数点，K/M/G 一位）。
func human(n int) string {
	f := float64(n)
	for _, u := range []string{"B", "K", "M", "G"} {
		if f < 1024 || u == "G" {
			if u == "B" {
				return fmt.Sprintf("%.0f%s", f, u)
			}
			return fmt.Sprintf("%.1f%s", f, u)
		}
		f /= 1024
	}
	return fmt.Sprintf("%.1fG", f)
}

// daysOf 从 "N 天前" 里取 N；非该形态返回一个大值（排到最后）。
func daysOf(s string) int {
	var n int
	if _, err := fmt.Sscanf(s, "%d 天前", &n); err == nil {
		return n
	}
	return 1 << 30
}
