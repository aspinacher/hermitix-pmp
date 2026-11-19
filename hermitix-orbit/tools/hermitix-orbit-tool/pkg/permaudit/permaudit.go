// Package permaudit 审计权限码：比对「被引用的权限码」与「插件清单里声明的权限码」。
//
// 权限码审计（历史：曾与 Python audit_permissions.py 逐条对齐；该脚本已随 T-20 退役）：
//   - 声明来源：各插件 plugin.json 的 permissions[].code
//   - 引用来源：api[].permission、frontend.routes[].permission、menus[].permission
//     （含 children）、roleGrants、permissions[].parent，以及源码里的 hasAuthority("码")
//   - 内核源码（app/backend/src/main/java）不得引用任何权限码（应改用 requireAdmin / hasRole ADMIN）
package permaudit

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
)

// 权限码形状：域:动作[:子动作]，如 case:view / system:user:manage。
var codeRE = regexp.MustCompile(`^[a-z][a-z0-9_]*(?::[a-z][a-z0-9_]+)+$`)

// 源码里的权限码字面量：hasAuthority("码")（Java）/ hasAuthority('码')（旧 Groovy）。
var hasAuthRE = regexp.MustCompile(`hasAuthority\(\s*\\?["']([^"'\\]+)\\?["']\s*\)`)

// 路由注册调用的起点：router.add(...) / addPlugin(...)。
var routeCallRE = regexp.MustCompile(`(?:router\s*\.\s*add|addPlugin)\s*\(`)

// Report 是审计结果。
type Report struct {
	Missing []string          // 被引用但无人声明（会让接口对所有人不可用）
	Unused  []string          // 已声明但未被引用（信息）
	Kernel  []string          // 内核源码引用的权限码（应为 0 处）
	Where   map[string]string // 权限码 → 引用位置（分号分隔，供报告展示）
}

// manifest 只取审计关心的字段。
type manifest struct {
	Permissions []struct {
		Code   string `json:"code"`
		Parent string `json:"parent"`
	} `json:"permissions"`
	RoleGrants map[string][]string `json:"roleGrants"`
	Menus      []menuNode          `json:"menus"`
	API        []struct {
		Path       string `json:"path"`
		Permission string `json:"permission"`
	} `json:"api"`
	Frontend struct {
		Routes []struct {
			Path       string `json:"path"`
			Permission string `json:"permission"`
		} `json:"frontend"`
	} `json:"frontend"`
}

type menuNode struct {
	Key        string     `json:"key"`
	Permission string     `json:"permission"`
	Children   []menuNode `json:"children"`
}

// Audit 执行审计。pluginDirs 为插件源码目录名（相对 repoRoot，可多个）；
// 传空表示本项目**没有插件机制**，与插件相关的审计项直接跳过（不报错）。
func Audit(repoRoot string, pluginDirs []string) (*Report, error) {
	report := &Report{Where: map[string]string{}}

	var manifests []string
	for _, dir := range pluginDirs {
		found, err := filepath.Glob(filepath.Join(repoRoot, dir, "*", "plugin.json"))
		if err != nil {
			return nil, err
		}
		manifests = append(manifests, found...)
	}
	sort.Strings(manifests)

	declared := map[string][]string{}
	referenced := map[string][]string{}

	add := func(m map[string][]string, code, where string) {
		for _, existing := range m[code] {
			if existing == where {
				return
			}
		}
		m[code] = append(m[code], where)
	}

	for _, path := range manifests {
		data, err := os.ReadFile(path)
		if err != nil {
			continue
		}
		var m manifest
		if err := json.Unmarshal(data, &m); err != nil {
			continue
		}
		pluginID := filepath.Base(filepath.Dir(path))
		rel := filepath.ToSlash(mustRel(repoRoot, path))

		for _, p := range m.Permissions {
			if p.Code != "" {
				add(declared, p.Code, pluginID)
			}
		}
		// permissions[].parent 也是引用（父权限分组）
		for _, p := range m.Permissions {
			if p.Parent != "" {
				add(referenced, p.Parent, rel+"(parent)")
			}
		}
		for role, codes := range m.RoleGrants {
			for _, code := range codes {
				if code != "" {
					add(referenced, code, fmt.Sprintf("%s(roleGrants:%s)", rel, role))
				}
			}
		}
		var walkMenus func(nodes []menuNode)
		walkMenus = func(nodes []menuNode) {
			for _, entry := range nodes {
				if entry.Permission != "" {
					add(referenced, entry.Permission, fmt.Sprintf("%s(menu:%s)", rel, entry.Key))
				}
				walkMenus(entry.Children)
			}
		}
		walkMenus(m.Menus)
		for _, api := range m.API {
			if api.Permission != "" {
				add(referenced, api.Permission, fmt.Sprintf("%s(api:%s)", rel, api.Path))
			}
		}
		for _, route := range m.Frontend.Routes {
			if route.Permission != "" {
				add(referenced, route.Permission, fmt.Sprintf("%s(route:%s)", rel, route.Path))
			}
		}
	}

	// 源码里的 hasAuthority("码")
	used, err := scanSourceRefs(repoRoot)
	if err != nil {
		return nil, err
	}
	for code, places := range used {
		for _, where := range places {
			add(referenced, code, where)
		}
	}

	for code, places := range referenced {
		if _, ok := declared[code]; !ok {
			report.Missing = append(report.Missing, code)
		}
		sort.Strings(places)
		report.Where[code] = strings.Join(places, "; ")
	}
	sort.Strings(report.Missing)

	for code := range declared {
		if _, ok := referenced[code]; !ok {
			report.Unused = append(report.Unused, code)
		}
	}
	sort.Strings(report.Unused)

	// 内核源码不得引用权限码
	kernelDir := filepath.Join(repoRoot, "app", "backend", "src", "main", "java")
	kernelRefs, err := scanKernelRefs(kernelDir, repoRoot)
	if err != nil {
		return nil, err
	}
	for code, places := range kernelRefs {
		report.Kernel = append(report.Kernel, code)
		sort.Strings(places)
		report.Where["kernel:"+code] = strings.Join(places, "; ")
	}
	sort.Strings(report.Kernel)

	return report, nil
}

