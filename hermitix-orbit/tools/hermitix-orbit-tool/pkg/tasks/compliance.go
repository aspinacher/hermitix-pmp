package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/permaudit"
	"hermitix-orbit/tool/pkg/report"
)

// compliance：按《大模型使用规范》自查仓库现状。
// 判定口径以本文件为准（Python 版 compliance.py 已移除，Go 是唯一实现）。
//
// 注意：合规判断依赖「文档 / 产物 / 源码」三者的现状，故每项检查都独立、可单跑。

// 单文件行数上限（与 compliance.py 的 MAX_SOURCE_LINES 一致）
const maxSourceLines = 500

type complianceTask struct{}

func (complianceTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	return runCompliance(cfg)
}

func (complianceTask) RunWith(opts []config.Option, _ []string) error {
	return complianceTask{}.Run(opts)
}

func (complianceTask) Desc() string { return "按《大模型使用规范》自查仓库现状" }

func init() { Register("compliance", complianceTask{}) }

func runCompliance(cfg *config.Config) error {
	report.Header("规范自查")
	results := complianceChecks(cfg)
	failed := report.Summary(results)
	report.Header("结果")
	if failed > 0 {
		report.Fail("%d 项未通过", failed)
		return fmt.Errorf("%d 项规范自查未通过", failed)
	}
	report.Info("通过 %d/%d", len(results), len(results))
	return nil
}

func complianceChecks(cfg *config.Config) []report.Result {
	return []report.Result{
		checkScriptsEntry(cfg),
		checkDecisions(cfg),
		checkRoadmap(cfg),
		checkDockerfile(),
		checkFileSize(),
		checkLogRotation(),
		checkContainerDelivery(),
		checkCoverageGate(cfg),
		checkChineseComments(),
		checkPluginPackage(),
		checkNoSQLInSource(),
		checkFrontendAPIPaths(),
		checkPermissionCodes(cfg),
		checkKernelRoleAuthorization(cfg),
		// 跨分支协作契约（详见 docs/07_协作规范/04_跨分支协作.md）：这两份是
		// main 与重构分支之间唯一的书面契约，丢了就会退回「靠口口相传」。
		checkCollaborationDocs(cfg),
		checkUpstreamIssueList(cfg),
		// 手册用 S-编号把「平台尚未做完」的边界指给读者，待办表却只留未实施——
		// 两处靠人同步必然漂移，故封成自检（CLAUDE.md 铁律：约定要可机械校验）。
		checkManualTodoRefs(),
		// 设计册新增一篇却忘进 00_索引，读者从索引看不到它（S-71 暴露的那类
		// 「做完了但没人知道」的漏——机械兜底）。
		checkDesignIndexCoverage(),
		// roleGrants 模板键必须对应真实内置角色（S-60 实测踩坑：模板写给 DEVELOPER
		// 而库里的角色是 CONTRIBUTOR——静默零权限，无任何报错。数据驱动的约定要机器校验）。
		checkRoleGrantsKeys(),
		// **项目作用域**的权限码必须至少被一个项目角色模板授予（S-60）：作用域是**推断**出来的
		// （显式 scope → `system:` 前缀 → 缺省 PROJECT），推断成 PROJECT 却没人授予 = 非管理员
		// 永远看不到那个按钮，且无任何报错（2026-10-22 实测 118 码里 97 个未授出）。
		checkProjectPermsGranted(),
		// 脚本**产物路径**不能是绝对路径（2026-10-30 事故：MSYS 式 `/d/...` 交给 Node → 落到仓库外
		// `D:\d\workspace\...`）。正解＝从本文件位置推仓库根；机械兜底（铁律：约定要可机械校验）。
		checkNoAbsolutePaths(),
		// 出厂布局方案里引用的菜单 key 必须真实存在（S-58）：编排数据引错 key 时
		// 渲染期只「跳过并告警」——不崩，但用户看到左栏少一块，且没有任何报错。
		checkLayoutSeedKeys(),
		// 清单里声明的**图标名**必须在宿主 MENU_ICONS 映射里（S-89）：图标名是字符串，
		// 映射表里没有它就**静默退化成无图标**——菜单看着「光头」但没有任何报错
		// （实测：executor 菜单声明 PlayCircleOutlined，映射表里没有 → 「执行监控」无图标）。
		checkMenuIcons(),
		// 每个插件都要登记「它属于哪些冒烟批次」（S-214）：增量验证靠这张表决定
		// 「改了它该跑哪个批次」。漏登记 = 改那个插件之后冒烟跑不到它 → **该验的没验**，
		// 比多跑更危险。这条检查把这个漏变成显式报错。
		checkSmokeBatchMap(),
		// 菜单项的 path 必须有对应的前端路由：清单的 menus 与 frontend.routes 是**两份
		// 声明**、彼此没有机械校验，漏一份就出现「菜单能看见、点进去没页面」。
		checkMenuPathsResolve(),
		// 前端插件的两条护栏（T-18 P0）：① route key 三方对齐——清单的
		// frontend.routes[].key 与 pages.ts 导出的 key 是两份声明，漏一份就出现
		// 「页面未随本次构建打包」这种**不报错只提示**的静默失败；
		// ② 前端单文件 ≤ 500 行——原门禁只扫 java/py/groovy，**不扫 ts/tsx**（合规盲区）。
		// 两条都是**纯护栏**：只加检查，不改运行时。
		checkFrontendRouteKeys(),
		checkRoutesHaveNavEntry(),
		checkFrontendFileSize(),
		// 前端**硬编码颜色**只减不增（S-232 P3）：暗色模式下写死的 '#fff' 会在夜里变成白条，
		// 正确做法是取 antd 令牌。存量按 ratchet 登记——一次性改完 250 多处不现实、也不可验收。
		checkFrontendHardcodedColors(),
		// 前端接口**作用域**与清单声明对账（S-230）：作用域判据已改「运行时路由表说了算」，
		// 但「清单里有没有声明这条接口」「声明的作用域对不对」仍可能漏——
		// 漏了就是**静默**的：界面报错、路由 404，构建期没有任何提示。
		// 同形坑 S-192 已踩过一次（只补白名单没改机制 ⇒ 又踩一次）。
		checkFrontendAPIScope(),
		// **Java 源码的 package 前缀一律 com.bb_docs**（用户 2026-11-15 约定）：前缀是组织唯一
		// 标识——类全限定名的世界唯一性靠它。走查很便宜但属「约定」，按铁律机械校验（S-293 批次）。
		checkJavaPackagePrefix(),
		// S-301：identity 驱动的「无旧名残留」检查（applied: false 时只提示，不拦）。
		checkNoOldNameResidue(),
	}
}

