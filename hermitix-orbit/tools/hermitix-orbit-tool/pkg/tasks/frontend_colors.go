package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

// 前端**硬编码颜色**的 ratchet 基线（S-232 P3）。
//
// **为什么要管**：暗色模式（S-232 P2）下，写死的 '#fff' / '#f0f0f0' 会在夜里变成刺眼的白条。
// 正确做法是取 antd 令牌（`theme.useToken()`）——**令牌随明暗与主色自动变**。
// 但全仓已有 250 多处硬编码，一次性改完不现实、也不可验收，故用 **ratchet**：
// 存量按「文件 → 处数」登记（记**上限值**——只记文件名的话，文件里再加一处也不会报）；
// **新增超限文件直接 FAIL**；存量文件**超过登记值**也 FAIL（只降不升）。
//
// **怎么维护**：某个文件清干净了 ⇒ 从这里删掉它（基线降）。
//
// **口径**：只扫源码（不含 node_modules / 构建产物）；排除注释行；
// 「业务色」（便签色板 / 图表序列色 / 状态色）**不计入**——它们不是主题色，
// 改成令牌反而丢语义（便签就该是那个颜色）。
var frontendColorBaselines = map[string]int{
	"app/frontend/shared/src/CodeEditor.tsx": 1,
	"app/frontend/shared/src/ConceptHint.tsx": 1,
	"app/frontend/shared/src/Markdown.tsx": 5,
	"app/frontend/shared/src/charts.tsx": 19,
	"app/frontend/shared/src/error.tsx": 4,
	"app/frontend/shared/src/grafana.tsx": 3,
	"app/frontend/shared/src/index.ts": 2,
	"app/frontend/shared/src/markdown/MilkdownEditor.tsx": 8,
	"app/frontend/src/layout/AppLayout.tsx": 2,
	"app/frontend/src/layout/MenuSearch.tsx": 4,
	"app/frontend/src/layout/ThemeSettingsModal.tsx": 1,
	"app/frontend/src/pages/LayoutDesigner.tsx": 22,
	"app/frontend/src/pages/Login.tsx": 1,
	"app/frontend/src/pages/Projects.tsx": 1,
	"app/frontend/src/pages/SystemConfig.tsx": 1,
	"app/frontend/src/pages/configSections.ts": 4,
	"app/frontend/src/theme/theme.ts": 15,
	"app/modules/artifact/frontend/src/ArtifactCategories.tsx": 4,
	"app/modules/diagnosis/frontend/src/DiagRulesModal.tsx": 1,
	"app/modules/delivery/frontend/src/DocShare.tsx": 2,
	"app/modules/delivery/frontend/src/editors/DrawEditor.tsx": 5,
	"app/modules/delivery/frontend/src/editors/MindMapEditor.tsx": 1,
	"app/modules/delivery/frontend/src/editors/SurveyEditor.tsx": 1,
	"app/modules/delivery/frontend/src/editors/TableEditor.tsx": 2,
	"app/modules/delivery/frontend/src/KnowledgeBoard.tsx": 1,
	"app/modules/delivery/frontend/src/PlanList.tsx": 5,
	"app/modules/ops/frontend/src/OpsResourceBrowser.tsx": 3,
"app/modules/project-board/frontend/src/BoardShare.tsx": 4,
	"app/modules/project-board/frontend/src/BoardView.tsx": 6,
	"app/modules/project-board/frontend/src/CalendarModals.tsx": 6,
	"app/modules/project-board/frontend/src/CalendarView.tsx": 30,
	"app/modules/project-board/frontend/src/NoteCanvas.tsx": 32,
	"app/modules/project-board/frontend/src/NoteGroupRail.tsx": 6,
	"app/modules/project-board/frontend/src/NoteMinimap.tsx": 6,
	"app/modules/project-board/frontend/src/NotePalette.tsx": 2,
	"app/modules/project-board/frontend/src/NoteWall.tsx": 5,
	"app/modules/project-board/frontend/src/TodoComments.tsx": 1,
	"app/modules/spec-performance/frontend/src/PerfPlanEditor.tsx": 1,
	"app/modules/spec-performance/frontend/src/PerfRecordDetail.tsx": 4,
	"app/modules/spec-performance/frontend/src/PerfRecords.tsx": 6,
	"app/modules/spec-performance/frontend/src/PerfSceneEditor.tsx": 3,
	"app/modules/spec-performance/frontend/src/PerfTrendChart.tsx": 5,
	"app/modules/spec-performance/frontend/src/ScriptEditorOptions.tsx": 8,
	"app/modules/spec-performance/frontend/src/ScriptEditorModal.tsx": 3,
	"app/modules/spec-performance/frontend/src/scenarioModel.tsx": 8,
	"app/modules/spec-performance/frontend/src/useScriptEditor.tsx": 1,
}

