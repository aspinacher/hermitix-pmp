// run 与 smoke 是 projects.yml 里项目的两段可选配置:
//
//	run   定义「这个项目能怎么被启动」(主类/jar/是否回传目标名);
//	smoke 定义「冒烟清单」——hx seed smoke 按它逐条真跑(蓝本 hx-smoke 的命令清单进配置)。
//
// 通用化第一原则:任何项目都能在 yml 里声明这两段,kit 核心代码零项目知识。
package config

import "fmt"

// RunTarget 一个可启动目标。
type RunTarget struct {
	Name          string // 目标名(hx run --target / hx seed run 的首个参数)
	Main          string // 主类全限定名
	Jar           string // 项目 target/ 下的 jar 文件名;空 = 只支持 classpath 模式
	PrependTarget bool   // true = 把目标名作为第一个程序参数回传(多目标复用同一主类时,如 serve)
}

// SmokeSetup 冒烟前的装配动作:把项目内文件复制进冒烟工作区。
type SmokeSetup struct {
	From string // 相对项目根
	To   string // 相对冒烟工作区(目录不存在自动建)
}

// SmokeStep 一条冒烟步骤:按顺序执行 <target> <args…>。
// args 支持 {ws}/{script}/{batch}/{csv}/{fixed} 占位符,后者解析不到时整步跳过(蓝本语义)。
type SmokeStep struct {
	Name string
	Args []string
}

// SmokeServe 起真实服务探活健康端点再关闭的步骤(长驻进程不能像普通步骤那样等待)。
type SmokeServe struct {
	Port   int
	Health string // 如 /api/health
	Target string // 使用的 run 目标名,缺省 serve
	Args   []string
}

// SmokeConfig 项目冒烟方案。
type SmokeConfig struct {
	Workspace string // 相对项目根;每次冒烟前清空重建
	Target    string // 普通步骤使用的 run 目标名,缺省 cli
	Script    string // 相对工作区;{script} 占位符的取值
	Output    string // 相对工作区的产出根;{batch}/{csv}/{fixed} 在它下面找,缺省 output
	Setup     []SmokeSetup
	Steps     []SmokeStep
	Serve     *SmokeServe
}

// parseRunTargets 解析 run: 段(列表,每项一个目标)。
func parseRunTargets(field string, raw any) ([]RunTarget, error) {
	items, ok := raw.([]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是列表(每个启动目标一项)", field)
	}
	seen := map[string]bool{}
	out := make([]RunTarget, 0, len(items))
	for i, it := range items {
		item := fmt.Sprintf("%s[%d]", field, i)
		pm, ok := it.(map[string]any)
		if !ok {
			return nil, fmt.Errorf("%s: 必须是映射", item)
		}
		rt := RunTarget{}
		for _, key := range sortedKeys(pm) {
			var err error
			switch key {
			case "name":
				rt.Name, err = toStr(pm[key], item+".name")
			case "main":
				rt.Main, err = toStr(pm[key], item+".main")
			case "jar":
				rt.Jar, err = toStr(pm[key], item+".jar")
			case "prependTarget":
				rt.PrependTarget, err = toBool(pm[key], item+".prependTarget")
			default:
				return nil, fmt.Errorf("%s: 未知键 %q(允许:name, main, jar, prependTarget)", item, key)
			}
			if err != nil {
				return nil, err
			}
		}
		if rt.Name == "" {
			return nil, fmt.Errorf("%s: 缺少 name", item)
		}
		if rt.Main == "" {
			return nil, fmt.Errorf("%s: 缺少 main(主类全限定名)", item)
		}
		if seen[rt.Name] {
			return nil, fmt.Errorf("%s: 目标名重复:%s", field, rt.Name)
		}
		seen[rt.Name] = true
		out = append(out, rt)
	}
	return out, nil
}

