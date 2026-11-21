package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 前端接口**作用域对账**（S-230）：插件页面调用的接口，其作用域判定必须与清单一致。
//
// ## 为什么要有这条检查
//
// 宿主前端判定「这个接口要不要补项目前缀」，判据是**运行时路由表**
// （`GET /api/v1/system/apis` 的 `Router.describe()`），而路由表的内容来自
// **插件清单里声明的接口路径**——清单路径自带作用域：
//
//	项目级：/api/v1/projects/{projectSlug}/{workType}/scenarios
//	平台级：/api/v1/artifacts
//
// 此前宿主里另有一份**手写**的白名单，那是**重复的第二份真源**，漏一条就出 bug：
// 选了工作空间后，宿主把 `/api/v1/artifacts` 补成项目级路径 → 404 → **制品库页报错**。
// 同形坑 S-192 已踩过一次（`/api/v1/perf-engines`），那次**只补了白名单、没改机制**，
// 于是同一个坑又踩了一次，且这次**同时坏了 4 条路径**。
//
// 机制改了，**漏登记与作用域错判仍可能发生**（新插件加接口时忘了声明，或声明了却写错作用域）。
// 这类问题**是静默的**：界面报错、路由 404，但没有任何一条构建期提示。
// 故封成自检（CLAUDE.md 铁律：约定要可机械校验）。
//
// ## 判据：**模拟宿主的判定，验证它打得中**
//
// 这条检查**不比对清单字面**，而是**复现宿主运行时的那一步**：
//
//	前端用方法 M 调裸路径 P
//	  ├─ P 命中某条**平台级**路由 ⇒ 宿主不补前缀 ⇒ 请求打 P
//	  └─ P 命中某条**项目级**路由（归一化后）⇒ 宿主补前缀 ⇒ 请求打 /projects/{slug}/{type}/P
//	⇒ 结论：宿主最终请求的 URL，必须**能被某条同方法的路由命中**。
//
// 这正是「选了工作空间后 404」的**充要条件**：
// 宿主补了前缀、但那条路径没有对应路由 ⇒ 404。
//
// 具体判三条：
// ① **路由不到**：宿主算出的最终 URL，**没有任何同方法的路由能命中** ⇒ 报错。
// ② **作用域歧义**：同一个裸路径**既**命中平台级路由、**又**命中项目级路由
//    ⇒ 宿主只会选一边（平台级优先），另一边永远打不到 ⇒ 报错。
// ③ **方法不匹配**：路径对得上，但**方法**没有对应路由（如清单只有 GET、前端发 DELETE）
//    ⇒ 路由到的是别的方法 ⇒ **405 但请求打过去必然 405** ⇒ 报错。
//
// **方法必须参与判定**：只看路径的话，清单里 `POST /artifacts` 会把
// 「删掉 `GET /artifacts` 声明」这种漏登记兜住 ⇒ 护栏形同虚设。
//
// **内核接口也在比对范围内**：插件页面确实调内核接口（如 `/api/v1/system/config`），
// 而内核接口**不在任何插件清单里**——故从**内核源码**扫出（`router.add(...)` 的路径字面量）。
// 它们一律是平台级（不含项目前缀）。
// 只查插件前端（宿主自己的页面走裸 http、不经作用域判定，不在范围内）。

// apiCallRE 匹配前端源码里的接口调用：`http.<方法>("路径")`。
//
// **只认紧跟方法名的字面量**：前端另有大量 `http.get(url)` 形态（路径在变量里），
// 那些**静态不可判定**，不纳入对账（否则误报满天飞）。
var apiCallRE = regexp.MustCompile(
	"http\\.(get|post|put|patch|del|delete|upload|stream)\\s*(?:<[^>]*>)?\\(\\s*(?:`(/api/v1/[^`]*)`|'(/api/v1/[^'\\s]*)'|\"(/api/v1/[^\"\\s]*)\")")

// projectPrefixRE 匹配**项目级**路径的固定段：`/api/v1/projects/{slug}/{workType}`。
var projectPrefixRE = regexp.MustCompile(`^/api/v1/projects/[^/]+/[^/]+`)

// templateVarRE 匹配前端模板字面量里的变量段（`${run.id}`）。
//
// 归一化成 `{var}` 后**当作路径模板**参与匹配——这样动态路径也能验证「路由得到」，
// 而不是把 `/api/v1/ops/runs/${runId}` 的**前缀**误当成一条完整路径。
var templateVarRE = regexp.MustCompile(`\$\{[^}]*\}`)

// complexExprRE 匹配**三元表达式**（`${cond ? 'a' : 'b'}`）。
//
// 这类路径的**段在运行时才确定**（如 `/phases/{id}/${rollback ? 'rollback' : 'advance'}`），
// **静态不可判定** ⇒ 跳过（不报、不算对账数）。
var complexExprRE = regexp.MustCompile(`\$\{[^}]*\?[^}]*\}`)