// checkSmokeBatchMap 校验「插件 → 冒烟批次」的映射表没有漏登记的插件。
//
// **漏登记的后果是静默的**：增量验证（`api_smoke --changed`）按这张表选批次，
// 新插件没登记 → 改了它之后一个批次都不跑 → 该验的没验，且**没有任何报错**
// （冒烟会显示「全部通过」）。这类「看起来成功、其实没验」正是最该拦的。
//
// （S-310b/44 册 M2-1：占位插件 precise / replay 已删除。）
// 但**仍要在表里**（哪怕是空的），这样「有没有想过它」是显式的。
func checkSmokeBatchMap() report.Result {
	missing := unknownPluginInSmokeMap()
	if len(missing) == 0 {
		return report.Check("插件全部登记了冒烟批次", true,
			fmt.Sprintf("%d 个插件已登记", len(pluginSmokeBatches)))
	}
	return report.Check("插件全部登记了冒烟批次", false,
		fmt.Sprintf("%d 个插件没登记（改了它们增量验证会漏验）：%s",
			len(missing), strings.Join(missing, ", ")))
}

// checkMenuIcons 校验清单声明的图标名都在宿主 `MENU_ICONS` 映射里。
//
// 为什么要有它：图标名是**字符串**，宿主按名字映射为组件、**未知名字静默退化为无图标**——
// 结果是「菜单缺图标」但没任何报错，只能靠人眼发现（S-89 实测踩到）。与 roleGrants / 布局 key
// 同类：数据驱动的约定要机器校验。
func checkMenuIcons() report.Result {
	label := "清单声明的图标名均在宿主 MENU_ICONS 映射里"
	modelPath := filepath.Join(RepoRoot(), "app", "frontend", "src", "layout", "menuModel.tsx")
	body, err := os.ReadFile(modelPath)
	if err != nil {
		return report.Check(label, true, "未找到 menuModel.tsx，跳过")
	}
	text := string(body)
	start := strings.Index(text, "export const MENU_ICONS")
	if start < 0 {
		return report.Check(label, false, "menuModel.tsx 里找不到 MENU_ICONS")
	}
	segment := text[start:]
	if end := strings.Index(segment, "\n}"); end > 0 {
		segment = segment[:end]
	}
	known := map[string]bool{}
	keyRE := regexp.MustCompile(`(?m)^\s*(\w+):\s*<`)
	for _, m := range keyRE.FindAllStringSubmatch(segment, -1) {
		known[m[1]] = true
	}
	var unknown []string
	add := func(name, where string) {
		if name != "" && !known[name] {
			unknown = append(unknown, fmt.Sprintf("%s 声明了未映射的图标「%s」", where, name))
		}
	}
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var manifest struct {
			Menus []struct {
				Key  string `json:"key"`
				Icon string `json:"icon"`
			} `json:"menus"`
			Frontend struct {
				Routes []struct {
					Key  string `json:"key"`
					Icon string `json:"icon"`
				} `json:"routes"`
			} `json:"frontend"`
		}
		if json.Unmarshal(data, &manifest) != nil {
			continue
		}
		for _, menu := range manifest.Menus {
			add(menu.Icon, relToRoot(entry)+" 菜单 "+menu.Key)
		}
		for _, route := range manifest.Frontend.Routes {
			add(route.Icon, relToRoot(entry)+" 路由 "+route.Key)
		}
	}
	hostPath := filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "db", "layout", "host-entries.json")
	if raw, err := os.ReadFile(hostPath); err == nil {
		var host struct {
			Entries []struct {
				Key  string `json:"key"`
				Icon string `json:"icon"`
			} `json:"entries"`
		}
		if json.Unmarshal(raw, &host) == nil {
			for _, entry := range host.Entries {
				add(entry.Icon, "host-entries "+entry.Key)
			}
		}
	}
	if len(unknown) > 0 {
		sort.Strings(unknown)
		if len(unknown) > 8 {
			unknown = unknown[:8]
		}
		return report.Check(label, false, strings.Join(unknown, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("映射表 %d 个图标名，清单引用全部命中", len(known)))
}

// checkLayoutSeedKeys 校验出厂布局方案（db/layout/*.json）里引用的菜单 key 在平台上真实存在。
//
// 为什么要有它：布局方案里的 key 是**字符串**，引错（如把 "testcase" 写成 "testcases"）没有任何
// 运行时报错——渲染期按 09 §七.2 跳过该条并告警，结果是「默认布局少一块菜单」，
// 用户只会觉得「这平台菜单不全」。与 roleGrants 那条同类：数据驱动的约定要机器校验。
func checkLayoutSeedKeys() report.Result {
	label := "出厂布局方案的菜单 key 均真实存在"
	seedDir := filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "db", "layout")
	seeds, _ := filepath.Glob(filepath.Join(seedDir, "*.json"))
	if len(seeds) == 0 {
		return report.Check(label, true, "未找到出厂布局方案文件，跳过")
	}
	// 平台上真实存在的入口：插件清单的 menus[].key + frontend.routes[].key，
	// 外加宿主内置入口——后者**读 host-entries.json**（真源一处：LayoutRoutes.catalog 也读它），
	// 不在工具里再抄一份 key 列表（抄的必然漂移）。
	known := map[string]bool{}
	hostEntriesPath := filepath.Join(seedDir, "host-entries.json")
	if raw, err := os.ReadFile(hostEntriesPath); err == nil {
		var hostEntries struct {
			Entries []struct {
				Key string `json:"key"`
			} `json:"entries"`
		}
		if json.Unmarshal(raw, &hostEntries) == nil {
			for _, entry := range hostEntries.Entries {
				if entry.Key != "" {
					known[entry.Key] = true
				}
			}
		}
	}
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var manifest struct {
			Menus []struct {
				Key string `json:"key"`
			} `json:"menus"`
			Frontend struct {
				Routes []struct {
					Key string `json:"key"`
				} `json:"routes"`
			} `json:"frontend"`
		}
		if json.Unmarshal(data, &manifest) != nil {
			continue
		}
		for _, menu := range manifest.Menus {
			if menu.Key != "" {
				known[menu.Key] = true
			}
		}
		for _, route := range manifest.Frontend.Routes {
			if route.Key != "" {
				known[route.Key] = true
			}
		}
	}
	var problems []string
	for _, seed := range seeds {
		body, err := os.ReadFile(seed)
		if err != nil {
			problems = append(problems, fmt.Sprintf("%s：读取失败 %s", relToRoot(seed), err.Error()))
			continue
		}
		var scheme struct {
			Regions struct {
				Top struct {
					Items []layoutItem `json:"items"`
				} `json:"top"`
				Sider struct {
					Groups []struct {
						Title string       `json:"title"`
						Items []layoutItem `json:"items"`
					} `json:"groups"`
				} `json:"sider"`
			} `json:"regions"`
		}
		if json.Unmarshal(body, &scheme) != nil {
			problems = append(problems, fmt.Sprintf("%s：不是合法 JSON", relToRoot(seed)))
			continue
		}
		var check func(items []layoutItem, where string)
		check = func(items []layoutItem, where string) {
			for _, item := range items {
				if item.Key == "" || item.Builtin || strings.HasPrefix(item.Key, "type:") {
					continue
				}
				if !known[item.Key] {
					problems = append(problems, fmt.Sprintf("%s %s：key「%s」平台上不存在",
						relToRoot(seed), where, item.Key))
				}
				check(item.Children, where+" / "+item.Key)
			}
		}
		check(scheme.Regions.Top.Items, "顶栏")
		for _, group := range scheme.Regions.Sider.Groups {
			check(group.Items, "左栏「"+group.Title+"」")
		}
	}
	if len(problems) > 0 {
		sort.Strings(problems)
		shown := problems
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false, strings.Join(shown, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个方案文件的 key 全部对得上", len(seeds)))
}

// checkRoutesHaveNavEntry 反向校验（S-283）：**有页面路由却没有任何菜单/布局入口** → 报错。
// checkMenuPathsResolve 只查「菜单 → 路由」单向——反过来（路由存在但左栏/顶栏都没编排它）
// 一样是「事实失踪」：页面在、权限在，用户却永远到不了（S-273-P2 的统一部署配置页实测踩到：
// 路由在清单里躺着，出厂布局忘了编）。带参数段（:id）的路由是详情/编辑页，天然无菜单入口，豁免。
// navOrphanAllow 存量豁免（S-283 落地时盘点）：这些页面由**页面内入口**到达（列表页按钮 /
// 页签跳转），不是导航菜单的职责；**新增页面不适用本清单**——要么进菜单/布局，要么登记理由。
var navOrphanAllow = map[string]string{
	"chaos.home":                       "存量：域内跳转到达",
	"chaos.scenarios":                  "存量：域内页签到达",
	"chaos.faultTemplates":             "存量：域内页签到达",
	"defect.categories":                "存量：缺陷列表页「管理分类」进入",
	"mock.ide.legacy":                  "存量：legacy 页（名即语义），仅兼容旧链接",
	"msg.session":                      "存量：通知铃点会话进入",
	"ops.resources":                    "存量：S-234 前资源页，由设备资源页承载",
	"pm.wall":                          "存量：看板页「大屏」入口进入",
	"spec-performance.reportTemplates": "存量：测试记录页「报告模板」进入",
	"spec-performance.surveys":         "存量：由页面内入口到达",
}

func checkRoutesHaveNavEntry() report.Result {
	label := "页面路由均有菜单/布局入口（路由不失踪）"
	seedDir := filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "db", "layout")
	referenced := map[string]bool{}
	seeds, _ := filepath.Glob(filepath.Join(seedDir, "*.json"))
	for _, seed := range seeds {
		body, err := os.ReadFile(seed)
		if err != nil {
			continue
		}
		var scheme struct {
			Regions struct {
				Top struct {
					Items []layoutItem `json:"items"`
				} `json:"top"`
				Sider struct {
					Groups []struct {
						Items []layoutItem `json:"items"`
					} `json:"groups"`
				} `json:"sider"`
			} `json:"regions"`
		}
		if json.Unmarshal(body, &scheme) != nil {
			continue
		}
		var walk func(items []layoutItem)
		walk = func(items []layoutItem) {
			for _, item := range items {
				if item.Key != "" {
					referenced[item.Key] = true
				}
				walk(item.Children)
			}
		}
		walk(scheme.Regions.Top.Items)
		for _, group := range scheme.Regions.Sider.Groups {
			walk(group.Items)
		}
	}
	var problems []string
	allowedCount := 0
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var manifest struct {
			Menus []struct {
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
		if json.Unmarshal(data, &manifest) != nil {
			continue
		}
		// 可达判据三条任一：① 路由 key 被布局引用；② 清单 menus[] 声明了这个 key；
		// ③ 某条菜单的 path 就是这条路由的 path（布局引的是**菜单 key**，菜单经 path 落到路由——
		// 与 checkMenuPathsResolve 的映射口径一致）。
		menuPaths := map[string]bool{}
		menuKeys := map[string]bool{}
		for _, menu := range manifest.Menus {
			menuPaths[menu.Path] = true
			menuKeys[menu.Key] = true
		}
		for _, route := range manifest.Frontend.Routes {
			if route.Key == "" || strings.Contains(route.Path, ":") {
				continue // 详情/编辑路由豁免
			}
			if referenced[route.Key] || menuKeys[route.Key] || menuPaths[route.Path] {
				continue
			}
			if reason, ok := navOrphanAllow[route.Key]; ok {
				allowedCount++
				_ = reason
				continue
			}
			problems = append(problems, fmt.Sprintf("%s：路由 %s（%s）没有菜单/布局入口——界面上到不了",
				relToRoot(entry), route.Key, route.Path))
		}
	}
	if len(problems) > 0 {
		sort.Strings(problems)
		shown := problems
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false, strings.Join(shown, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个方案文件 + 全部清单对过账（存量豁免 %d）", len(seeds), allowedCount))
}
// layoutItem 是出厂布局方案里的一条编排项（只取校验需要的字段）。
type layoutItem struct {
	Key      string       `json:"key"`
	Builtin  bool         `json:"builtin"`
	Children []layoutItem `json:"children"`
}

// checkRoleGrantsKeys 校验各插件清单 roleGrants 的键与内置项目角色码一致。
//
// 为什么要有它：roleGrants 的键是「角色码」字符串，写错了（如 DEVELOPER vs CONTRIBUTOR）
// 没有任何运行时报错——registry.roleGrants() 照样合并、S-54 兜底照样查空，结果就是
// 「模板给了 108 码、真实角色一个都拿不到」的静默零权限（2026-10-23 S-60 实测踩过）。
// 内置角色码种在 schema 的 insert 行里，静态提取对齐。
func checkRoleGrantsKeys() report.Result {
	label := "roleGrants 模板键与内置项目角色一致"
	// 内核建表脚本已由 Flyway 基线单源化（P2 数据层迁移）：V1__*.sql 即原 schema-mysql.sql 的冻结
	scripts, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "db", "migration", "V*.sql"))
	if len(scripts) == 0 {
		return report.Check(label, true, "未找到内核迁移脚本，跳过")
	}
	var sb strings.Builder
	for _, s := range scripts {
		b, err := os.ReadFile(s)
		if err != nil {
			return report.Check(label, false, "读取迁移脚本失败："+err.Error())
		}
		sb.Write(b)
		sb.WriteString("\n")
	}
	body := []byte(sb.String())
	builtin := map[string]bool{}
	for _, m := range roleSeedRE.FindAllStringSubmatch(string(body), -1) {
		builtin[m[1]] = true
	}
	if len(builtin) == 0 {
		return report.Check(label, true, "schema 未种内置角色，跳过")
	}
	keys := map[string][]string{}
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var manifest struct {
			RoleGrants map[string][]string `json:"roleGrants"`
		}
		if json.Unmarshal(data, &manifest) != nil || manifest.RoleGrants == nil {
			continue
		}
		rel := relToRoot(entry)
		for key := range manifest.RoleGrants {
			if !builtin[key] {
				keys[key] = append(keys[key], filepath.Base(filepath.Dir(rel)))
			}
		}
	}
	if len(keys) > 0 {
		var problems []string
		for key, plugins := range keys {
			sort.Strings(plugins)
			problems = append(problems, fmt.Sprintf("键 %s 不是内置角色，出现在 %s", key, strings.Join(plugins, ",")))
		}
		sort.Strings(problems)
		return report.Check(label, false, strings.Join(problems, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个内置角色全对齐", len(builtin)))
}

// checkProjectPermsGranted 校验**项目作用域**的权限码都能被某个项目角色拿到（S-60）。
//
// 为什么要有它：权限码的**作用域**是**推断**出来的——清单显式 `scope` 优先，否则看 `system:` 前缀，
// 都没有就**缺省 PROJECT**（见 `PluginPermissions.permissionScope`）。一个推断成 PROJECT 的码若在
// `roleGrants` 里一个角色都没授，就是「谁都拿不到」：页面上那个按钮对非管理员**永远隐藏**，
// 且没有任何报错（2026-10-22 main 实测：118 码里 97 个未授出）。**平台作用域的码豁免**——
// 它们本就不该进项目角色模板（由 ADMIN / 系统角色持有）。
//
// 与 checkRoleGrantsKeys 互补：那条查「授出的键是不是真角色」，这条查「该授的是否都授了」。
func checkProjectPermsGranted() report.Result {
	label := "项目作用域权限码均已被某项目角色授予"
	entries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	var problems []string
	checked := 0
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var manifest struct {
			Permissions []struct {
				Code  string `json:"code"`
				Scope string `json:"scope"`
			} `json:"permissions"`
			RoleGrants map[string][]string `json:"roleGrants"`
		}
		if json.Unmarshal(data, &manifest) != nil {
			continue
		}
		granted := map[string]bool{}
		for _, codes := range manifest.RoleGrants {
			for _, code := range codes {
				granted[code] = true
			}
		}
		plugin := filepath.Base(filepath.Dir(entry))
		for _, perm := range manifest.Permissions {
			if perm.Code == "" {
				continue
			}
			// 平台作用域（显式声明 / `system:` 前缀）不进项目角色模板，豁免
			if perm.Scope == "PLATFORM" || strings.HasPrefix(perm.Code, "system:") {
				continue
			}
			checked++
			if !granted[perm.Code] {
				problems = append(problems, fmt.Sprintf("%s 的 %s", plugin, perm.Code))
			}
		}
	}
	if len(problems) > 0 {
		sort.Strings(problems)
		if len(problems) > 8 {
			problems = problems[:8]
		}
		return report.Check(label, false,
			"这些码是 PROJECT 作用域却未被任何项目角色授予（改授出，或显式声明 scope=PLATFORM）："+strings.Join(problems, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个项目作用域权限码均已被授予", checked))
}

// checkNoAbsolutePaths 扫 **e2e 脚本**，禁止用绝对路径写产物（2026-10-30 事故）。
//
// 为什么要有它：某次一次性命令把 **MSYS 式路径**（`/d/workspace/...`）交给了 Windows 程序（Node），
// Node 把开头的 `/` 解析成「**当前盘根 + 剩余**」→ 产物落到**仓库外**。正解是**从本文件位置推仓库根**
// （见 `e2e/shots.mjs` 的 `findRepoRoot`）。靠人记必然漂移，故机械校验。
//
// **只扫 e2e 脚本**（产物就出在这一层）、**跳过注释行**——否则命中自己的说明文字与别处**合法的**
// 绝对默认值（如 config 里的 SDK 路径），噪声淹没信号。判据：**引号紧跟**「盘符:」或「`/x/`」。
func checkNoAbsolutePaths() report.Result {
	label := "e2e 脚本产物路径不用绝对路径（从文件位置推）"
	root := filepath.Join(RepoRoot(), "app", "frontend", "e2e")
	drive := regexp.MustCompile(`[A-Za-z]:[\\/]`)
	msys := regexp.MustCompile(`/[A-Za-z]/`)
	var problems []string
	scanned := 0
	_ = filepath.Walk(root, func(p string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || strings.Contains(p, "node_modules") || filepath.Ext(p) != ".mjs" {
			return nil
		}
		data, readErr := os.ReadFile(p)
		if readErr != nil {
			return nil
		}
		scanned++
		for index, line := range strings.Split(string(data), "\n") {
			trimmed := strings.TrimSpace(line)
			if strings.HasPrefix(trimmed, "*") || strings.HasPrefix(trimmed, "//") || strings.HasPrefix(trimmed, "/*") {
				continue
			}
			for _, re := range []*regexp.Regexp{drive, msys} {
				for _, loc := range re.FindAllStringIndex(line, -1) {
					if loc[0] == 0 {
						continue
					}
					switch line[loc[0]-1] {
					case '"', '\'', '`':
						problems = append(problems, fmt.Sprintf("%s:%d %s", relToRoot(p), index+1, line[loc[0]:min(loc[1]+10, len(line))]))
					}
				}
			}
		}
		return nil
	})
	if len(problems) > 0 {
		sort.Strings(problems)
		if len(problems) > 8 {
			problems = problems[:8]
		}
		return report.Check(label, false, "这些地方用了绝对路径（改用「从本文件位置推仓库根」）："+strings.Join(problems, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("扫了 %d 个 e2e 脚本，无绝对路径产物", scanned))
}

// roleSeedRE 匹配 schema 种子行的角色码（'MAINTAINER', '…', …）——取第一列。
var roleSeedRE = regexp.MustCompile(`(?m)^\s*\('([A-Z]+)',`)

// checkDesignIndexCoverage 校验设计册正文（NN_*.md）每篇都被 00_索引.md 链到。
//
// 为什么要有它：18 册那次「需求说过但没登记」靠自查想起才补——不可靠；
// 至少「册存在但索引没收录」这一类漏要能跑出来。
func checkDesignIndexCoverage() report.Result {
	label := "设计册每篇均被 00_索引 收录"
	designDir := filepath.Join(RepoRoot(), "docs", "08_设计文档")
	index := filepath.Join(designDir, "00_索引.md")
	if !isDir(designDir) || !isFile(index) {
		return report.Check(label, true, "未找到设计册，跳过")
	}
	body, err := os.ReadFile(index)
	if err != nil {
		return report.Check(label, false, "读取 00_索引 失败："+err.Error())
	}
	var missing []string
	entries, _ := os.ReadDir(designDir)
	for _, e := range entries {
		name := e.Name()
		if e.IsDir() || !strings.HasSuffix(name, ".md") || name == "00_索引.md" {
			continue
		}
		if !strings.Contains(string(body), name) {
			missing = append(missing, name)
		}
	}
	if len(missing) > 0 {
		sort.Strings(missing)
		return report.Check(label, false, "未收录："+strings.Join(missing, ", "))
	}
	return report.Check(label, true, fmt.Sprintf("%d 篇全收录", len(entries)-1))
}

// checkCollaborationDocs 检查《跨分支协作机制》在（多分支仓库才有意义）。
//
// 判定口径可配置（compliance.collabDoc）：单分支项目把它置空即跳过。
func checkCollaborationDocs(cfg *config.Config) report.Result {
	label := "跨分支协作机制文档（" + cfg.Compliance.CollabDoc + "）"
	if cfg.Compliance.CollabDoc == "" {
		return report.Check(label, true, "未配置 compliance.collabDoc，跳过")
	}
	path := filepath.Join(RepoRoot(), filepath.FromSlash(cfg.Compliance.CollabDoc))
	if !isFile(path) {
		return report.Check(label, false, "缺失："+relToRoot(path))
	}
	return report.Check(label, true, relToRoot(path))
}

// checkUpstreamIssueList 检查《上游资产问题清单》在。
//
// 这份清单是「重构分支复用共享层时发现问题记这里、不在分支改」的载体，
// 历史上曾在分支精简 docs/ 时丢失过一次，故做成自检项。
func checkUpstreamIssueList(cfg *config.Config) report.Result {
	label := "上游资产问题清单（" + cfg.Compliance.UpstreamIssueList + "）"
	if cfg.Compliance.UpstreamIssueList == "" {
		return report.Check(label, true, "未配置 compliance.upstreamIssueList，跳过")
	}
	path := filepath.Join(RepoRoot(), filepath.FromSlash(cfg.Compliance.UpstreamIssueList))
	if !isFile(path) {
		return report.Check(label, false, "缺失："+relToRoot(path))
	}
	return report.Check(label, true, relToRoot(path))
}

// manualRefRE 抓手册里引用的待办编号（形如 S-13a / S-54）；todoRowRE 抓优先级总表的行首编号。
var (
	manualRefRE = regexp.MustCompile(`\bS-\d+[a-z]?\b`)
	todoRowRE   = regexp.MustCompile(`^\|\s*\*{0,2}\s*(S-\d+[a-z]?)\s*\*{0,2}\s*\|`)
)

// checkManualTodoRefs 校验《用户手册》与《设计文档正文》引用的待办编号在《待办规划》里真实存在。
//
// 为什么要有它：手册用 S-编号把「平台尚未做完」的边界指给读者（见各章「现状边界」表），
// 而待办规划「只留未实施」——已交付即移出本表。两处靠人同步必然漂移：本轮就两次靠手查
// 才发现「手册引了表里没有的号」。封成自检堵住两类错：
//   - 手册引了表外的号 → 要么笔误，要么该项已交付却仍被写成边界（两处都该改）；
//   - 表里该行说明已含「已交付」→ 手册那句边界已过期。
//
// 2026-10-22 扩面：设计册正文（08_设计文档/ 的 NN_*.md，不含 90_输入稿）引用 S-编号
// 指向「修 XX」的既有缺口（如 修S-36 / S-50）——同样必须真实存在。但设计册讲**目标态**，
// 允许引用已交付/进行中的编号（那是溯源不是边界），故对设计册**只查存在性**，不查交付态。
//
// 「未实施边界」= **一、施工队列**（原名「优先级总表」，2026-11-02 T-14 重构更名）+ **二、已决策·待实施**；
// **三、已交付（索引）** 是**已归档**项，只作设计册**溯源**用，不算边界。
func checkManualTodoRefs() report.Result {
	label := "手册/设计册的待办编号均在待办表中"
	manualDir := filepath.Join(RepoRoot(), "docs", "03_用户手册")
	designDir := filepath.Join(RepoRoot(), "docs", "08_设计文档")
	todoPath := filepath.Join(RepoRoot(), "docs", "10_项目过程", "01_待办规划.md")
	if !isDir(manualDir) || !isFile(todoPath) {
		return report.Check(label, true, "未找到手册或待办表，跳过")
	}

	todoBody, err := os.ReadFile(todoPath)
	if err != nil {
		return report.Check(label, false, "读取待办表失败："+err.Error())
	}
	rows := map[string]string{} // 「未实施边界」编号（一/二）→ 行文本：供**手册**查交付态
	inTable := false
	for _, line := range strings.Split(string(todoBody), "\n") {
		if strings.HasPrefix(line, "## ") {
			// 视为「未实施边界」的小节：一、施工队列（2026-11-02 T-14 重构前叫「优先级总表」）
			// 与 二、已决策·待实施——两者都是**还没做**的项，手册引用它们都是合法的现状边界。
			// 此前只认旧名「优先级总表」，section 一改名 `rows` 就恒为空 → 全量误报（实测 405 处）。
			inTable = strings.Contains(line, "施工队列") || strings.Contains(line, "优先级总表") ||
				strings.Contains(line, "已决策")
			continue
		}
		if !inTable {
			continue
		}
		if m := todoRowRE.FindStringSubmatch(line); m != nil {
			rows[m[1]] = line
		}
	}
	// 「编号是否**存在**」的全集：扫**整份**登记簿（含子项 S-64d、已合并/已交付的编号）——
	// 设计册讲目标态，只查存在性（见函数头注释），引到登记在册的**任何**位置都算存在。
	mentioned := map[string]bool{}
	for _, ref := range manualRefRE.FindAllString(string(todoBody), -1) {
		mentioned[ref] = true
	}
	// 2026-11-13 S-252：已交付索引自 S-248 起拆出为独立册（05_已交付索引.md）——
	// 「整份登记簿」= 01 + 05 两份，存在性全集必须把 05 也算上，否则设计册/手册
	// 引用已交付编号会误报「不在待办表中」（拆分当日实测 ~20 处）。
	// 05 的行**不**进 rows：那是已归档项，不算未实施边界（函数头注释口径不变）。
	deliveredPath := filepath.Join(RepoRoot(), "docs", "10_项目过程", "05_已交付索引.md")
	if deliveredBody, err := os.ReadFile(deliveredPath); err == nil {
		for _, ref := range manualRefRE.FindAllString(string(deliveredBody), -1) {
			mentioned[ref] = true
		}
	}

	var problems []string
	cited := map[string]bool{}
	// 手册：存在性要查；**交付态只对「现状边界」小节里的引用查**。
	//
	// 手册里的 S-编号有**两种用法**：
	//   ① 写在「现状边界」表/提示里 → 那是**未实施**的边界，交付了就不该再写；
	//   ② 写在普通正文里（描述**已实现**的能力，如「四个动作是两条线（S-221）」）
	//      → 那是**溯源**，合法。
	// 一律判「已交付即过期」会把 ② 也误报（2026-11-08 实测：S-221 / S-222 两处误报）。
	_ = filepath.Walk(manualDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || !strings.HasSuffix(path, ".md") {
			return nil
		}
		body, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		// 逐行扫：先判这行**是不是**在「现状边界」小节里，再决定要不要查交付态
		inBoundary := false
		for _, line := range strings.Split(string(body), "\n") {
			trimmed := strings.TrimSpace(line)
			if strings.HasPrefix(trimmed, "#") {
				// 小节标题：「现状边界」这类才查交付态；其余小节（如「功能说明」）是正文
				inBoundary = strings.Contains(trimmed, "现状边界")
				continue
			}
			for _, ref := range manualRefRE.FindAllString(line, -1) {
				if cited[ref] {
					continue
				}
				cited[ref] = true
				// **存在性**：扫整份登记簿（队列 / 已决策 / 已交付索引）——
				// 手册引用已交付编号**是合法的**（描述已实现的能力＝溯源）。
				if !mentioned[ref] {
					problems = append(problems, fmt.Sprintf("%s 引用的 %s 不在待办表中（笔误）", relToRoot(path), ref))
					continue
				}
				if !inBoundary {
					// 正文里的引用＝溯源，合法
					continue
				}
				// **现状边界**里的引用：必须是**未实施**的项。
				// 查「一、施工队列」+「二、已决策」两节的行（未实施边界就在那里）；
				// 不在这两节里 ⇒ 该编号只存在于「三、已交付（索引）」⇒ 已交付 ⇒ 边界过期。
				row, ok := rows[ref]
				if !ok {
					problems = append(problems, fmt.Sprintf("%s 仍把已交付的 %s 列为现状边界", relToRoot(path), ref))
					continue
				}
				if strings.Contains(row, "已交付") && !strings.Contains(row, "余") {
					// **整条已交付**（行里没写「余…」＝没有未完部分）却仍留在未实施边界里 → 手册那句已过期。
					// 反之，「P1 已交付；余 P2」这类**部分交付**行是本簿的常态（S-133 / S-142 / S-192 皆然），
					// 它仍是合法的未实施边界——旧判据只看「行含『已交付』」，会把这些全误报（本项改成要同时无「余」）。
					problems = append(problems, fmt.Sprintf("%s 仍把已交付的 %s 列为现状边界", relToRoot(path), ref))
				}
			}
		}
		return nil
	})
	// 设计册正文：只查存在性（引用已交付编号是溯源，合法）；90_输入稿 是历史，跳过
	designCited := 0
	_ = filepath.Walk(designDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		if !strings.HasSuffix(path, ".md") || strings.Contains(path, "90_输入稿") {
			return nil
		}
		body, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		for _, ref := range manualRefRE.FindAllString(string(body), -1) {
			// 设计册讲**目标态**：只查**存在性**——编号登记在册的任意位置（队列 / 已交付 / 子项）都算存在
			if !mentioned[ref] {
				problems = append(problems, fmt.Sprintf("%s 引用的 %s 不在待办表中（笔误）", relToRoot(path), ref))
			}
			designCited++
		}
		return nil
	})
	_ = designCited

	if len(problems) > 0 {
		sort.Strings(problems)
		return report.Check(label, false, strings.Join(problems, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("手册 %d 个编号（未交付）+ 设计册 %d 处引用（存在性）均通过", len(cited), designCited))
}

// ---------- 各项检查 ----------

// checkScriptsEntry 检查「Python 工具统一入口」是否存在。
//
// 这一项目的是**双实现期**不许只迁一半：Python 还在跑时入口必须在。
// 由 compliance.pythonEntry 开关控制——hermitix-orbit 彻底移除 Python 后把它置
// false 即可，否则这项会从 15/15 里掉出来。
func checkScriptsEntry(cfg *config.Config) report.Result {
	if !cfg.Compliance.PythonEntry {
		return report.Check("Python 工具统一入口 scripts/run_tool.py", true, "已配置 compliance.pythonEntry=false，不检查")
	}
	entry := filepath.Join(RepoRoot(), "tools", "scripts", "run_tool.py")
	return report.Check("Python 工具统一入口 scripts/run_tool.py", isFile(entry), relToRoot(entry))
}

func checkDecisions(cfg *config.Config) report.Result {
	label := "评审纪要（" + cfg.Compliance.DecisionsDir + "）"
	if cfg.Compliance.DecisionsDir == "" {
		return report.Check(label, true, "未配置 compliance.decisionsDir，跳过")
	}
	entries, err := os.ReadDir(filepath.Join(RepoRoot(), cfg.Compliance.DecisionsDir))
	if err != nil {
		return report.Check(label, false, "目录不存在")
	}
	count := 0
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".md") {
			count++
		}
	}
	return report.Check(label, count > 0, fmt.Sprintf("%d 篇", count))
}

// checkRoadmap 查「规划文档在不在」。
//
// 配置项是**逗号分隔的多个 glob**（filepath.Glob 不支持 **，故分目录存放要用多档模式显式列出，
// 默认值 "docs/*规划*.md,docs/*/*规划*.md" 覆盖一级与子目录两种存放）。任一档命中即算通过。
func checkRoadmap(cfg *config.Config) report.Result {
	patterns := strings.TrimSpace(cfg.Compliance.RoadmapGlob)
	label := "规划文档（" + patterns + "）"
	if patterns == "" {
		return report.Check(label, true, "未配置 compliance.roadmapGlob，跳过")
	}
	var names []string
	for _, pattern := range strings.Split(patterns, ",") {
		pattern = strings.TrimSpace(pattern)
		if pattern == "" {
			continue
		}
		matches, _ := filepath.Glob(filepath.Join(RepoRoot(), pattern))
		for _, m := range matches {
			names = append(names, relToRoot(m))
		}
	}
	if len(names) == 0 {
		return report.Check(label, false, "缺失")
	}
	sort.Strings(names)
	return report.Check(label, true, strings.Join(names, "、"))
}

func checkDockerfile() report.Result {
	// 只认仓库根的 Dockerfile；旧的候选路径 docs/<分类>/Dockerfile 早已不存在，
	// 文档分类改名更不该影响这条检查——留多余候选只会让报错信息误导人。
	candidates := []string{filepath.Join(RepoRoot(), "Dockerfile")}
	for _, path := range candidates {
		if isFile(path) {
			body, err := os.ReadFile(path)
			if err == nil {
				ok := strings.Contains(strings.ToLower(string(body)), "oraclelinux")
				detail := relToRoot(path)
				if !ok {
					detail = relToRoot(path) + "（未基于 oraclelinux）"
				}
				return report.Check("容器化 Dockerfile（oraclelinux）", ok, detail)
			}
		}
	}
	return report.Check("容器化 Dockerfile（oraclelinux）", false, "未找到 Dockerfile")
}

// checkJavaPackagePrefix 校验所有 Java 源码的 package 声明以 com.bb_docs 为前缀（用户 2026-11-15 约定）。
//
// 前缀是**组织唯一标识**：它决定类在这个世界上的全限定名（与其它组织发布到同一个
// classpath / 仓库时不会撞车）。走查一遍很便宜，却是「约定」——按规则 15 要机械校验。
func checkJavaPackagePrefix() report.Result {
	label := "Java 源码 package 前缀一律 com.bb_docs.hermitix.orbit"
	var bad []string
	var scanned int
	skipDirs := map[string]bool{"target": true, "node_modules": true, "var": true, ".git": true,
		"bin": true, "static": true, "frontend-dist": true}
	_ = filepath.Walk(RepoRoot(), func(path string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		if info.IsDir() {
			if skipDirs[info.Name()] {
				return filepath.SkipDir
			}
			return nil
		}
		if filepath.Ext(path) != ".java" {
			return nil
		}
		body, rerr := os.ReadFile(path)
		if rerr != nil {
			return nil
		}
		scanned++
		for _, line := range strings.Split(string(body), "\n") {
			trimmed := strings.TrimSpace(line)
			if !strings.HasPrefix(trimmed, "package ") {
				if trimmed == "" {
					continue
				}
				if strings.HasPrefix(trimmed, "//") {
					continue
				}
				break // 首个非空非注释行都不是 package 声明 ⇒ 无包声明
			}
			pkg := strings.TrimSpace(strings.TrimSuffix(strings.TrimPrefix(trimmed, "package "), ";"))
			if !strings.HasPrefix(pkg, javaPackagePrefix) {
				bad = append(bad, fmt.Sprintf("%s → %s", relToRoot(path), pkg))
			}
			break
		}
		return nil
	})
	if len(bad) > 0 {
		sort.Strings(bad)
		shown := bad
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false, strings.Join(shown, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个 .java 全部 com.bb_docs.hermitix.orbit 前缀", scanned))
}

// javaPackagePrefix 是约定的组织前缀（CLAUDE.md 第三十条，用户 2026-11-15 两次收敛：
// 前缀两次收敛（2026-11-15：com.bb_docs → 全前缀）后，2026-11-18 P1 再插 `.orbit` 项目段，本常量现校验 com.bb_docs.hermitix.orbit——包名是组织命名空间，
// **不随产品改名变**（S-300 重命名时 Java 包/目录明确豁免））。
const javaPackagePrefix = "com.bb_docs.hermitix.orbit"
func checkFileSize() report.Result {
	var oversized []string
	for _, root := range []string{
		filepath.Join(RepoRoot(), "app", "backend", "src"),
	} {
		if !isDir(root) {
			continue
		}
		_ = filepath.Walk(root, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			if strings.Contains(path, "__pycache__") {
				return nil
			}
			ext := filepath.Ext(path)
			if ext != ".groovy" && ext != ".java" && ext != ".py" {
				return nil
			}
			body, err := os.ReadFile(path)
			if err != nil {
				return nil
			}
			if lines := countLines(body); lines > maxSourceLines {
				oversized = append(oversized, fmt.Sprintf("%s(%d)", relToRoot(path), lines))
			}
			return nil
		})
	}
	if len(oversized) > 0 {
		sort.Strings(oversized)
		return report.Check(fmt.Sprintf("源码单文件 ≤ %d 行", maxSourceLines), false, "超限："+strings.Join(oversized, ", "))
	}
	return report.Check(fmt.Sprintf("源码单文件 ≤ %d 行", maxSourceLines), true, "全部达标")
}

func checkLogRotation() report.Result {
	path := filepath.Join(RepoRoot(), "app", "backend", "src", "main", "resources", "logback.xml")
	if !isFile(path) {
		return report.Check("日志按大小轮转（10MB/保留7天）", false, "缺少 logback.xml")
	}
	body, err := os.ReadFile(path)
	if err != nil {
		return report.Check("日志按大小轮转（10MB/保留7天）", false, "读取 logback.xml 失败")
	}
	text := string(body)
	hasRolling := strings.Contains(strings.ToLower(text), "rollingpolicy")
	lower := strings.ToLower(text)
	hasSize := strings.Contains(lower, "max-file-size") || strings.Contains(lower, "maxfilesize")
	return report.Check("日志按大小轮转（10MB/保留7天）", hasRolling && hasSize, boolDetail(hasRolling && hasSize, "已配置"))
}

// checkContainerDelivery 验「大阶段容器交付」能力齐备：编排文件 + deploy 任务。
//
// 只验**能力在不在**，不指定实现语言：deploy 已从 Python 迁到 Go，
// 原先硬编码要求 tools/scripts/tools/deploy.py 存在，删 Python 时就误报了。
// 现在按注册表判断（换语言不改这里）。
func checkContainerDelivery() report.Result {
	label := "大阶段容器交付（docker-compose + deploy 任务）"
	compose := filepath.Join(RepoRoot(), "docker-compose.yml")
	if !isFile(compose) {
		return report.Check(label, false, "缺失："+relToRoot(compose))
	}
	if _, ok := registry["deploy"]; !ok {
		return report.Check(label, false, "deploy 任务未注册到 hermitix-orbit-tool")
	}
	return report.Check(label, true, "docker-compose.yml + hermitix-orbit-tool deploy")
}

func checkCoverageGate(cfg *config.Config) report.Result {
	ratio, err := lineCoverage()
	if err != nil {
		return report.Check(fmt.Sprintf("单元测试覆盖率 ≥ 基线(%.0f%%)", cfg.Coverage.MinLineCoverage), false, "无报告，请先 --task test")
	}
	name := fmt.Sprintf("单元测试覆盖率 ≥ 基线(%.0f%%)", cfg.Coverage.MinLineCoverage)
	if ratio < cfg.Coverage.MinLineCoverage {
		return report.Check(name, false, fmt.Sprintf("%.2f%%", ratio))
	}
	return report.Check(name, true, fmt.Sprintf("%.2f%%", ratio))
}

// javaDocRE 匹配类级 javadoc 的开头。
var javaDocRE = regexp.MustCompile(`/\*\*`)

// classDeclRE 匹配顶层类型声明（class / interface / enum / record）。
var classDeclRE = regexp.MustCompile(`(?m)^(public\s+)?(final\s+|abstract\s+|sealed\s+)?(class|interface|enum|record)\s+\w+`)

// hasClassJavadoc 判断一个 Java 源文件是否给**顶层类型**写了类级 javadoc。
//
// 为什么不用「前 45 行内出现过 /**」：旧启发式会被**方法内的 javadoc**骗过——
// 文件开头随便写个方法注释、类本身没注释也判通过，于是「Java 源文件含类级注释」
// 这条门禁形同虚设。改为：定位顶层类型声明，回看它**上面紧邻的那段注释**
// （跳过空行与注解），那一段必须以 /** 开头——是类注释才作数。
func hasClassJavadoc(body string) bool {
	loc := classDeclRE.FindStringIndex(body)
	if loc == nil {
		// 没有顶层类型声明——不判缺失
		return true
	}
	prefix := body[:loc[0]]
	end := strings.LastIndex(prefix, "*/")
	if end < 0 {
		return false
	}
	start := strings.LastIndex(prefix[:end], "/**")
	if start < 0 {
		return false
	}
	// 注释块与类声明之间：只允许空白 / 注解 / 行注释
	for _, line := range strings.Split(prefix[end+2:], "\n") {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "@") || strings.HasPrefix(trimmed, "//") {
			continue
		}
		return false
	}
	return true
}

func checkChineseComments() report.Result {
	var missing []string
	for _, root := range []string{
		filepath.Join(RepoRoot(), "app", "backend", "src", "main", "java"),
		filepath.Join(RepoRoot(), "app", "modules"),
	} {
		if !isDir(root) {
			continue
		}
		var files []string
		_ = filepath.Walk(root, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			if strings.HasSuffix(path, ".java") {
				files = append(files, path)
			}
			return nil
		})
		sort.Strings(files)
		for _, path := range files {
			body, err := os.ReadFile(path)
			if err != nil {
				continue
			}
			if !hasClassJavadoc(string(body)) {
				missing = append(missing, relToRoot(path))
			}
		}
	}
	if len(missing) > 0 {
		sort.Strings(missing)
		shown := missing
		if len(shown) > 5 {
			shown = shown[:5]
		}
		return report.Check("Java 源文件含类级注释", false, "缺失："+strings.Join(shown, ", "))
	}
	return report.Check("Java 源文件含类级注释", true, "全部具备")
}

func checkPluginPackage() report.Result {
	label := "插件产物格式（plugin.json + 处理器类，jar）"
	dir := filepath.Join(RepoRoot(), "target", "plugins")
	if !isDir(dir) {
		return report.Check(label, true, "未生成，跳过")
	}
	jars, _ := filepath.Glob(filepath.Join(dir, "*.jar"))
	zips, _ := filepath.Glob(filepath.Join(dir, "*.zip"))
	archives := append(jars, zips...)
	sort.Strings(archives)
	if len(archives) == 0 {
		return report.Check(label, true, "未生成，跳过")
	}
	var problems []string
	for _, path := range archives {
		names, err := zipEntries(path)
		if err != nil {
			problems = append(problems, filepath.Base(path)+" 读取失败")
			continue
		}
		hasManifest := false
		hasClass := false
		for _, name := range names {
			if name == "module.json" {
				hasManifest = true
			}
			if strings.HasSuffix(name, ".class") {
				hasClass = true
			}
		}
		if !hasManifest {
			problems = append(problems, filepath.Base(path)+" 缺少 plugin.json")
		}
		if filepath.Ext(path) != ".jar" {
			problems = append(problems, filepath.Base(path)+" 不是 jar（插件产物已统一为 jar）")
		} else if !hasClass {
			problems = append(problems, filepath.Base(path)+" 是 jar 却没有 .class")
		}
	}
	if len(problems) > 0 {
		return report.Check(label, false, strings.Join(problems, "; "))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个插件产物", len(archives)))
}

// noSQLRE 匹配以 SQL 关键字开头的字符串字面量（源码里出现即违规，SQL 必须外置）。
var noSQLRE = regexp.MustCompile(`(?i)"(select|insert into|update [\w.]+ set|delete from|create table)\b`)

func checkNoSQLInSource() report.Result {
	label := "源码不含 SQL 字面量（已外置到 sql/*.sql）"
	roots := []string{
		filepath.Join(RepoRoot(), "app", "backend", "src", "main", "java"),
		filepath.Join(RepoRoot(), "app", "modules"),
		filepath.Join(RepoRoot(), "services", "agent", "src", "main", "java"),
	}
	var offenders []string
	for _, root := range roots {
		if !isDir(root) {
			continue
		}
		_ = filepath.Walk(root, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			if !strings.HasSuffix(path, ".java") {
				return nil
			}
			// M2-3 聚合后域测试随模块走——src/test 是测试夹具（种数据用 SQL 合法），只查生产源
			if strings.Contains(filepath.ToSlash(path), "/src/test/") {
				return nil
			}
			body, err := os.ReadFile(path)
			if err != nil {
				return nil
			}
			if noSQLRE.Match(body) {
				offenders = append(offenders, relToRoot(path))
			}
			return nil
		})
	}
	if len(offenders) > 0 {
		sort.Strings(offenders)
		shown := offenders
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false, "残留："+strings.Join(shown, ", "))
	}
	return report.Check(label, true, "全部已外置")
}

// bareAPICallRE 匹配 http.<方法>("路径")——捕获引号与路径，用于识别裸路径（不以 /api/ 开头）。
// 反引号不能出现在 Go 原生字符串里，故用双引号写法并转义。
var bareAPICallRE = regexp.MustCompile("http\\.(?:get|post|put|patch|del|delete|upload|stream)\\s*(?:<[^>]*>)?\\(\\s*([`\"'])(/[^`\"']*)")

func checkFrontendAPIPaths() report.Result {
	label := "前端接口路径均带 /api/ 前缀（无裸路径）"
	roots := []string{
		filepath.Join(RepoRoot(), "app", "modules"),
		filepath.Join(RepoRoot(), "app", "frontend", "src"),
	}
	var offenders []string
	for _, root := range roots {
		if !isDir(root) {
			continue
		}
		_ = filepath.Walk(root, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			ext := filepath.Ext(path)
			if ext != ".ts" && ext != ".tsx" {
				return nil
			}
			if strings.Contains(path, "node_modules") || strings.Contains(path, string(filepath.Separator)+"dist"+string(filepath.Separator)) {
				return nil
			}
			body, err := os.ReadFile(path)
			if err != nil {
				return nil
			}
			for _, line := range strings.Split(string(body), "\n") {
				trimmed := strings.TrimSpace(line)
				if strings.HasPrefix(trimmed, "//") || strings.HasPrefix(trimmed, "*") {
					continue
				}
				for _, m := range bareAPICallRE.FindAllStringSubmatch(line, -1) {
					if !strings.HasPrefix(m[2], "/api/") {
						offenders = append(offenders, fmt.Sprintf("%s: %s", relToRoot(path), m[2]))
					}
				}
			}
			return nil
		})
	}
	if len(offenders) > 0 {
		sort.Strings(offenders)
		shown := offenders
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false, "裸路径："+strings.Join(shown, ", "))
	}
	return report.Check(label, true, "全部带前缀")
}

func checkPermissionCodes(cfg *config.Config) report.Result {
	label := "接口权限码均已在清单/权限定义中声明"
	pluginDirs := cfg.Project.PluginDirs
	if len(pluginDirs) == 0 {
		return report.Check(label, true, "本项目无插件机制（project.pluginDirs 为空），跳过")
	}
	result, err := permaudit.Audit(RepoRoot(), pluginDirs)
	if err != nil {
		return report.Check(label, false, "审计失败："+err.Error())
	}
	if len(result.Missing) > 0 {
		return report.Check(label, false, "缺失："+strings.Join(result.Missing, ", "))
	}
	return report.Check(label, true, "全部已声明")
}

func checkKernelRoleAuthorization(cfg *config.Config) report.Result {
	label := "内核接口不引用权限码（改用 hasRole('ADMIN') 判定）"
	pluginDirs := cfg.Project.PluginDirs
	if len(pluginDirs) == 0 {
		return report.Check(label, true, "本项目无插件机制（project.pluginDirs 为空），跳过")
	}
	result, err := permaudit.Audit(RepoRoot(), pluginDirs)
	if err != nil {
		return report.Check(label, false, "审计失败："+err.Error())
	}
	if len(result.Kernel) > 0 {
		var details []string
		for _, code := range result.Kernel {
			details = append(details, code+"（"+result.Where["kernel:"+code]+"）")
		}
		return report.Check(label, false, strings.Join(details, "；"))
	}
	return report.Check(label, true, "内核未引用任何权限码")
}

// ---------- 小工具 ----------

func isDir(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.IsDir()
}

func countLines(body []byte) int {
	if len(body) == 0 {
		return 0
	}
	count := 1
	for _, b := range body {
		if b == '\n' {
			count++
		}
	}
	return count
}

func boolDetail(ok bool, yes string) string {
	if ok {
		return yes
	}
	return "未配置"
}

