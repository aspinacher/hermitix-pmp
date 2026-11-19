package config

import "testing"

const paramsActionsDoc = `# 测试配置:params 与 actions 两段
memThresholdMB: 1024

projects:
  hermitix-fake:
    path: ../hermitix-fake
    desc: 参数与透传的解析样例
    modules:
      - name: java
        builder: maven
    params:
      metricsPort: 19999
      runModes:
        - httpServer
        - tcpServer
    actions:
      - name: cov
        desc: 覆盖率汇总
        tool: hutil
        args:
          - cov
      - name: probe-up
        desc: 任意命令直调
        cmd:
          - python
          - tools/x.py
`

func TestParseParamsAndActions(t *testing.T) {
	root, err := Parse(paramsActionsDoc)
	if err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	p := root.Projects[0]
	if got, ok := p.ParamStr("metricsPort"); !ok || got != "19999" {
		t.Fatalf("metricsPort = %q ok=%v,要 %q", got, ok, "19999")
	}
	modes, ok := p.ParamList("runModes")
	if !ok || len(modes) != 2 || modes[0] != "httpServer" || modes[1] != "tcpServer" {
		t.Fatalf("runModes 解析错误: %v ok=%v", modes, ok)
	}
	if _, ok := p.ParamStr("absent"); ok {
		t.Fatal("不存在的参数不应 ok")
	}
	if len(p.Actions) != 2 {
		t.Fatalf("应有 2 条透传动作,得到 %d", len(p.Actions))
	}
	cov := p.Action("cov")
	if cov == nil || cov.Tool != "hutil" || len(cov.Args) != 1 || cov.Args[0] != "cov" || cov.Desc != "覆盖率汇总" {
		t.Fatalf("cov 动作解析错误: %+v", cov)
	}
	if a := p.Action("probe-up"); a == nil || len(a.Cmd) != 2 || a.Cmd[1] != "tools/x.py" {
		t.Fatalf("probe-up 动作解析错误: %+v", a)
	}
	if p.Action("nope") != nil {
		t.Fatal("不存在的动作应返回 nil")
	}
}

func TestParseParams_RejectNestedMap(t *testing.T) {
	if _, err := Parse(`projects:
  p:
    path: ../p
    params:
      nested:
        a: 1
`); err == nil {
		t.Fatal("params 嵌套映射应报错")
	}
}

func TestParseActions_RejectBadShapes(t *testing.T) {
	if _, err := Parse(`projects:
  p:
    path: ../p
    actions:
      - name: x
        desc: tool 与 cmd 都没填
`); err == nil {
		t.Fatal("tool/cmd 都缺应报错")
	}
	if _, err := Parse(`projects:
  p:
    path: ../p
    actions:
      - name: x
        tool: python
        args:
          - x
`); err == nil {
		t.Fatal("tool=python 应报错(目前只支持 hutil)")
	}
	if _, err := Parse(`projects:
  p:
    path: ../p
    actions:
      - name: x
        tool: hutil
        args:
          - cov
      - name: x
        tool: hutil
        args:
          - dist
`); err == nil {
		t.Fatal("动作名重复应报错")
	}
	if _, err := Parse(`projects:
  p:
    path: ../p
    actions:
      - desc: 缺 name
        tool: hutil
        args:
          - cov
`); err == nil {
		t.Fatal("缺 name 应报错")
	}
	if _, err := Parse(`projects:
  p:
    path: ../p
    actions:
      - name: x
        tool: hutil
        cmd:
          - go
`); err == nil {
		t.Fatal("tool 与 cmd 同填应报错")
	}
}
