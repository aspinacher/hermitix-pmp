package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 查「菜单项指向的 path 在前端路由表里不存在」——点了没页面的**死菜单**。
//
// **为什么要有它**：插件清单的 `menus[].path` 与 `frontend.routes[].path` 是**两份
// 声明**，彼此**没有机械校验**。漏一份就出现「菜单能看见、点进去白屏 / 404」——
// 用户看到的是「功能坏了」，排查时先怀疑代码再怀疑配置，绕很久。
//
// **实测踩到过**：ops 清单有菜单项 `ops.pools → /ops/pools`，而它的
// `frontend.routes` 只有 4 条（`/ops/pipelines` `/ops/devices` `/ops/actions`
// `/ops/resources`）——`/ops/pools` **谁都没有**。菜单点进去必然 404。
//
// **判据**：菜单 path 去掉查询串后，应能在**某个插件**的 `frontend.routes[].path`
// 里找到，或等于**宿主页面**的路径（菜单可以指向宿主页）。

// hostPagePaths 宿主（非插件）页面的路径——菜单可以指向它们。
//
// 这些是宿主自己提供的页面（`src/pages/*.tsx` + 顶栏那几个固定入口），
// 不在插件的 frontend.routes 里，故要单独认。
func hostPagePaths() map[string]bool {
	paths := map[string]bool{
		"/": true, "/projects": true, "/pm": true, "/dashboard": true,
		"/settings/config": true, "/settings/login": true, "/settings/plugins": true,
		"/settings/layout": true, "/settings/system": true, "/settings/topology": true,
		"/settings/apis": true,
	}
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "frontend", "src", "pages", "*.tsx"))
	for _, e := range entries {
		name := strings.TrimSuffix(filepath.Base(e), ".tsx")
		paths["/"+name] = true
	}
	return paths
}

// pluginManifest 清单里与路由相关的部分。
type pluginManifest struct {
	ID       string `json:"id"`
	Menus    []struct {
		Key  string `json:"key"`
		Path string `json:"path"`
	} `json:"menus"`
	Frontend struct {
		Routes []struct {
			Key  string `json:"key"`
			Path string `json:"path"`
		} `json:"routes"`
	} `json:"frontend"`
}

// checkMenuPathsResolve 校验菜单项的 path 都能落到某个前端路由上。
func checkMenuPathsResolve() report.Result {
	label := "菜单项的 path 都能落到前端路由上"
	root := RepoRoot()
	entries, err := filepath.Glob(filepath.Join(root, "app", "modules", "*", "module.json"))
	if err != nil || len(entries) == 0 {
		return report.Check(label, true, "没找到插件清单，跳过")
	}

	routePaths := map[string]bool{}
	for h := range hostPagePaths() {
		routePaths[h] = true
	}

	type menuRef struct{ plugin, key, path string }
	var menus []menuRef
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var m pluginManifest
		if err := json.Unmarshal(data, &m); err != nil {
			return report.Check(label, false,
				fmt.Sprintf("清单解析失败（%s）：%v", filepath.Base(entry), err))
		}
		for _, r := range m.Frontend.Routes {
			if r.Path != "" {
				routePaths[strings.Split(r.Path, "?")[0]] = true
			}
		}
		for _, mu := range m.Menus {
			if mu.Path != "" {
				menus = append(menus, menuRef{m.ID, mu.Key, mu.Path})
			}
		}
	}

	var dead []string
	for _, mu := range menus {
		bare := strings.Split(mu.path, "?")[0]
		if !routePaths[bare] {
			dead = append(dead, fmt.Sprintf("%s 的菜单「%s」指向 %s（无对应前端路由）",
				mu.plugin, mu.key, mu.path))
		}
	}
	sort.Strings(dead)
	if len(dead) == 0 {
		return report.Check(label, true,
			fmt.Sprintf("%d 个菜单项全部有对应前端路由", len(menus)))
	}
	return report.Check(label, false, strings.Join(dead, "；"))
}