// scanSourceRefs 扫源码里 hasAuthority("码") 与路由注册的权限码实参。
// 跳过 target / .git / node_modules 与 plugins（构建产物副本）。
func scanSourceRefs(repoRoot string) (map[string][]string, error) {
	refs := map[string][]string{}
	err := filepath.Walk(repoRoot, func(path string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		if info.IsDir() {
			name := info.Name()
			if name == "target" || name == ".git" || name == "node_modules" || name == "plugins" {
				return filepath.SkipDir
			}
			return nil
		}
		if !strings.HasSuffix(path, ".java") && !strings.HasSuffix(path, ".groovy") {
			return nil
		}
		body, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		text := string(body)
		rel := filepath.ToSlash(mustRel(repoRoot, path))
		for _, code := range hasAuthRefs(text) {
			refs[code] = append(refs[code], rel)
		}
		for _, code := range routePermissionArgs(text) {
			refs[code] = append(refs[code], rel)
		}
		return nil
	})
	return refs, err
}

// scanKernelRefs 只扫内核源码里的权限码引用。
func scanKernelRefs(kernelDir, repoRoot string) (map[string][]string, error) {
	refs := map[string][]string{}
	var files []string
	err := filepath.Walk(kernelDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		if strings.HasSuffix(path, ".java") {
			files = append(files, path)
		}
		return nil
	})
	if err != nil {
		return refs, err
	}
	sort.Strings(files)
	for _, path := range files {
		body, err := os.ReadFile(path)
		if err != nil {
			continue
		}
		text := string(body)
		rel := filepath.ToSlash(mustRel(repoRoot, path))
		for _, code := range hasAuthRefs(text) {
			refs[code] = append(refs[code], rel)
		}
		for _, code := range routePermissionArgs(text) {
			refs[code] = append(refs[code], rel)
		}
	}
	return refs, nil
}

// hasAuthRefs 取出 hasAuthority("码") 里的权限码（只留形状合法的）。
func hasAuthRefs(text string) []string {
	var out []string
	for _, code := range hasAuthRE.FindAllStringSubmatch(text, -1) {
		if codeRE.MatchString(code[1]) {
			out = append(out, code[1])
		}
	}
	return out
}

// routePermissionArgs 从路由注册调用实参里取权限码字面量。
// 权限码是第 4 个实参；路径实参以 / 开头不会误伤，故只找形状像权限码的字符串。
func routePermissionArgs(text string) []string {
	var out []string
	for _, match := range routeCallRE.FindAllStringIndex(text, -1) {
		index := match[1]
		depth := 1
		for index < len(text) && depth > 0 {
			char := text[index]
			switch {
			case char == '"' || char == '\'':
				quote := char
				index++
				var literal []byte
				for index < len(text) && text[index] != quote {
					if text[index] == '\\' && index+1 < len(text) {
						index++
					}
					literal = append(literal, text[index])
					index++
				}
				candidate := string(literal)
				if codeRE.MatchString(candidate) {
					out = append(out, candidate)
				}
			case char == '(':
				depth++
			case char == ')':
				depth--
			}
			index++
		}
	}
	return out
}

func mustRel(root, path string) string {
	rel, err := filepath.Rel(root, path)
	if err != nil {
		return path
	}
	return rel
}
