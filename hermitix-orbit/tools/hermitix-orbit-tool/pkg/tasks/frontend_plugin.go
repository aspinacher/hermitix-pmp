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

// 前端插件的两条机械校验（T-18 P0）——**纯护栏，不改运行时**。
//
// **为什么先做这两条**：T-18 的其余各期（前端件独立构建 / 随 jar 分发 / 独立启停）
// 都要动构建链与装配链，风险都不低。而下面这两条是**现状就有的静默失败面**：
//
// ① **route key 三方对齐**——`plugin.json` 的 `frontend.routes[].key`、
//    插件的 `frontend/src/pages.ts` 导出的 key、以及（将来）前端 manifest 的组件 key，
//    是**三份声明**，彼此**没有机械校验**。任一处漏登记，运行期只给一句
//    「页面未随本次构建打包」（`PluginPage.tsx`），**不是白屏、不是报错**——
//    用户看到的是「功能坏了」，排查时先怀疑代码再怀疑配置。
//    **实测踩到过**：ops 的 `pages.ts` 曾有悬空的 `./OpsPools` 导入，前端 build 直接失败。
//
// ② **前端单文件 ≤ 500 行**——现有的 500 行门禁**只扫 `.java` / `.py` / `.groovy`**，
//    **不扫 `.ts` / `.tsx`**。前端文件超限是**合规盲区**：现仓 15 个前端文件超 500 行
//    （最大 `PerfScenarioEditor.tsx` 2789 行），而门禁一条都不报。
//
// **口径**：② 用 **ratchet**（存量登记在册、逐个消化）而不是「一刀切」——
// 存量 15 个文件若直接判 FAIL，checks 一加就红、无人能推进；ratchet 的做法是
// **登记基线 + 只拦新增**，让存量按 T-18 P4 逐个拆掉，拆掉一个基线降一个。

// 前端单文件行数上限（与后端一致：maxSourceLines）。
const maxFrontendLines = 500

// 前端超限文件的**存量基线**（ratchet）。
//
// **口径**：行数用本工具的 `countLines`（= 内容里的换行数 + 1，与后端门禁**同一个函数**）。
// `wc -l` 数的是换行符个数，末尾无换行时少 1——**别用 wc 的数填这里**，会差 1。
//
// **怎么维护**：① 某个文件被拆到 ≤500 行后，**从这里删掉它**（基线降）；
// ② 新增超限文件**不许登记**（那是倒退）——直接判 FAIL。
//
// **为什么登记具体的文件名 + 行数**：只登记文件名的话，文件变长了也不会报（
// 「已经超了，再超一点没关系」——正是 ratchet 要防的）。记上限值才能守住「只降不升」。
// S-298（2026-11-15）：Projects/MockScriptIde/OpsPipelines/BoardView 四条基数随
// 「表单填充移入打开后 effect」的修复上抬——destroyOnHidden 弹窗的 form 实例常断，
// 修复要求每个弹窗补一个 open effect（净增 9~24 行）；上抬已是最小面，拆分另登记。
var frontendLineBaselines = map[string]int{
	"app/frontend/src/layout/AppLayout.tsx":              508,
	"app/frontend/src/pages/LayoutDesigner.tsx":         1171,
	"app/frontend/src/pages/Projects.tsx":                1002,
	"app/plugins/defect/frontend/src/DefectDetail.tsx":                650,
	"app/plugins/defect/frontend/src/DefectList.tsx":                  823,
	"app/plugins/mock/frontend/src/MockScriptIde.tsx":                  1233,
	"app/plugins/ops/frontend/src/OpsDevices.tsx":                     600,
	"app/plugins/ops/frontend/src/OpsPipelines.tsx":                   558,
	"app/plugins/project-board/frontend/src/BoardView.tsx":             908,
	"app/plugins/project-board/frontend/src/NoteCanvas.tsx":            657,
	"app/plugins/project-board/frontend/src/NoteWall.tsx":              792,
	"app/plugins/spec-performance/frontend/src/PerfRecordDetail.tsx":   599,
	"app/plugins/spec-performance/frontend/src/PerfRecords.tsx":        673,
	"app/plugins/spec-performance/frontend/src/PerfSceneEditor.tsx":    634,
}

