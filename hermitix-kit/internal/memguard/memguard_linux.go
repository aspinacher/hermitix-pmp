//go:build linux

package memguard

import (
	"fmt"
	"os"
	"strings"
)

// freeMemMB 读 /proc/meminfo 的 MemAvailable(Linux 3.14+,已扣可回收页)。
func freeMemMB() (uint64, error) {
	data, err := os.ReadFile("/proc/meminfo")
	if err != nil {
		return 0, err
	}
	for _, line := range strings.Split(string(data), "\n") {
		if strings.HasPrefix(line, "MemAvailable:") {
			fields := strings.Fields(line)
			if len(fields) < 2 {
				return 0, fmt.Errorf("/proc/meminfo MemAvailable 格式异常:%q", line)
			}
			var kb uint64
			if _, err := fmt.Sscanf(fields[1], "%d", &kb); err != nil {
				return 0, fmt.Errorf("/proc/meminfo MemAvailable %q 不是整数:%w", fields[1], err)
			}
			return kb / 1024, nil
		}
	}
	return 0, fmt.Errorf("/proc/meminfo 里没有 MemAvailable 行")
}
