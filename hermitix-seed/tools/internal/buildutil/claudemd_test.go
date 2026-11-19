package buildutil

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

// TestClaudeMdGoTestCountIsCurrent 钉住 CLAUDE.md 里「N 项测试（Go 辅助脚本）」。
//
// 这个数字此前全靠手改，而它每次加测试都会漂——2026-11-11 实测
// CLAUDE.md 写着 14，实际 `go test -v ./...` 跑出 15（hdl-stamp 那条
// 加了没登记）。与 Java 侧的 DocsConsistencyTest 同一用意：把「核对」变机械。
//
// 做法是扫 tools/**/*_test.go 里的 `func TestXxx(` 个数，与 CLAUDE.md 对。
// 不跑 go test（那是外层的事），只数静态定义——定义数 = 运行数，
// 除非用了 t.Run 子测试（本项目没有，断言一下防以后走偏）。
func TestClaudeMdGoTestCountIsCurrent(t *testing.T) {
	cwd, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	toolsRoot := findToolsDir(t, cwd)

	re := regexp.MustCompile(`(?m)^func Test\w+\(`)
	found := 0
	var files []string
	err = filepath.Walk(toolsRoot, func(p string, info os.FileInfo, err error) error {
		if err != nil {
			return err
		}
		if info.IsDir() || !strings.HasSuffix(p, "_test.go") {
			return nil
		}
		data, err := os.ReadFile(p)
		if err != nil {
			return err
		}
		if n := len(re.FindAll(data, -1)); n > 0 {
			found += n
			files = append(files, filepath.Base(p))
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if found == 0 {
		t.Fatalf("在 %s 下一个测试函数都没数到——walk 路径或正则失效了", toolsRoot)
	}

	claude := filepath.Join(filepath.Dir(toolsRoot), "CLAUDE.md")
	data, err := os.ReadFile(claude)
	if err != nil {
		t.Fatalf("读不到 %s：%v", claude, err)
	}
	m := regexp.MustCompile(`(\d+)\s*项测试（Go 辅助脚本）`).FindSubmatch(data)
	if m == nil {
		t.Fatalf("%s 里应有一句「N 项测试（Go 辅助脚本）」，实际没匹配到", claude)
	}
	claimed := string(m[1])

	if claimed != itoa(found) {
		t.Fatalf("CLAUDE.md 说 %s 项 Go 测试，实际 tools 下有 %d 个测试函数"+
			"（分布在 %v）——加测试后请同步改这句，或像本轮一样让这条测试替你发现",
			claimed, found, files)
	}
}

// findToolsDir 从 cwd 逐级上溯找 tools/（测试的工作目录是包所在目录）。
func findToolsDir(t *testing.T, from string) string {
	t.Helper()
	dir := from
	for {
		cand := filepath.Join(dir, "tools", "go.mod")
		if _, err := os.Stat(cand); err == nil {
			return filepath.Join(dir, "tools")
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			t.Fatalf("从 %s 上溯找不到 tools/go.mod", from)
		}
		dir = parent
	}
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var b []byte
	for n > 0 {
		b = append([]byte{byte('0' + n%10)}, b...)
		n /= 10
	}
	return string(b)
}

// TestNoTStRunSubtests 守住上一条测试的前提：没有 t.Run 子测试。
//
// 否则「测试函数个数」与「实际运行的用例数」会不等，上面那条的等号就不再成立。
// 真要用子测试，得改成数 t.Run 或者干脆都改成顶层函数。
func TestNoTStRunSubtests(t *testing.T) {
	cwd, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	toolsRoot := findToolsDir(t, cwd)
	re := regexp.MustCompile(`(?m)^\s*t\.Run\(`)
	err = filepath.Walk(toolsRoot, func(p string, info os.FileInfo, err error) error {
		if err != nil {
			return err
		}
		if info.IsDir() || !strings.HasSuffix(p, "_test.go") {
			return nil
		}
		data, err := os.ReadFile(p)
		if err != nil {
			return err
		}
		if loc := re.Find(data); loc != nil {
			t.Fatalf("%s 用了 t.Run 子测试：那会让「测试函数数」与「实际用例数」不等，"+
				"上面那条 CLAUDE.md 数字核对的等式就不再成立；请改成顶层测试函数", p)
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}