// routeKeyRE 抽 `pages.ts` 里登记的 route key。
//
// `pages.ts` 的形态是 `export default { 'key': lazy(() => import('./X')), … }`
// ——**键一律带引号**（TS 的对象字面量键名惯例），故按「引号 + 标识符 + 引号」抽。
// 注释里的同形文本要先剥掉（否则注释里的示例 key 会被当成真声明）。
var routeKeyRE = regexp.MustCompile(`['"]([A-Za-z0-9_.\-]+)['"]\s*:`)

// checkFrontendRouteKeys 校验 route key 三方对齐：
// `plugin.json` 的 `frontend.routes[].key` ↔ `pages.ts` 导出的 key。
//
// **判据**：
// - 清单声明了 key、pages.ts 里没有 → **清单多**（页面进不来，菜单点进去是「未打包」提示）
// - pages.ts 里有 key、清单里没有 → **pages 多**（页面代码在，但宿主不知道它的路由）
// 两种都要报错——它们是同一件事的两面（两份声明不同步）。
func checkFrontendRouteKeys() report.Result {
	label := "前端路由 key 三方对齐（清单 ↔ pages.ts）"
	root := RepoRoot()
	entries, err := filepath.Glob(filepath.Join(root, "app", "plugins", "*", "plugin.json"))
	if err != nil || len(entries) == 0 {
		return report.Check(label, true, "没找到插件清单，跳过")
	}

	var problems []string
	total := 0
	for _, entry := range entries {
		manifestKeys, err := manifestRouteKeys(entry)
		if err != nil {
			return report.Check(label, false, fmt.Sprintf("清单解析失败（%s）：%v", filepath.Base(entry), err))
		}
		pagesPath := filepath.Join(filepath.Dir(entry), "frontend", "src", "pages.ts")
		pageKeys, err := pageRouteKeys(pagesPath)
		if err != nil {
			return report.Check(label, false, fmt.Sprintf("pages.ts 解析失败（%s）：%v", relToRoot(pagesPath), err))
		}
		total += len(manifestKeys)

		for _, key := range sortedKeys(manifestKeys) {
			if !pageKeys[key] {
				problems = append(problems, fmt.Sprintf("%s 清单声明了路由「%s」但 pages.ts 里没有",
					filepath.Base(filepath.Dir(entry)), key))
			}
		}
		for _, key := range sortedKeys(pageKeys) {
			if !manifestKeys[key] {
				problems = append(problems, fmt.Sprintf("%s 的 pages.ts 登记了「%s」但清单里没有这条路由",
					filepath.Base(filepath.Dir(entry)), key))
			}
		}
	}
	if len(problems) > 0 {
		sort.Strings(problems)
		return report.Check(label, false, strings.Join(problems, "；"))
	}
	return report.Check(label, true, fmt.Sprintf("%d 个路由 key 全部对齐", total))
}

// manifestRouteKeys 读清单里 `frontend.routes[].key`。
func manifestRouteKeys(manifestPath string) (map[string]bool, error) {
	data, err := os.ReadFile(manifestPath)
	if err != nil {
		return nil, err
	}
	var m pluginManifest
	if err := json.Unmarshal(data, &m); err != nil {
		return nil, err
	}
	keys := map[string]bool{}
	for _, r := range m.Frontend.Routes {
		if r.Key != "" {
			keys[r.Key] = true
		}
	}
	return keys, nil
}

