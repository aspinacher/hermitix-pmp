// params 与 actions 是 projects.yml 里项目的两段可选配置:
//
//	params  项目级参数表——domain 命令的项目常量(如 mock 的 runModes/metricsPort)
//	        走配置,kit 核心只认「标量或字符串列表」的通用形状,键名由域命令解释;
//	actions 低频动作透传表——hx mock <action> 的配置化 exec 直调,
//	        低频动作不强行重写,按表直调项目内既有工具(如 mock 的 hutil)。
//
// 通用化第一原则:任何项目都能在 yml 里声明这两段,kit 核心代码零项目知识。
package config

import "fmt"

// ActionDef 一条低频动作透传定义。两种形态二选一(tool 与 cmd 恰好填一个):
//   - tool: hutil + args —— 先确保项目内 tools/hutil 的构建产物在(缺/过期则
//     go build),再直调该二进制;蓝本 hutil 的零散子命令全部走这条,不逐个迁 hx;
//   - cmd —— 任意命令直调(exec,工作目录 = 项目根),适配非 hutil 工具。
type ActionDef struct {
	Name string   // 动作名(hx mock <name>)
	Desc string   // 一句话说明(hx mock 无参总览展示)
	Tool string   // "hutil" 或空
	Args []string // tool 形态的固定参数(hutil 子命令名等)
	Cmd  []string // cmd 形态的完整命令(首元素是可执行名)
}

// parseParams 解析 params: 段(映射:参数名 → 标量或字符串列表)。
func parseParams(field string, raw any) (map[string]any, error) {
	pm, ok := raw.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是映射(参数名: 标量或字符串列表)", field)
	}
	out := make(map[string]any, len(pm))
	for _, key := range sortedKeys(pm) {
		switch pm[key].(type) {
		case string:
			out[key] = pm[key]
		case []any:
			list, err := toStrList(pm[key], field+"."+key)
			if err != nil {
				return nil, err
			}
			out[key] = list
		default:
			return nil, fmt.Errorf("%s.%s: 只支持标量或字符串列表(不支持嵌套映射)", field, key)
		}
	}
	return out, nil
}

// parseActions 解析 actions: 段(列表,每项一个透传动作)。
func parseActions(field string, raw any) ([]ActionDef, error) {
	items, ok := raw.([]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是列表(每项一个动作)", field)
	}
	seen := map[string]bool{}
	out := make([]ActionDef, 0, len(items))
	for i, it := range items {
		item := fmt.Sprintf("%s[%d]", field, i)
		pm, ok := it.(map[string]any)
		if !ok {
			return nil, fmt.Errorf("%s: 必须是映射", item)
		}
		a := ActionDef{}
		for _, key := range sortedKeys(pm) {
			var err error
			switch key {
			case "name":
				a.Name, err = toStr(pm[key], item+".name")
			case "desc":
				a.Desc, err = toStr(pm[key], item+".desc")
			case "tool":
				a.Tool, err = toStr(pm[key], item+".tool")
			case "args":
				a.Args, err = toStrList(pm[key], item+".args")
			case "cmd":
				a.Cmd, err = toStrList(pm[key], item+".cmd")
			default:
				return nil, fmt.Errorf("%s: 未知键 %q(允许:name, desc, tool, args, cmd)", item, key)
			}
			if err != nil {
				return nil, err
			}
		}
		if a.Name == "" {
			return nil, fmt.Errorf("%s: 缺少 name", item)
		}
		if (a.Tool == "") == (len(a.Cmd) == 0) {
			return nil, fmt.Errorf("%s: tool 与 cmd 恰好填一个(tool=hutil 配 args;或 cmd 整条直调)", item)
		}
		if a.Tool != "" && a.Tool != "hutil" {
			return nil, fmt.Errorf("%s: tool 目前只支持 hutil(得到 %q)", item, a.Tool)
		}
		if seen[a.Name] {
			return nil, fmt.Errorf("%s: 动作名重复:%s", field, a.Name)
		}
		seen[a.Name] = true
		out = append(out, a)
	}
	return out, nil
}

// ParamStr 取标量参数;不存在返回 ("", false)。
func (p *Project) ParamStr(key string) (string, bool) {
	if p.Params == nil {
		return "", false
	}
	s, ok := p.Params[key].(string)
	return s, ok
}

// ParamList 取字符串列表参数;不存在返回 (nil, false)。
func (p *Project) ParamList(key string) ([]string, bool) {
	if p.Params == nil {
		return nil, false
	}
	list, ok := p.Params[key].([]string)
	return list, ok
}

// Action 按名取透传动作定义;不存在返回 nil。
func (p *Project) Action(name string) *ActionDef {
	for i := range p.Actions {
		if p.Actions[i].Name == name {
			return &p.Actions[i]
		}
	}
	return nil
}