// nonASCIIRE 匹配非 ASCII 字符——接口路径里不会有，出现在路径里说明是注释里的简写。
var nonASCIIRE = regexp.MustCompile(`[^\x00-\x7F]`)

// templateVarSegmentRE 匹配路径模板里的**变量段**（`{id}` / `{var}`）。
var templateVarSegmentRE = regexp.MustCompile(`\{[^/}]+\}`)

// normalizeProjectPath 把清单里的项目级路径归一化成前端实际调用的裸路径。
//
//	/api/v1/projects/{projectSlug}/{workType}/scenarios → /api/v1/scenarios
//
// 与后端 `ProjectResolver` 的项目路径口径一致：项目级接口一律是
// 「项目 + 工作类型 + 业务路径」三段，前缀恰好两段。
func normalizeProjectPath(path string) string {
	if !projectPrefixRE.MatchString(path) {
		return path
	}
	m := projectPrefixRE.FindString(path)
	return "/api/v1" + path[len(m):]
}

// apiScopeManifest 插件清单里与接口作用域有关的字段。
type apiScopeManifest struct {
	ID  string `json:"id"`
	API []struct {
		Method string `json:"method"`
		Path   string `json:"path"`
	} `json:"api"`
}

// routeTemplate 一条接口路由（方法 + 路径模板）。
type routeTemplate struct {
	/** HTTP 方法（大写） */
	method string
	/** 原始路径（清单或内核源码里的写法） */
	raw string
	/** 归一化后的裸路径（项目级去掉 projects 段） */
	bare string
	/** 是否平台级 */
	platform bool
}

// checkFrontendAPIScope 对账前端调用的接口与清单声明的作用域。
//
// **复现宿主的判定**（见文件头「判据」）：算出宿主最终请求的 URL，验证它路由得到。
func checkFrontendAPIScope() report.Result {
	label := "前端接口作用域与清单声明一致（宿主补前缀后路由得到）"
	root := RepoRoot()
	entries, err := filepath.Glob(filepath.Join(root, "app", "modules", "*", "module.json"))
	kernelEntries, _ := filepath.Glob(filepath.Join(root, "app", "backend", "src", "main", "resources", "modules", "*", "module.json"))
	entries = append(entries, kernelEntries...)
	if err != nil || len(entries) == 0 {
		return report.Check(label, true, "没找到插件清单，跳过")
	}

	var routes []routeTemplate
	for _, entry := range entries {
		data, err := os.ReadFile(entry)
		if err != nil {
			continue
		}
		var m apiScopeManifest
		if err := json.Unmarshal(data, &m); err != nil {
			return report.Check(label, false,
				fmt.Sprintf("清单解析失败（%s）：%v", filepath.Base(entry), err))
		}
		for _, api := range m.API {
			if api.Path == "" {
				continue
			}
			isPlatform := !projectPrefixRE.MatchString(api.Path)
			routes = append(routes, routeTemplate{
				method:   strings.ToUpper(api.Method),
				raw:      api.Path,
				bare:     normalizeProjectPath(api.Path),
				platform: isPlatform,
			})
		}
	}
	// **内核接口**：不在任何插件清单里，但插件页面确实调它们（如 `/api/v1/system/config`）。
	// 从内核源码扫 `router.add(...)` 的路径字面量——它们一律是平台级（不含项目前缀）。
	for _, r := range kernelAPIRoutes(root) {
		routes = append(routes, routeTemplate{
			method: r.method, raw: r.path, bare: r.path, platform: true,
		})
	}
	if len(routes) == 0 {
		return report.Check(label, true, "没找到接口声明，跳过")
	}

	var problems []string
	checked := 0
	frontendRoot := filepath.Join(root, "app", "modules")
	_ = filepath.Walk(frontendRoot, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		ext := filepath.Ext(path)
		if ext != ".ts" && ext != ".tsx" {
			return nil
		}
		if strings.Contains(path, "node_modules") {
			return nil
		}
		body, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		for _, m := range apiCallRE.FindAllStringSubmatch(string(body), -1) {
			called := m[2]
			if called == "" {
				called = m[3]
			}
			if called == "" {
				called = m[4]
			}
			if called == "" {
				continue
			}
			method := normalizeMethod(m[1])
			// **三元表达式**的路径段静态不可判定 ⇒ 跳过
			if complexExprRE.MatchString(called) {
				continue
			}
			// **含中文**的路径不是接口路径——那是注释里的简写（如 `/api/v1/me/docs…`）
			if nonASCIIRE.MatchString(called) {
				continue
			}
			checked++
			// **剥离 query string**：路径判定只看路径部分（`?canvas=` 之类是查询参数）
			if idx := strings.Index(called, "?"); idx >= 0 {
				called = called[:idx]
			}
			// 模板字面量里的 `${...}` 归一化成 `{var}`——与清单里的 `{id}` 同形，
			// 于是动态路径也能按**模板**比对（而不是把前缀误当成完整路径）。
			called = templateVarRE.ReplaceAllString(called, "{var}")
			bare := strings.TrimSuffix(called, "/")

			// **末段是变量** ⇒ 该段运行时才确定（如 `/executions/{id}/{kind}`，
			// kind ∈ {report-doc, tuning-report}）——**静态不可判定**具体落在哪条路由。
			// 判据放宽为「同前缀族里有同方法的路由即可」：真漏登记时前缀族里一条都没有 ⇒ 照样报。
			if endsWithVarSegment(bare) {
				if hasRouteInFamily(bare, method, routes) {
					continue
				}
				problems = append(problems, fmt.Sprintf(
					"%s %s %s：末段为变量，清单里同前缀族无任何对应路由",
					relToRoot(path), method, called))
				continue
			}

			hostPlatform, hostProject, ambiguous := matchScope(bare, method, routes)
			switch {
			case ambiguous:
				// ② 作用域歧义：两条路由抢同一个裸路径请求
				problems = append(problems, fmt.Sprintf(
					"%s %s %s：裸路径既注册成平台级、又注册成项目级——两条路由抢同一个请求",
					relToRoot(path), method, called))
			case hostPlatform:
				// 宿主不补前缀 → 请求打原路径 → 命中平台级路由 ⇒ OK
			case hostProject:
				// 宿主补前缀 → 请求打 /projects/{slug}/{type}/… ⇒ 命中项目级路由 ⇒ OK
			default:
				// ① 路由不到：无论补不补前缀都没有对应路由
				problems = append(problems, fmt.Sprintf(
					"%s %s %s：清单里无对应接口声明（补前缀与否都路由不到）",
					relToRoot(path), method, called))
			}
		}
		return nil
	})

	sort.Strings(problems)
	problems = dedupeStrings(problems)
	if len(problems) > 0 {
		shown := problems
		if len(shown) > 10 {
			shown = shown[:10]
		}
		return report.Check(label, false,
			fmt.Sprintf("%d 处对不上（列前 %d）：%s", len(problems), len(shown), strings.Join(shown, "；")))
	}
	return report.Check(label, true,
		fmt.Sprintf("对账 %d 处调用，补前缀后均路由得到", checked))
}