// pageRouteKeys 读 `pages.ts` 里登记的 route key。
//
// **文件不存在不是错**：插件可能没有前端（如只有后端接口的插件）——
// 那就返回空集合，清单那边也不该声明路由，两边自然对齐。
func pageRouteKeys(pagesPath string) (map[string]bool, error) {
	keys := map[string]bool{}
	if !isFile(pagesPath) {
		return keys, nil
	}
	body, err := os.ReadFile(pagesPath)
	if err != nil {
		return nil, err
	}
	// **先剥注释**：注释里的示例 key 不是声明（否则「文档里写了例子」会被误判成真路由）。
	for _, line := range strings.Split(string(body), "\n") {
		if idx := strings.Index(line, "//"); idx >= 0 {
			line = line[:idx]
		}
		for _, match := range routeKeyRE.FindAllStringSubmatch(line, -1) {
			keys[match[1]] = true
		}
	}
	return keys, nil
}

// checkFrontendFileSize 校验前端单文件 ≤ 500 行（ratchet 口径）。
//
// **与后端门禁的差别**：后端是「一刀切」（没有超限文件），前端**有 15 个存量超限文件**——
// 直接判 FAIL 会让 checks 一加就红、无人能推进。故用 **ratchet**：
// 存量按 `frontendLineBaselines` 登记（记**上限值**，不是只记文件名——
// 只记文件名的话，文件变长了也不报，正是要防的那种「反正已经超了」）；
// **新增超限文件直接 FAIL**；存量文件**超过登记值**也 FAIL（只降不升）。
func checkFrontendFileSize() report.Result {
	label := fmt.Sprintf("前端单文件 ≤ %d 行（ratchet）", maxFrontendLines)
	root := RepoRoot()
	roots := []string{
		filepath.Join(root, "app", "frontend", "src"),
		filepath.Join(root, "app", "frontend", "shared", "src"),
		filepath.Join(root, "app", "plugins"),
	}

	var problems []string
	seen := map[string]bool{}
	for _, dir := range roots {
		if !isDir(dir) {
			continue
		}
		_ = filepath.Walk(dir, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			if strings.Contains(path, "node_modules") || strings.Contains(path, "__pycache__") {
				return nil
			}
			ext := filepath.Ext(path)
			if ext != ".ts" && ext != ".tsx" {
				return nil
			}
			body, err := os.ReadFile(path)
			if err != nil {
				return nil
			}
			lines := countLines(body)
			if lines <= maxFrontendLines {
				return nil
			}
			rel := relToRoot(path)
			if seen[rel] {
				return nil
			}
			seen[rel] = true
			baseline, known := frontendLineBaselines[rel]
			switch {
			case !known:
				problems = append(problems, fmt.Sprintf("%s(%d) 超限且未登记基线", rel, lines))
			case lines > baseline:
				problems = append(problems, fmt.Sprintf("%s(%d) 超过登记基线 %d（只降不升）", rel, lines, baseline))
			}
			return nil
		})
	}

	// 基线里登记了、但文件已经不超限（或文件没了）→ **基线该降了**。
	// 这不是错，是「拆完了该销账」——但要报出来，否则基线会永远留在那儿（越留越松）。
	var stale []string
	for rel := range frontendLineBaselines {
		path := filepath.Join(root, filepath.FromSlash(rel))
		if !isFile(path) {
			stale = append(stale, fmt.Sprintf("%s（文件已不在）", rel))
			continue
		}
		body, err := os.ReadFile(path)
		if err != nil {
			continue
		}
		if lines := countLines(body); lines <= maxFrontendLines {
			stale = append(stale, fmt.Sprintf("%s（已拆到 %d 行，请从基线里删掉）", rel, lines))
		}
	}

	if len(problems) > 0 {
		sort.Strings(problems)
		return report.Check(label, false, strings.Join(problems, "；"))
	}
	if len(stale) > 0 {
		sort.Strings(stale)
		return report.Check(label, true,
			fmt.Sprintf("%d 个存量文件仍超限（在基线内）；待销账：%s", len(frontendLineBaselines)-len(stale), strings.Join(stale, "；")))
	}
	return report.Check(label, true, "全部达标")
}

// sortedKeys 取 map 的键并排序（保证报错信息稳定）。
func sortedKeys(set map[string]bool) []string {
	out := make([]string, 0, len(set))
	for k := range set {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}
