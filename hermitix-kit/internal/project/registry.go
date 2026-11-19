// Package project 项目注册表:config/projects.yml 的内存视图与查询。
// 通用化第一原则(规范 §6):新增项目只改 yml,不改这里的任何代码。
package project

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-kit/internal/config"
)

// Registry 项目注册表。
type Registry struct {
	byName      map[string]*config.Project
	order       []string
	thresholdMB int
}

// NewRegistry 从解析后的配置构建注册表。
func NewRegistry(root *config.Root) *Registry {
	r := &Registry{byName: make(map[string]*config.Project, len(root.Projects)), thresholdMB: root.MemThresholdMB}
	for _, p := range root.Projects {
		r.byName[p.Name] = p
		r.order = append(r.order, p.Name)
	}
	return r
}

// Load 从 kit 根目录读 config/projects.yml 并构建注册表。
func Load(kitRoot string) (*Registry, error) {
	path := filepath.Join(kitRoot, "config", "projects.yml")
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("读不到项目注册表 %s:%w", filepath.ToSlash(path), err)
	}
	root, err := config.Parse(string(data))
	if err != nil {
		return nil, fmt.Errorf("%s:%w", filepath.ToSlash(path), err)
	}
	return NewRegistry(root), nil
}

// Get 按名取项目;未知时错误里列出全部可用名(可发现性优先)。
func (r *Registry) Get(name string) (*config.Project, error) {
	p, ok := r.byName[name]
	if !ok {
		return nil, fmt.Errorf("未知项目 %q;可用:%s(定义见 config/projects.yml)", name, strings.Join(r.Names(), ", "))
	}
	return p, nil
}

// Names 全部项目名,字典序稳定输出。
func (r *Registry) Names() []string {
	out := append([]string(nil), r.order...)
	sort.Strings(out)
	return out
}

// ThresholdMB 内存守护阈值(MB)。
func (r *Registry) ThresholdMB() int { return r.thresholdMB }

// Modules 返回要构建的模块清单:only 为空 → 全部(按配置顺序,调用方串行执行);
// only 非空 → 必须命中,否则报错并列出可用模块名。
func (r *Registry) Modules(p *config.Project, only string) ([]*config.Module, error) {
	if only == "" {
		out := make([]*config.Module, 0, len(p.Modules))
		for i := range p.Modules {
			out = append(out, &p.Modules[i])
		}
		return out, nil
	}
	for i := range p.Modules {
		if p.Modules[i].Name == only {
			return []*config.Module{&p.Modules[i]}, nil
		}
	}
	var names []string
	for _, m := range p.Modules {
		names = append(names, m.Name)
	}
	return nil, fmt.Errorf("项目 %s 没有模块 %q;可用:%s", p.Name, only, strings.Join(names, ", "))
}

// FindKitRoot 定位 hermitix-kit 根(含 config/projects.yml 的目录)。
// 依次从 start(通常是 CWD)与 exeDir(二进制所在目录)向上最多 8 层探测。
// 为什么从 CWD 找而不是只看二进制位置:go install 可能把二进制放到任何地方,
// 蓝本实测「按二进制位置推工程根」会在二进制被搬走后悄悄失效。
func FindKitRoot(start, exeDir string) string {
	for _, from := range []string{start, exeDir} {
		if from == "" {
			continue
		}
		dir, err := filepath.Abs(from)
		if err != nil {
			continue
		}
		for i := 0; i < 8; i++ {
			if isFile(filepath.Join(dir, "config", "projects.yml")) {
				return dir
			}
			parent := filepath.Dir(dir)
			if parent == dir {
				break
			}
			dir = parent
		}
	}
	return ""
}

func isFile(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
