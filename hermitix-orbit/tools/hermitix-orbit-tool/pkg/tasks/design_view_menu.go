package tasks

import "strings"

// 「菜单与页面原型」的数据：把真实导航结构铺开，并给每项标「已开发 / 占位 / 未开发」。
// 判定口径（可机械校验，不靠人记）：
//   - **占位**：该插件只有 ≤1 个接口且 0 张表（= chaos / replay / precise 这类只有入口页的）→ 未做实；
//   - **未开发**：**有接口却没有前端页面**的（现手工维护两条：引擎包页 S-34、菜单配置 S-50）；
//   - **已开发**：其余（有页面且有实现）。
// 「未开发」本该由「接口面 − 页面面」差集自动算出，这里先手工列两条并注明待办号，避免误报。

type dvMenuItem struct {
	Key, Title, Path, Parent, Group, Plugin, Status string
}
type dvPageItem struct {
	Title, Path, Plugin, Status string
}
type dvPluginInfo struct {
	ID, Name, Status string
	Pages            []dvPageItem
	APIs             []dvAPI
	Tables           []dvTable
}

const (
	statusBuilt       = "built"
	statusPlaceholder = "placeholder"
	statusPending     = "pending"
)

// 左栏「工作区与工具」的插件（与 AppLayout.LEFT_KEYS 对应；`pm` 是宿主容器、非插件，故不在内）。
var leftSidePlugins = map[string]bool{"defect": true, "docs": true, "mock": true, "ops": true, "policy": true}

// 宿主自带页（不来自插件清单）：系统设置各页。
var hostMenus = []dvMenuItem{
	{Key: "settings.config", Title: "基础配置", Path: "/settings/config", Group: "系统设置", Status: statusBuilt},
	{Key: "settings.login", Title: "登录方式", Path: "/settings/login", Group: "系统设置", Status: statusBuilt},
	{Key: "settings.plugins", Title: "插件管理", Path: "/settings/plugins", Group: "系统设置", Status: statusBuilt},
	{Key: "settings.system", Title: "系统状态", Path: "/settings/system", Group: "系统设置", Status: statusBuilt},
	{Key: "settings.topology", Title: "知识拓扑", Path: "/settings/topology", Group: "系统设置", Status: statusBuilt},
	{Key: "settings.apis", Title: "接口清单", Path: "/settings/apis", Group: "系统设置", Status: statusBuilt},
}

// 已知「有接口、无页面」= 未开发（与 08_设计文档/26 §十九、待办 S-34 / S-50 对齐）。
var pendingPages = []dvPageItem{
	{Title: "引擎安装包管理", Path: "/perf/engines", Plugin: "spec-performance", Status: statusPending},
	{Title: "菜单配置", Path: "/settings/menu", Plugin: "", Status: statusPending},
}

func pluginStatus(p dvPlugin) string {
	if len(p.APIs) <= 1 && len(p.Tables) == 0 {
		return statusPlaceholder
	}
	return statusBuilt
}

// groupOf 判定菜单归到哪一组：系统设置 / 工作区与工具 / 顶部业务。
func groupOf(pluginID, parent string, m dvMenu) string {
	if parent == "settings" || m.Parent == "settings" {
		return "系统设置"
	}
	if leftSidePlugins[pluginID] {
		return "工作区与工具"
	}
	return "顶部业务"
}

// buildPrototype 汇总菜单与页面（含状态）供「原型」视图渲染。
func buildPrototype(plugins map[string]dvPlugin, order []string) ([]dvMenuItem, []dvPluginInfo, []dvPageItem) {
	var menus []dvMenuItem
	var infos []dvPluginInfo
	for _, id := range order {
		p := plugins[id]
		st := pluginStatus(p)
		info := dvPluginInfo{ID: id, Name: p.Name, Status: st, Pages: []dvPageItem{}, APIs: p.APIs, Tables: p.Tables}
		for _, pg := range p.Pages {
			info.Pages = append(info.Pages, dvPageItem{Title: pg.Title, Path: pg.Path, Plugin: id, Status: st})
		}
		infos = append(infos, info)
		for _, mn := range p.Menus {
			menus = append(menus, dvMenuItem{
				Key: id + ":" + mn.Title, Title: mn.Title, Path: mn.Path,
				Parent: mn.Parent, Group: groupOf(id, mn.Parent, mn), Plugin: id, Status: st,
			})
		}
	}
	menus = append(menus, hostMenus...)
	// 未开发项也进菜单原型（红色），让「有接口无页面」直接看得见
	menus = append(menus,
		dvMenuItem{Key: "perf.engines", Title: "引擎安装包管理", Path: "/perf/engines", Group: "顶部业务", Plugin: "spec-performance", Status: statusPending},
		dvMenuItem{Key: "settings.menu", Title: "菜单配置", Path: "/settings/menu", Group: "系统设置", Status: statusPending},
	)
	return menus, infos, pendingPages
}

// sortedPluginIDs 稳定顺序（map 遍历随机）。
func sortedPluginIDs(plugins map[string]dvPlugin) []string {
	ids := make([]string, 0, len(plugins))
	for id := range plugins {
		ids = append(ids, id)
	}
	for i := 1; i < len(ids); i++ {
		for j := i; j > 0 && strings.Compare(ids[j], ids[j-1]) < 0; j-- {
			ids[j], ids[j-1] = ids[j-1], ids[j]
		}
	}
	return ids
}
