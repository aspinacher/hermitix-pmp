package project

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"hermitix-kit/internal/config"
)

const regYml = `projects:
  beta:
    path: ../beta
    modules:
      - name: go
        builder: go
      - name: rs
        builder: cargo
        workdir: desktop-rs
  alpha:
    path: ../alpha
    desc: 测试项目
    modules:
      - name: java
        builder: maven
        workdir: impl/java
`

func testRegistry(t *testing.T) *Registry {
	t.Helper()
	root, err := config.Parse(regYml)
	if err != nil {
		t.Fatalf("样例配置解析失败:%v", err)
	}
	return NewRegistry(root)
}

func TestRegistryGetAndNames(t *testing.T) {
	r := testRegistry(t)
	if got := strings.Join(r.Names(), ","); got != "alpha,beta" {
		t.Errorf("Names = %q, 期望 alpha,beta", got)
	}
	p, err := r.Get("alpha")
	if err != nil {
		t.Fatalf("Get(alpha) 失败:%v", err)
	}
	if p.Desc != "测试项目" || len(p.Modules) != 1 {
		t.Errorf("alpha 字段不符:%+v", p)
	}
	if _, err := r.Get("nope"); err == nil || !strings.Contains(err.Error(), "可用:alpha, beta") {
		t.Errorf("未知项目错误应列出可用名,得到:%v", err)
	}
	if r.ThresholdMB() != config.DefaultThresholdMB {
		t.Errorf("ThresholdMB = %d, 期望缺省 %d", r.ThresholdMB(), config.DefaultThresholdMB)
	}
}

func TestRegistryModules(t *testing.T) {
	r := testRegistry(t)
	beta, _ := r.Get("beta")
	all, err := r.Modules(beta, "")
	if err != nil || len(all) != 2 {
		t.Fatalf("全量模块 = %v, err = %v, 期望 2 个", all, err)
	}
	one, err := r.Modules(beta, "rs")
	if err != nil || len(one) != 1 || one[0].Workdir != "desktop-rs" {
		t.Fatalf("按名取模块不符:%v, err = %v", one, err)
	}
	if _, err := r.Modules(beta, "nope"); err == nil || !strings.Contains(err.Error(), "可用:go, rs") {
		t.Errorf("未知模块错误应列出可用名,得到:%v", err)
	}
}

func TestFindKitRoot(t *testing.T) {
	tmp := t.TempDir()
	if err := os.MkdirAll(filepath.Join(tmp, "config"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(tmp, "config", "projects.yml"), []byte(regYml), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := FindKitRoot(filepath.Join(tmp, "sub", "deep"), ""); got != tmp {
		t.Errorf("从子目录应找到 %s,得到 %q", tmp, got)
	}
	if got := FindKitRoot(t.TempDir(), t.TempDir()); got != "" {
		t.Errorf("无关目录应返回空串,得到 %q", got)
	}
}

func TestLoadFromDisk(t *testing.T) {
	tmp := t.TempDir()
	if err := os.MkdirAll(filepath.Join(tmp, "config"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(tmp, "config", "projects.yml"), []byte(regYml), 0o644); err != nil {
		t.Fatal(err)
	}
	r, err := Load(tmp)
	if err != nil {
		t.Fatalf("Load 失败:%v", err)
	}
	if len(r.Names()) != 2 {
		t.Errorf("Load 后项目数 = %d, 期望 2", len(r.Names()))
	}
	if _, err := Load(filepath.Join(tmp, "nowhere")); err == nil {
		t.Error("缺失文件应报错")
	}
}
