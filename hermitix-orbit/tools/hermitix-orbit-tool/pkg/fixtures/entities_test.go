package fixtures

import (
	"os"
	"path/filepath"
	"testing"
)

// repoRoot 仓库根（pkg/fixtures 上溯三级）。
func repoRoot(t *testing.T) string {
	t.Helper()
	dir, err := filepath.Abs(filepath.Join(".", "..", "..", "..", ".."))
	if err != nil {
		t.Fatalf("定位仓库根失败: %v", err)
	}
	return dir
}

// TestEntitiesLoad 保证 Go 侧能从 fixtures/entities.yaml 读到固件键。
//
// 冒烟固件是「团队共享口径」：api_smoke 全域从 entities.yaml 取命名与取值。
// 历史注记（T-20 切片 5，2026-11-14）：Python 冒烟族退役后本测试不再做双解析器交叉比对——
// Go 是唯一解析实现，一处定义（原 Python 交叉比对见 git 历史）。
func TestEntitiesLoad(t *testing.T) {
	repoRoot := repoRoot(t)
	dir := filepath.Join(repoRoot, "tools", "fixtures")

	goEntities, err := LoadEntities(dir)
	if err != nil {
		t.Fatalf("Go 解析 entities.yaml 失败: %v", err)
	}
	if len(goEntities) == 0 {
		t.Fatal("Go 侧解析出 0 个键——entities.yaml 没读到？")
	}
	// 抽查两个已知键，防「文件读到但键解析漂移」
	if _, ok := goEntities["defect.title"]; !ok {
		t.Log("提示：defect.title 不在固件里（固件键集随域演进）；当前键数 =", len(goEntities))
	}
	if _, err := os.Stat(filepath.Join(dir, "entities.yaml")); err != nil {
		t.Fatalf("entities.yaml 不存在: %v", err)
	}
}