// parseSmoke 解析 smoke: 段。
func parseSmoke(field string, raw any) (*SmokeConfig, error) {
	pm, ok := raw.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是映射", field)
	}
	cfg := &SmokeConfig{Output: "output"}
	for _, key := range sortedKeys(pm) {
		var err error
		switch key {
		case "workspace":
			cfg.Workspace, err = toStr(pm[key], field+".workspace")
		case "target":
			cfg.Target, err = toStr(pm[key], field+".target")
		case "script":
			cfg.Script, err = toStr(pm[key], field+".script")
		case "output":
			cfg.Output, err = toStr(pm[key], field+".output")
		case "setup":
			cfg.Setup, err = parseSmokeSetups(field+".setup", pm[key])
		case "steps":
			cfg.Steps, err = parseSmokeSteps(field+".steps", pm[key])
		case "serve":
			cfg.Serve, err = parseSmokeServe(field+".serve", pm[key])
		default:
			return nil, fmt.Errorf("%s: 未知键 %q(允许:workspace, target, script, output, setup, steps, serve)", field, key)
		}
		if err != nil {
			return nil, err
		}
	}
	if cfg.Workspace == "" {
		return nil, fmt.Errorf("%s: 缺少 workspace(相对项目根的冒烟工作区)", field)
	}
	if cfg.Script == "" {
		return nil, fmt.Errorf("%s: 缺少 script(相对工作区的造数脚本,{script} 占位符要用)", field)
	}
	if len(cfg.Steps) == 0 && cfg.Serve == nil {
		return nil, fmt.Errorf("%s: steps 与 serve 至少要配一个,否则冒烟无事可做", field)
	}
	return cfg, nil
}

func parseSmokeSetups(field string, raw any) ([]SmokeSetup, error) {
	items, ok := raw.([]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是列表", field)
	}
	out := make([]SmokeSetup, 0, len(items))
	for i, it := range items {
		item := fmt.Sprintf("%s[%d]", field, i)
		pm, ok := it.(map[string]any)
		if !ok || len(pm) != 1 {
			return nil, fmt.Errorf("%s: 必须是恰好一个键的映射(目前只支持 copy)", item)
		}
		if _, ok := pm["copy"]; !ok {
			return nil, fmt.Errorf("%s: 不支持的装配动作 %q(目前只支持 copy)", item, sortedKeys(pm)[0])
		}
		cp, ok := pm["copy"].(map[string]any)
		if !ok {
			return nil, fmt.Errorf("%s.copy: 必须是映射(from/to)", item)
		}
		s := SmokeSetup{}
		for _, key := range sortedKeys(cp) {
			var err error
			switch key {
			case "from":
				s.From, err = toStr(cp[key], item+".copy.from")
			case "to":
				s.To, err = toStr(cp[key], item+".copy.to")
			default:
				return nil, fmt.Errorf("%s.copy: 未知键 %q(允许:from, to)", item, key)
			}
			if err != nil {
				return nil, err
			}
		}
		if s.From == "" || s.To == "" {
			return nil, fmt.Errorf("%s.copy: from 与 to 都必填", item)
		}
		out = append(out, s)
	}
	return out, nil
}

func parseSmokeSteps(field string, raw any) ([]SmokeStep, error) {
	items, ok := raw.([]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是列表", field)
	}
	out := make([]SmokeStep, 0, len(items))
	for i, it := range items {
		item := fmt.Sprintf("%s[%d]", field, i)
		pm, ok := it.(map[string]any)
		if !ok {
			return nil, fmt.Errorf("%s: 必须是映射(name/args)", item)
		}
		s := SmokeStep{}
		for _, key := range sortedKeys(pm) {
			var err error
			switch key {
			case "name":
				s.Name, err = toStr(pm[key], item+".name")
			case "args":
				s.Args, err = toStrList(pm[key], item+".args")
			default:
				return nil, fmt.Errorf("%s: 未知键 %q(允许:name, args)", item, key)
			}
			if err != nil {
				return nil, err
			}
		}
		if s.Name == "" {
			return nil, fmt.Errorf("%s: 缺少 name", item)
		}
		out = append(out, s)
	}
	return out, nil
}

func parseSmokeServe(field string, raw any) (*SmokeServe, error) {
	pm, ok := raw.(map[string]any)
	if !ok {
		return nil, fmt.Errorf("%s: 必须是映射(port/health/target/args)", field)
	}
	s := &SmokeServe{Target: "serve"}
	for _, key := range sortedKeys(pm) {
		var err error
		switch key {
		case "port":
			s.Port, err = toInt(pm[key], field+".port")
		case "health":
			s.Health, err = toStr(pm[key], field+".health")
		case "target":
			s.Target, err = toStr(pm[key], field+".target")
		case "args":
			s.Args, err = toStrList(pm[key], field+".args")
		default:
			return nil, fmt.Errorf("%s: 未知键 %q(允许:port, health, target, args)", field, key)
		}
		if err != nil {
			return nil, err
		}
	}
	if s.Port <= 0 || s.Port > 65535 {
		return nil, fmt.Errorf("%s.port: 必须是 1-65535 的整数", field)
	}
	if s.Health == "" {
		return nil, fmt.Errorf("%s: 缺少 health(健康检查路径)", field)
	}
	return s, nil
}
