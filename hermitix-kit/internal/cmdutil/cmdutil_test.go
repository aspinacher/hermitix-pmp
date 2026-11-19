package cmdutil

import (
	"errors"
	"strings"
	"testing"

	"hermitix-kit/internal/config"
)

func TestBuildArgvDefaults(t *testing.T) {
	cases := []struct {
		builder string
		want    string
	}{
		{"maven", "mvn -B -DskipTests package"},
		{"cargo", "cargo build"},
		{"go", "go build ./..."},
	}
	for _, c := range cases {
		got := strings.Join(buildArgv(&config.Module{Name: "x", Builder: c.builder}), " ")
		if got != c.want {
			t.Errorf("builder %s 默认命令 = %q, 期望 %q", c.builder, got, c.want)
		}
	}
}

func TestBuildArgvOverride(t *testing.T) {
	m := &config.Module{Name: "x", Builder: "go",
		BuildCmd: []string{"go", "test"}, BuildArgs: []string{"./internal/..."}}
	got := strings.Join(buildArgv(m), " ")
	if got != "go test ./internal/..." {
		t.Errorf("覆盖命令 = %q, 期望 go test ./internal/...", got)
	}
}

func TestDisplayWidthAndPad(t *testing.T) {
	if got := displayWidth("中文ab"); got != 6 {
		t.Errorf("displayWidth(中文ab) = %d, 期望 6", got)
	}
	if got := padCell("中文", 8); displayWidth(got) != 8 {
		t.Errorf("padCell 后显示宽应为 8,得到 %d", displayWidth(got))
	}
}

func TestSummaryCounts(t *testing.T) {
	rows := []checkResult{
		{Item: "a", OK: true},
		{Item: "b", Required: true}, // 缺失
		{Item: "c"},                 // 警告
		{Item: "d", OK: true, Required: true},
	}
	okN, missN, warnN := summaryCounts(rows)
	if okN != 2 || missN != 1 || warnN != 1 {
		t.Errorf("summaryCounts = %d/%d/%d, 期望 2/1/1", okN, missN, warnN)
	}
}

func TestExitCodeError(t *testing.T) {
	err := envErr("缺工具")
	var ec *exitCodeError
	if !errors.As(err, &ec) || ec.code != 2 {
		t.Fatalf("envErr 应是退出码 2 的 exitCodeError,得到 %v", err)
	}
}
