//go:build !windows

package proc

import "os"
import "strconv"

// envLimitMB 读 HERMITSIM_MEM_LIMIT_MB(非 Windows 侧共用)。
func envLimitMB() int {
	if v := os.Getenv("HERMITSIM_MEM_LIMIT_MB"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return 0
}