// hardcodedColorRE 匹配前端源码里的**硬编码颜色**（`#rgb` / `#rrggbb` / `rgb()` / `rgba()`）。
var hardcodedColorRE = regexp.MustCompile(`#[0-9a-fA-F]{3,8}\b|rgba?\([^)]*\)`)

// checkFrontendHardcodedColors 校验前端硬编码颜色**只减不增**（ratchet，S-232 P3）。
//
// **为什么要管**：暗色模式（S-232 P2）下，写死的 `'#fff'` / `'#f0f0f0'` 会在夜里变成刺眼的白条。
// 正确做法是取 antd 令牌（`theme.useToken()`）——**令牌随明暗与主色自动变**。
//
// **口径**：只扫源码（不含 node_modules / 构建产物）；排除注释行与 `var(--…)` 引用。
//
// **业务色不算**（便签色板 / 图表序列色 / 状态色）——它们不是主题色，
// 改成令牌反而丢语义（便签就该是那个颜色）。本检查只管**数量**，
// 不判断某个色值「该不该换」——那要人看。
func checkFrontendHardcodedColors() report.Result {
	label := "前端硬编码颜色只减不增（ratchet）"
	root := RepoRoot()
	roots := []string{
		filepath.Join(root, "app", "frontend", "src"),
		filepath.Join(root, "app", "frontend", "shared", "src"),
		filepath.Join(root, "app", "modules"),
	}

	counts := map[string]int{}
	for _, dir := range roots {
		if !isDir(dir) {
			continue
		}
		_ = filepath.Walk(dir, func(path string, info os.FileInfo, err error) error {
			if err != nil || info.IsDir() {
				return nil
			}
			ext := filepath.Ext(path)
			if ext != ".ts" && ext != ".tsx" {
				return nil
			}
			if strings.Contains(path, "node_modules") || strings.Contains(path, "__pycache__") {
				return nil
			}
			body, err := os.ReadFile(path)
			if err != nil {
				return nil
			}
			n := 0
			for _, line := range strings.Split(string(body), "\n") {
				trimmed := strings.TrimSpace(line)
				if strings.HasPrefix(trimmed, "//") || strings.HasPrefix(trimmed, "*") ||
					strings.HasPrefix(trimmed, "/*") {
					continue
				}
				if strings.Contains(line, "var(--") {
					continue
				}
				n += len(hardcodedColorRE.FindAllString(line, -1))
			}
			if n > 0 {
				counts[relToRoot(path)] = n
			}
			return nil
		})
	}

	var problems []string
	for rel, n := range counts {
		baseline, known := frontendColorBaselines[rel]
		switch {
		case !known:
			problems = append(problems, fmt.Sprintf("%s(%d) 有硬编码颜色且未登记基线", rel, n))
		case n > baseline:
			problems = append(problems, fmt.Sprintf("%s(%d) 超过登记基线 %d（只减不增）", rel, n, baseline))
		}
	}
	// 基线里登记了、但文件已没有硬编码颜色 ⇒ **基线该降了**——报出来，否则基线会永远留着。
	var stale []string
	for rel := range frontendColorBaselines {
		if counts[rel] == 0 {
			stale = append(stale, fmt.Sprintf("%s（已清干净，请从基线里删掉）", rel))
		}
	}
	sort.Strings(problems)
	sort.Strings(stale)

	total := 0
	for _, n := range counts {
		total += n
	}
	if len(problems) > 0 {
		shown := problems
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(label, false,
			fmt.Sprintf("%d 个文件对不上（列前 %d）：%s", len(problems), len(shown), strings.Join(shown, "；")))
	}
	detail := fmt.Sprintf("存量 %d 处 / %d 个文件，只减不增", total, len(counts))
	if len(stale) > 0 {
		detail += fmt.Sprintf("；基线待销账 %d 项：%s", len(stale), strings.Join(stale, "；"))
	}
	return report.Check(label, true, detail)
}
