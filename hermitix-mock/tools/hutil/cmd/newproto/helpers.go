package newproto

import (
	"os"
	"regexp"
	"strings"

	"hermitix/hutil/internal/paths"
)

// pkg 模式名 → 包名：httpServer → http；带不出 "Server" 后缀时原样返回。
func pkg(proto string) string {
	if strings.HasSuffix(proto, "Server") {
		return strings.TrimSuffix(proto, "Server")
	}
	return proto
}

// upper 首字母大写（httpServer → HttpServer、http → Http）。
func upper(s string) string {
	if s == "" {
		return s
	}
	return strings.ToUpper(s[:1]) + s[1:]
}

func containsInt(list []int, want int) bool {
	for _, v := range list {
		if v == want {
			return true
		}
	}
	return false
}

// existsAny 路径可用：文件存在，或目录非空。
// （目录判"非空"是因为测试目录允许持续增删文件，判"存在"会因空目录误报。）
func existsAny(p string) bool {
	fi, err := os.Stat(p)
	if err != nil {
		return false
	}
	if !fi.IsDir() {
		return true
	}
	ents, err := os.ReadDir(p)
	return err == nil && len(ents) > 0
}

// modesReFull 匹配 MODES 清单里含指定模式名的字面量。
//
// 为什么要**内容级**校验而不是"文件存在就行"：加新模式时常见的是"文件都在、
// switch 也写了，唯独忘了把模式加进 MODES"——那样启动时 --mode= 会直接失败，
// 而纯存在性检查会 PASS。这正是本守卫存在的理由。
func regexpMatchModes(content, proto string) bool {
	for _, m := range regexp.MustCompile(`List\.of\(([^)]*)\)`).FindAllStringSubmatch(content, -1) {
		if strings.Contains(m[1], `"`+proto+`"`) {
			return true
		}
	}
	return false
}

var _ = paths.Join