// normalizeMethod 把前端的调用名归一成 HTTP 方法。
//
// `del` / `delete` → DELETE；`upload` → POST（multipart 上传走 POST）；
// `stream` → GET（SSE 用 GET 建立连接）。
func normalizeMethod(name string) string {
	switch strings.ToLower(name) {
	case "del", "delete":
		return "DELETE"
	case "upload":
		return "POST"
	case "stream":
		return "GET"
	case "get":
		return "GET"
	case "post":
		return "POST"
	case "put":
		return "PUT"
	case "patch":
		return "PATCH"
	default:
		return strings.ToUpper(name)
	}
}

// matchScope 判定裸路径命中了哪些作用域的路由（**限同方法**）。
//
// **与宿主同一套规则**（见 `frontend/src/api/scope.ts`）：
// 平台级判定是**精确优先、再模板匹配**；项目级判定是**归一化后的裸路径**同样两轮。
//
// **返回「两边各自命中没有」，不按平台级优先短路**——
// 因为**归一化撞车 ≠ 歧义**、**字面撞车 = 歧义**，两者要分开看：
//
//   - 归一化撞车：平台级 `/api/v1/policies` 与项目级
//     `/api/v1/projects/{slug}/{type}/policies`（归一化后同裸路径）。
//     本仓允许「**同一个处理器两种入口**」（靠 `ctx.project` 有无区分），
//     前端只调**裸路径**、宿主**平台级优先** ⇒ 裸路径永远打平台级那条 ⇒ **不是歧义**。
//   - 字面撞车：两条路由的**裸路径本身就是同一个**（项目级那条没走 projects 段）⇒
//     两条路由抢同一个请求 ⇒ **歧义**，必须报。
//
// 故：平台级命中时**仍要继续看项目级**；只有**项目级那条的字面裸路径**
// 与平台级**完全相同**（而非归一化撞车）才算歧义。
func matchScope(bare string, method string, routes []routeTemplate) (platform bool, project bool, ambiguous bool) {
	// 第一轮：精确
	for _, r := range routes {
		if r.method != method || r.bare != bare {
			continue
		}
		if r.platform {
			platform = true
		} else {
			project = true
			// 项目级这条的**原始路径**与平台级那条**字面相同** ⇒ 真歧义。
			// 只看 `bare` 不够——**归一化撞车**（项目级原路径带 projects 段）
			// 的 bare 也与平台级相同，但那是「同一处理器两种入口」，不是歧义。
			for _, p := range routes {
				if p.method == method && p.platform && p.raw == r.raw {
					ambiguous = true
				}
			}
		}
	}
	if platform || project {
		return platform, project, ambiguous
	}
	// 第二轮：模板匹配（`{id}` 匹配一段）
	for _, r := range routes {
		if r.method != method {
			continue
		}
		if !strings.Contains(r.bare, "{") && !strings.Contains(bare, "{") {
			continue
		}
		re := apiPathPattern(r.bare)
		if re == nil || !re.MatchString(bare) {
			continue
		}
		if r.platform {
			platform = true
		} else {
			project = true
		}
	}
	return platform, project, ambiguous
}

