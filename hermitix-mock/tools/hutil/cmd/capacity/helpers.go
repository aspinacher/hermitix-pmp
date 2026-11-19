package capacity

import (
	"strconv"
	"strings"
)

func trim(s, prefix string) string { return strings.TrimPrefix(s, prefix) }

// atoiStrict 严格整数解析（不接受 "1.5" / "abc"）。
//
// 刻意不复用 Go 默认的宽松行为：容量算的是并发数，把 "1.5" 悄悄截成 1
// 会让用户照着错的并发去配压测。
func atoiStrict(s string) (int, error) {
	return strconv.Atoi(strings.TrimSpace(s))
}

// parseFloatStrict 严格浮点解析（--tps 可能是 20070.7 这类）。
func parseFloatStrict(s string) (float64, error) {
	return strconv.ParseFloat(strings.TrimSpace(s), 64)
}
