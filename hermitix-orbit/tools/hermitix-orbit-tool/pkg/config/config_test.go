package config

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

/**
 * **门禁基线的一处定义**：`coverage.minLineCoverage` 只在 `tools/config/defaults.yaml` 里写，
 * Go 的 `defaults()` 兜底值与它必须一致。
 *
 * <p>为什么值得一个测试：这个值曾在两处各写一个 84，谁也不引用谁——正是 CLAUDE.md
 * 第 16 条「一处定义」要防的那种分叉。分叉的后果不是报错，是**改了一处、另一处静默照旧**，
 * 门禁看起来还在、实际判据变了还不知道。</p>
 *
 * <p>兜底值只在 YAML 缺失时生效（loadYaml 容忍文件不存在），所以两者都得在；
 * 但必须相等，否则「删掉 defaults.yaml」这个动作会悄悄改掉门禁。</p>
 */
func TestCoverageGateStaysInSync(t *testing.T) {
	fromCode := defaults().Coverage.MinLineCoverage

	path := filepath.Join(repoRoot(t), "tools", "config", "defaults.yaml")
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("读 %s 失败：%v", path, err) // YAML 是入库文件，必须存在
	}
	fromYaml, ok := yamlValue(string(data), "coverage", "minLineCoverage")
	if !ok {
		t.Fatal("defaults.yaml 里没有 coverage.minLineCoverage——一处定义不能只剩代码兜底")
	}

	if fromCode != fromYaml {
		t.Errorf("门禁基线两处不一致：代码兜底 %v / defaults.yaml %v。"+
			"按「一处定义」，真实值在 defaults.yaml；改完请同步这两个数", fromCode, fromYaml)
	}
}

/**
 * 仓库根（以 `pom.xml` 为记）——与 `tasks.RepoRoot` 同一套找法；不能直接引它
 * （`config` 被 `tasks` 依赖，反向引会成环）。
 */
func repoRoot(t *testing.T) string {
	t.Helper()
	dir, err := os.Getwd()
	if err != nil {
		t.Fatalf("取工作目录失败：%v", err)
	}
	for i := 0; i < 8; i++ {
		if info, err := os.Stat(filepath.Join(dir, "pom.xml")); err == nil && !info.IsDir() {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	t.Fatalf("从 %s 向上找不到 pom.xml", dir)
	return ""
}

/** 最小可用的两级 YAML 取值：只认 `section:` 下的 `key: value`（与 parseYAML 同口径）。 */
func yamlValue(text, section, key string) (float64, bool) {
	inSection := false
	for _, line := range strings.Split(text, "\n") {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "#") {
			continue
		}
		if !strings.HasPrefix(line, " ") && !strings.HasPrefix(line, "\t") {
			inSection = strings.HasPrefix(trimmed, section+":")
			continue
		}
		if !inSection {
			continue
		}
		if strings.HasPrefix(trimmed, key+":") {
			var value float64
			raw := strings.TrimSpace(strings.TrimPrefix(trimmed, key+":"))
			if n, err := fmt.Sscan(raw, &value); err != nil || n != 1 {
				return 0, false
			}
			return value, true
		}
	}
	return 0, false
}
