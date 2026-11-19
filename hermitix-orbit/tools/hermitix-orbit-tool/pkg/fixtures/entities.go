package fixtures

import (
	"os"
	"path/filepath"
	"strings"
)

// Entities 是 entities.yaml 的形状：模块 → 字段 → 值。
//
// entities.yaml 是**纯两级** `模块.字段: 值`（少数字段值是行内 map，如
// `box: {x: 40, y: 60}`，这里原样保留字符串，由调用方按需解析），
// 故用一个极简解析器即可，不必引 YAML 库。
//
// 键统一为 "模块.字段"（如 "defect.title"），便于代码里一处查到底。
type Entities map[string]string

// LoadEntities 载入 entities.yaml。文件不存在返回空 map（不报错）。
func LoadEntities(dir string) (Entities, error) {
	if dir == "" {
		dir = filepath.Join("tools", "fixtures")
	}
	path := filepath.Join(dir, "entities.yaml")
	text, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return Entities{}, nil
		}
		return nil, err
	}
	return parseEntities(string(text)), nil
}

// parseEntities 解析两级 YAML：模块（无缩进）→ 字段（有缩进）。
func parseEntities(text string) Entities {
	out := Entities{}
	section := ""
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimRight(raw, "\r")
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "#") {
			continue
		}
		// 列表项：entities.yaml 不用列表，出现即跳过（防御）
		if strings.HasPrefix(trimmed, "- ") {
			continue
		}
		key, value, ok := splitKV(trimmed)
		if !ok {
			continue
		}
		if !strings.HasPrefix(line, " ") && !strings.HasPrefix(line, "\t") {
			// 顶层模块名（值通常为空）
			section = key
			continue
		}
		if section == "" {
			continue
		}
		out[section+"."+key] = value
	}
	return out
}

// Get 取 "模块.字段"；找不到返回空串。
func (e Entities) Get(key string) string {
	return e[key]
}

// Has 判断键是否存在。
func (e Entities) Has(key string) bool {
	_, ok := e[key]
	return ok
}
