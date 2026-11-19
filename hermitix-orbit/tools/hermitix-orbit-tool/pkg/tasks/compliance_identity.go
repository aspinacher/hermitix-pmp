package tasks

// checkNoOldNameResidue：产品改名后全仓无旧名残留（S-301 / CLAUDE.md 规则 15）。
//
// 由 tools/config/identity.yaml 驱动：`rename.applied: false` 时只提示「机制就位、待执行」
// （不拦合规——此刻仓里本来就是旧名）；`applied: true` 后强制：除白名单（决策记录 / memory /
// 重命名机制册 / rename 任务自身 / identity.yaml）外，任何文件不得再出现旧名裸词。
//
// 判定用**计数差**：from 总出现数 −（to + toNoHyphen + com.bb_docs.from 内含的 from）
// = 真正的游离旧名（to / toNoHyphen / 包名都以 from 为子串，是合法的）。

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
)

func checkNoOldNameResidue() report.Result {
	identity := filepath.Join(RepoRoot(), "tools", "config", "identity.yaml")
	body, err := os.ReadFile(identity)
	if err != nil {
		return report.Check("identity.yaml 存在（重命名机制真源）", false, "缺 tools/config/identity.yaml——S-301 机制未落地")
	}
	text := string(body)
	product := yamlScalar(text, "name")
	from := yamlScalar(text, "from")
	applied := strings.Contains(text, "applied: true")
	if product == "" || from == "" || from == product {
		return report.Check("identity.yaml 可解析（name/from）", false, "name 或 rename.from 缺失/相同")
	}
	if !applied {
		return report.Check("旧名残留检查（identity 驱动）", true,
			fmt.Sprintf("机制就位：rename %s → %s 尚未执行（applied: false），执行后本检查转强制", from, product))
	}
	files, err := gitTrackedFiles()
	if err != nil {
		return report.Check("旧名残留检查（identity 驱动）", false, "git ls-files 失败："+err.Error())
	}
	whitelist := []string{
		"docs/09_决策记录/", ".claude/memory/",
		"docs/08_设计文档/37_重命名机制.md",
		"tools/hermitix-orbit-tool/pkg/tasks/rename.go",
		"tools/config/identity.yaml",
	}
	toNoHyphen := strings.ReplaceAll(product, "-", "")
	var bad []string
	for _, rel := range files {
		skip := false
		for _, w := range whitelist {
			if strings.HasPrefix(rel, w) {
				skip = true
				break
			}
		}
		if skip {
			continue
		}
		path := filepath.Join(RepoRoot(), filepath.FromSlash(rel))
		ext := strings.ToLower(filepath.Ext(path))
		if skipExts[ext] {
			continue
		}
		bodyBytes, rerr := os.ReadFile(path)
		if rerr != nil || !isMostlyText(bodyBytes) {
			continue
		}
		content := string(bodyBytes)
		residue := strings.Count(content, from) - strings.Count(content, product) -
			strings.Count(content, toNoHyphen) - strings.Count(content, "com.bb_docs."+from)
		if residue > 0 {
			bad = append(bad, fmt.Sprintf("%s(%d)", rel, residue))
		}
	}
	if len(bad) > 0 {
		sort.Strings(bad)
		shown := bad
		if len(shown) > 8 {
			shown = shown[:8]
		}
		return report.Check(fmt.Sprintf("无旧名残留（%s）", from), false,
			fmt.Sprintf("%d 个文件仍有旧名：%s", len(bad), strings.Join(shown, "；")))
	}
	return report.Check(fmt.Sprintf("无旧名残留（%s）", from), true,
		fmt.Sprintf("全仓仅剩 %s / 包名 / 库名连写", product))
}

// yamlScalar 从极简 YAML（两级缩进）里取 key 的标量值——identity.yaml 只有几行，
// 不为此引依赖；同 key 取第一处命中（product.name 与 rename.from 不同名，互不干扰）。
func yamlScalar(text, key string) string {
	for _, line := range strings.Split(text, "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(trimmed, key+":") {
			value := strings.TrimSpace(strings.TrimPrefix(trimmed, key+":"))
			return strings.Trim(value, "\"")
		}
	}
	return ""
}
