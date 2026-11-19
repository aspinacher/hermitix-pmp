// tools.yml 是 hx tools list 的真实数据源(2026-11-18 起取代内置占位):
// 四项目辅助工具的迁移底账,P2 施工以它为工作清单。
// schema:顶层只允许 tools: 列表,每项 name/source(必填) + purpose/status(可选)。
package config

import "fmt"

// ToolEntry 辅助工具注册表条目。
type ToolEntry struct {
	Name    string `json:"name"`
	Source  string `json:"source"`
	Purpose string `json:"purpose"`
	Status  string `json:"status"`
}

// ParseTools 解析 tools.yml 文本;任何语法/字段错误带行号报出(与 projects.yml 同一解析器)。
func ParseTools(src string) ([]ToolEntry, error) {
	p, err := newParser(src)
	if err != nil {
		return nil, err
	}
	if len(p.lines) == 0 {
		return nil, fmt.Errorf("tools.yml 为空:至少要定义 tools")
	}
	if p.lines[0].indent != 0 {
		return nil, fmt.Errorf("第 %d 行:顶层键必须顶格(第 0 列)", p.lines[0].num)
	}
	v, err := p.parseMap(0)
	if err != nil {
		return nil, err
	}
	m, ok := v.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("顶层必须是键值映射")
	}
	if _, dup := m["tools"]; !dup {
		return nil, fmt.Errorf("顶层缺少 tools: 列表")
	}
	for _, key := range sortedKeys(m) {
		if key != "tools" {
			return nil, fmt.Errorf("未知顶层键 %q(允许:tools)", key)
		}
	}
	items, ok := m["tools"].([]any)
	if !ok {
		return nil, fmt.Errorf("tools: 必须是列表(每项一个工具条目)")
	}
	out := make([]ToolEntry, 0, len(items))
	for i, it := range items {
		item := fmt.Sprintf("tools[%d]", i)
		pm, ok := it.(map[string]any)
		if !ok {
			return nil, fmt.Errorf("%s: 必须是映射(name/source/purpose/status)", item)
		}
		e := ToolEntry{}
		for _, key := range sortedKeys(pm) {
			var err error
			switch key {
			case "name":
				e.Name, err = toStr(pm[key], item+".name")
			case "source":
				e.Source, err = toStr(pm[key], item+".source")
			case "purpose":
				e.Purpose, err = toStr(pm[key], item+".purpose")
			case "status":
				e.Status, err = toStr(pm[key], item+".status")
			default:
				return nil, fmt.Errorf("%s: 未知键 %q(允许:name, source, purpose, status)", item, key)
			}
			if err != nil {
				return nil, err
			}
		}
		if e.Name == "" || e.Source == "" {
			return nil, fmt.Errorf("%s: name 与 source 都必填", item)
		}
		out = append(out, e)
	}
	return out, nil
}
