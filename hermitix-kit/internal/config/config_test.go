package config

import (
	"strings"
	"testing"
)

const sampleYml = `# 顶层注释
memThresholdMB: 2048

projects:
  hermitix-demo:
    path: ../hermitix-demo
    desc: 测试样例项目 # 行内注释
    modules:
      - name: java
        builder: maven
        workdir: impl/java
        buildArgs:
          - -B
          - -DskipTests
      - name: go
        builder: go
        buildCmd:
          - go
          - test
          - ./...

  hermitix-alpha:
    path: ../alpha
    modules:
      - name: core
        builder: cargo
        workdir: desktop-rs
`

func TestParseFull(t *testing.T) {
	r, err := Parse(sampleYml)
	if err != nil {
		t.Fatalf("Parse 失败:%v", err)
	}
	if r.MemThresholdMB != 2048 {
		t.Errorf("MemThresholdMB = %d, 期望 2048", r.MemThresholdMB)
	}
	if len(r.Projects) != 2 {
		t.Fatalf("项目数 = %d, 期望 2", len(r.Projects))
	}
	demo := r.Projects[1] // 项目按名字排序:demo 在 alpha 之后
	if demo.Name != "hermitix-demo" || demo.Path != "../hermitix-demo" || demo.Desc != "测试样例项目" {
		t.Errorf("demo 项目字段不符:%+v", demo)
	}
	if len(demo.Modules) != 2 {
		t.Fatalf("demo 模块数 = %d, 期望 2", len(demo.Modules))
	}
	java := demo.Modules[0]
	if java.Name != "java" || java.Builder != "maven" || java.Workdir != "impl/java" {
		t.Errorf("java 模块字段不符:%+v", java)
	}
	if strings.Join(java.BuildArgs, " ") != "-B -DskipTests" {
		t.Errorf("java buildArgs 不符:%v", java.BuildArgs)
	}
	goMod := demo.Modules[1]
	if strings.Join(goMod.BuildCmd, " ") != "go test ./..." {
		t.Errorf("go buildCmd 不符:%v", goMod.BuildCmd)
	}
}

func TestParseDefaults(t *testing.T) {
	r, err := Parse("projects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n        builder: go\n")
	if err != nil {
		t.Fatalf("Parse 失败:%v", err)
	}
	if r.MemThresholdMB != DefaultThresholdMB {
		t.Errorf("缺省阈值 = %d, 期望 %d", r.MemThresholdMB, DefaultThresholdMB)
	}
}

func TestParseErrors(t *testing.T) {
	cases := []struct {
		name string
		yml  string
		want string
	}{
		{"Tab 缩进", "projects:\n\tp:\n", "Tab"},
		{"未知顶层键", "foo: 1\nprojects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n        builder: go\n", "未知顶层键"},
		{"项目缺 path", "projects:\n  p:\n    modules:\n      - name: m\n        builder: go\n", "path"},
		{"模块缺 builder", "projects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n", "builder"},
		{"未知 builder", "projects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n        builder: make\n", "不在允许范围"},
		{"未知模块键", "projects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n        builder: go\n        foo: 1\n", "未知键"},
		{"空配置", "   \n", "空"},
		{"projects 非映射", "projects: {}\n", "必须是"},
		{"重复键", "projects:\n  p:\n    path: ../a\n    path: ../b\n    modules:\n      - name: m\n        builder: go\n", "重复键"},
		{"模块重名", "projects:\n  p:\n    path: ../p\n    modules:\n      - name: m\n        builder: go\n      - name: m\n        builder: cargo\n", "重复"},
		{"映射缺冒号", "projects\n  p:\n", "冒号"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			_, err := Parse(c.yml)
			if err == nil {
				t.Fatalf("期望报错(%s),却解析成功", c.want)
			}
			if !strings.Contains(err.Error(), c.want) {
				t.Errorf("错误信息 %q 不含 %q", err.Error(), c.want)
			}
		})
	}
}
