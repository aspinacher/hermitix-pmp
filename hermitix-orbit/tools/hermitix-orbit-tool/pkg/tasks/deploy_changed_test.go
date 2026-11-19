package tasks

import "testing"

// 判定是增量发布的心脏：判错就是「改了没生效」或「白等一场」，故按表驱动测纯函数。
func TestClassifyDeploySurface(t *testing.T) {
	// ① 已提交 + 工作区并集、去重、排序
	ids, hostChanged, _ := classifyDeploySurface(
		&changedPlugins{Plugins: []string{"ops", "artifact"}},
		[]string{"artifact", "mock"}, false, nil)
	if hostChanged {
		t.Fatalf("宿主不应判为改动")
	}
	if len(ids) != 3 || ids[0] != "artifact" || ids[1] != "mock" || ids[2] != "ops" {
		t.Fatalf("插件并集去重排序不对：%v", ids)
	}

	// ② 工作区宿主改动也要并入（只看已提交会漏掉正在写的东西）
	_, hostChanged, files := classifyDeploySurface(&changedPlugins{}, nil, true, []string{"pom.xml"})
	if !hostChanged || len(files) != 1 {
		t.Fatalf("工作区宿主改动未并入：hostChanged=%v files=%v", hostChanged, files)
	}

	// ③ 双侧都改：宿主判改动（决定走全量），插件清单也完整列出
	ids, hostChanged, _ = classifyDeploySurface(
		&changedPlugins{HostChanged: true, HostFiles: []string{"app/backend/src/main/java/X.java"}, Plugins: []string{"ops"}},
		nil, true, []string{"pom.xml"})
	if !hostChanged || len(ids) != 1 || ids[0] != "ops" {
		t.Fatalf("双侧改动判定错：hostChanged=%v ids=%v", hostChanged, ids)
	}

	// ④ 空改动面 → 零部署（「无需部署」分支的判据）
	ids, hostChanged, _ = classifyDeploySurface(&changedPlugins{}, nil, false, nil)
	if len(ids) != 0 || hostChanged {
		t.Fatalf("空改动面判错：ids=%v hostChanged=%v", ids, hostChanged)
	}
}
