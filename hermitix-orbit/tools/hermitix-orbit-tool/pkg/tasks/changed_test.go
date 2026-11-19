package tasks

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 增量发布的**改动面判据**（S-214）的自测。
//
// 这些是「判据」不是「实现细节」：判据错了会漏打（改了没生效）或多打（白花时间），
// 两者的症状都很难从外面看出来，故必须钉住。

// TestPluginSmokeMapCoversAllPlugins 每个插件都要登记冒烟批次。
//
// **漏登记是静默的**：改了那个插件之后 `--changed` 一个批次都不跑，却显示「全部通过」。
func TestPluginSmokeMapCoversAllPlugins(t *testing.T) {
	missing := unknownPluginInSmokeMap()
	if len(missing) > 0 {
		t.Fatalf("这些插件没登记冒烟批次（增量验证会漏验）：%s", strings.Join(missing, ", "))
	}
}

// TestSmokeBatchesForPlugins 取批次时按**定义顺序**输出。
//
// 顺序有意义：冒烟有依赖（infra 先于 business），顺序乱了会误报。
func TestSmokeBatchesForPlugins(t *testing.T) {
	got := smokeBatchesForPlugins([]string{"artifact", "ops"})
	if len(got) != 1 || got[0] != "ops" {
		t.Fatalf("artifact+ops 应只落在 ops 批次，实际：%v", got)
	}

	// 多个插件 → 多个批次，按 apiSmokeBatches 的定义顺序
	// note → wall + workspace；audit → infra + platform
	got = smokeBatchesForPlugins([]string{"note", "audit"})
	want := []string{"infra", "platform", "wall", "workspace"}
	if len(got) != len(want) {
		t.Fatalf("note+audit 应落在 %d 个批次，实际：%v", len(want), got)
	}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("批次顺序不对：实际 %v，期望 %v", got, want)
		}
	}
}

// TestSmokeOnlyForPluginsRejectsUnknown 映射表里没有的插件 → 明确报错，不静默跑零批次。
func TestSmokeOnlyForPluginsRejectsUnknown(t *testing.T) {
	if _, err := smokeOnlyForPlugins([]string{"not-a-plugin"}); err == nil {
		t.Fatal("没登记的插件应报错（而不是静默跑零个批次）")
	}
}

// TestPluginJavaPackageFromManifest 取插件的 Java 包名（按包声明，不按路径猜）。
func TestPluginJavaPackageFromManifest(t *testing.T) {
	pkg := pluginJavaPackage("ops")
	if pkg != "com/bb_docs/hermitix/orbit/ops" {
		t.Fatalf("ops 的包名应是 com/bb_docs/hermitix/orbit/ops，实际：%s", pkg)
	}
}

// TestPluginTestClassesFound 测试类按目录找得到（插件包 ↔ 测试包同名同层）。
func TestPluginTestClassesFound(t *testing.T) {
	classes := pluginTestClasses("ops")
	if len(classes) == 0 {
		t.Fatal("ops 插件应能找到它的测试类")
	}
	joined := strings.Join(classes, ",")
	if !strings.Contains(joined, "OpsSupportTests") {
		t.Fatalf("应找到 OpsSupportTests，实际：%v", classes)
	}
}

// TestChangedTestSelectorOnlyTouched 改动面 → 只选出该插件的测试类。
func TestChangedTestSelectorOnlyTouched(t *testing.T) {
	got := changedTestSelector([]string{"knowledge"})
	if len(got) == 0 {
		t.Fatal("knowledge 应有测试类")
	}
	for _, name := range got {
		if !strings.Contains(name, "Knowledge") {
			t.Fatalf("选出了不相关的测试类：%s", name)
		}
	}
}

// TestWorkingTreePluginIDs 工作区里改了哪个插件（开发中的常态是「还没提交」）。
func TestWorkingTreePluginIDs(t *testing.T) {
	ids, err := workingTreePluginIDs()
	if err != nil {
		t.Fatal(err)
	}
	// 本测试运行时工作区可能干净——只验「不报错 + 结果里没有不存在的插件」
	for _, id := range ids {
		if !pluginExists(id) {
			t.Fatalf("工作区里有不存在的插件 %s", id)
		}
	}
}

// TestHostWorktreeChanged 宿主侧改动能被认出来。
func TestHostWorktreeChanged(t *testing.T) {
	changed, files, err := hostWorktreeChanged()
	if err != nil {
		t.Fatal(err)
	}
	if changed && len(files) == 0 {
		t.Fatal("说宿主改了却没列出文件")
	}
}

// TestPluginExistsExists 存在的插件认得出，不存在的认不出。
func TestPluginExistsExists(t *testing.T) {
	if !pluginExists("ops") {
		t.Fatal("ops 插件应存在")
	}
	if pluginExists("no-such-plugin") {
		t.Fatal("不存在的插件不该被认出来")
	}
}

// TestChangedPluginIDsIncludesWorktree 改动面 = 已提交改动 ∪ 工作区改动。
func TestChangedPluginIDsIncludesWorktree(t *testing.T) {
	// 造一个工作区改动：在 ops 插件目录里写一个临时文件
	pluginDir := filepath.Join(pluginSrcRoot(), "ops")
	probe := filepath.Join(pluginDir, ".changed-probe.tmp")
	if err := os.WriteFile(probe, []byte("probe"), 0o644); err != nil {
		t.Fatal(err)
	}
	defer os.Remove(probe)

	ids, err := workingTreePluginIDs()
	if err != nil {
		t.Fatal(err)
	}
	found := false
	for _, id := range ids {
		if id == "ops" {
			found = true
		}
	}
	if !found {
		t.Fatalf("工作区改了 ops 插件却没认出来：%v", ids)
	}
}
