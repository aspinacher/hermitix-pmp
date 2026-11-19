package tasks

import (
	"strings"
	"testing"
)

// composeUpArgs 自测（S-22 余项）：两段式的参数形状是 deploy 行为的契约——
// 段1 全栈**不带 --force-recreate**（在就不动）；段2 只重建 app（--force-recreate +
// --wait --wait-timeout，就绪事件驱动）；--build 只在段2；-f/--profile 必须在 up 之前
// （compose v5 实测：放后面报 unknown shorthand flag）。
func TestComposeUpArgsFullStackSegment(t *testing.T) {
	got := composeUpArgs([]string{"compose"}, "docker-compose.yml", "observability", nil, false, false, 0)
	want := []string{"compose", "-f", "docker-compose.yml", "--profile", "observability", "up", "-d", "--remove-orphans"}
	if strings.Join(got, " ") != strings.Join(want, " ") {
		t.Fatalf("全栈段参数不对：\n got=%v\nwant=%v", got, want)
	}
}

func TestComposeUpArgsAppSegment(t *testing.T) {
	got := composeUpArgs([]string{"compose"}, "docker-compose.yml", "", []string{"app"}, true, true, 360)
	want := []string{"compose", "-f", "docker-compose.yml", "up", "-d", "--remove-orphans",
		"--force-recreate", "--build", "--wait", "--wait-timeout", "360", "app"}
	if strings.Join(got, " ") != strings.Join(want, " ") {
		t.Fatalf("app 段参数不对：\n got=%v\nwant=%v", got, want)
	}
}