// endsWithVarSegment 判断路径的**末段**是不是变量段（`{var}`）。
func endsWithVarSegment(path string) bool {
	segs := strings.Split(strings.Trim(path, "/"), "/")
	if len(segs) == 0 {
		return false
	}
	last := segs[len(segs)-1]
	return strings.HasPrefix(last, "{") && strings.HasSuffix(last, "}")
}

// hasRouteInFamily 判断「去掉末段变量」后的前缀族里，有没有**同方法**的路由。
//
// 用途：末段是变量时（`/executions/{id}/{kind}`），该段运行时才确定，
// 静态判不出落在哪条路由——故放宽为「同前缀族里有路由即可」。
// 真漏登记时前缀族里**一条都没有**，照样报。
func hasRouteInFamily(path string, method string, routes []routeTemplate) bool {
	segs := strings.Split(strings.Trim(path, "/"), "/")
	if len(segs) == 0 {
		return false
	}
	for _, r := range routes {
		if r.method != method {
			continue
		}
		rsegs := strings.Split(strings.Trim(r.bare, "/"), "/")
		if len(rsegs) < len(segs) {
			continue
		}
		same := true
		for i := 0; i < len(segs)-1; i++ {
			if rsegs[i] != segs[i] && !strings.HasPrefix(rsegs[i], "{") {
				same = false
				break
			}
		}
		if same {
			return true
		}
	}
	return false
}

// apiPathPattern 把路径模板转成正则。
//
// `{id}` 这类**变量段**匹配「一段」；而**模板 vs 模板**时（前端 `/ops/runs/{var}`
// 对清单 `/ops/runs/{runId}`）变量段要能匹配另一段的变量名——故这里让变量段
// 兼容「一段普通字符」或「一段 `{...}` 变量」。
func apiPathPattern(template string) *regexp.Regexp {
	parts := templateVarSegmentRE.Split(template, -1)
	var b strings.Builder
	b.WriteString("^")
	for i, part := range parts {
		if i > 0 {
			// 变量段：匹配「一段」——普通字符或另一个变量名
			b.WriteString("(?:\\{[^/}]+\\}|[^/]+)")
		}
		b.WriteString(regexp.QuoteMeta(part))
	}
	b.WriteString("$")
	re, err := regexp.Compile(b.String())
	if err != nil {
		return nil
	}
	return re
}

// kernelRouteRE 匹配内核源码里 `router.add("GET", "/api/v1/…", …)` 的路径字面量。
var kernelRouteRE = regexp.MustCompile(`router\.(?:add|addPublic)\s*\(\s*"([A-Z]+)"\s*,\s*"(/api/v1/[^"]+)"`)

// kernelRoute 一条内核注册的接口。
type kernelRoute struct {
	method string
	path   string
}

// kernelAPIRoutes 扫出内核注册的接口（方法 + 路径）——它们一律是**平台级**。
func kernelAPIRoutes(root string) []kernelRoute {
	javaRoot := filepath.Join(root, "app", "backend", "src", "main", "java")
	var out []kernelRoute
	_ = filepath.Walk(javaRoot, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || filepath.Ext(path) != ".java" {
			return nil
		}
		body, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		for _, m := range kernelRouteRE.FindAllStringSubmatch(string(body), -1) {
			out = append(out, kernelRoute{method: m[1], path: m[2]})
		}
		return nil
	})
	return out
}

// dedupeStrings 去重（同一处可能命中多条正则）。
func dedupeStrings(items []string) []string {
	seen := map[string]bool{}
	out := make([]string, 0, len(items))
	for _, item := range items {
		if !seen[item] {
			seen[item] = true
			out = append(out, item)
		}
	}
	return out
}
