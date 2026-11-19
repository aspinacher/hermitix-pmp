package tasks

import (
	"fmt"
	"sort"
	"strings"
)

// 插件 → 冒烟批次的映射（S-214）。
//
// **为什么要有**：增量验证要能说清「改了插件 X，该跑哪个批次」。批次是**冒烟的
// 最小可跑单位**（`api_smoke --only <批次>`），但一个批次往往覆盖多个插件
// （`business` 就含缺陷 / 迭代 / 报告 / 挡板四域）——故这里是「插件 → 批次」的
// **多对多**关系：一个插件可能落在多个批次里。
//
// **这份表是「人工声明」的**（不像测试类那样能从目录结构推出来——冒烟批次是按
// **验证意图**分的，不是按代码目录分的）。故它必须**跟着代码一起维护**：插件新增
// 能力时，往对应批次里加一行；插件改名时改这一处。
//
// **漏了会怎样**：新插件没登记 → 改它之后 `--only` 跑不到对应批次 → 该验的没验。
// 这是「漏」比「多」危险的方向，故登记时宁可**多列一个批次**。

// pluginSmokeBatches 声明「插件 → 该插件相关的冒烟批次」。
var pluginSmokeBatches = map[string][]string{
	// —— 内核 ——
	"audit":    {"infra", "platform"},
	"rbac":     {"infra", "platform"},
	"auth":     {"auth", "platform"}, // auth 是内核的 SSO 域，对应批次 auth
	"policy":   {"platform"},
	"project-board": {"wall", "workspace", "platform"},
	"notification":  {"infra", "realtime"},
	"docs":     {"workspace"},
	"note":     {"wall", "workspace"},
	"knowledge": {"wall"},
	"daily":    {"wall"},
	"diagnosis": {"wall"},
	"mock":     {"business"}, // 挡板（业务批次里跑）

	// —— 缺陷域 ——
	"defect":         {"business"},
	"spec-automation": {"business"},
	"spec-frontend":  {"business"},
	"spec-security":  {"business"},
	"testcase":       {"business"},
	"report":         {"business"},

	// —— 性能域 ——
	"spec-performance": {"engine", "perf"},
	"executor":        {"perf"},

	// —— 运维域 ——
	"ops":      {"ops"},
	"artifact": {"ops"}, // 制品库经 ops 的路径冒烟（ops 那批覆盖上传/下载/删除）
	"dataset":  {"dataset"}, // 测试数据集（S-220 MVP）：登记/导入脱敏/下载
	"chaos":    {"wall"},

	// —— 占位插件（无对外接口，冒烟不涉及）——
	"precise": {},
	"replay": {},
	"plan":   {"workspace"}, // 计划钩子口在 workspace 批次
}

// smokeBatchesForPlugins 算出「这些插件涉及哪些冒烟批次」。
//
// 返回的批次**去重且有序**（顺序按批次定义顺序，便于日志好读）。
func smokeBatchesForPlugins(ids []string) []string {
	want := map[string]bool{}
	for _, id := range ids {
		for _, b := range pluginSmokeBatches[id] {
			want[b] = true
		}
	}
	// 按批次定义顺序输出（apiSmokeBatches 的顺序），不按字母序——
	// 冒烟有依赖顺序（infra 先于业务），顺序乱了可能误报。
	var out []string
	for _, b := range apiSmokeBatches {
		if want[b.name] {
			out = append(out, b.name)
		}
	}
	// 定义顺序里没有的批次（映射表写了但批次不存在）→ 排到最后，避免静默丢。
	var extra []string
	for b := range want {
		found := false
		for _, known := range apiSmokeBatches {
			if known.name == b {
				found = true
				break
			}
		}
		if !found {
			extra = append(extra, b)
		}
	}
	sort.Strings(extra)
	return append(out, extra...)
}

// unknownPluginInSmokeMap 列出「映射表里没有登记的插件」。
//
// 用于**自检**：插件新增了却忘了登记 → 这里能查出来（漏登记 = 改它之后冒烟跑不到）。
func unknownPluginInSmokeMap() []string {
	names, err := pluginDirs(pluginSrcRoot())
	if err != nil {
		return nil
	}
	var out []string
	for _, name := range names {
		if _, ok := pluginSmokeBatches[name]; !ok {
			out = append(out, name)
		}
	}
	sort.Strings(out)
	return out
}

// smokeOnlyForPlugins 拼出 `api_smoke --only` 的参数值。
func smokeOnlyForPlugins(ids []string) (string, error) {
	batches := smokeBatchesForPlugins(ids)
	if len(batches) == 0 {
		return "", fmt.Errorf("这些插件没有对应的冒烟批次（改动面：%s）——请人工指定 --only",
			strings.Join(ids, ", "))
	}
	return strings.Join(batches, ","), nil
}
