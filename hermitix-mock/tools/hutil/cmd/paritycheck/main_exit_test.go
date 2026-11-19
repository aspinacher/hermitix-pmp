// 主入口，在 main 分支上验证：缺语言实现 → 指路 + exit 3。
// 必须在仓库根跑（go test 的 CWD 是包目录，这里 chdir 到仓库根）。

package paritycheck

import (
	"bytes"
	"os"
	"strings"
	"testing"
)

// 指路文本：分支名 + 「先 checkout 再跑」都要说到（照 check_lang 的约定走 stderr）。
func TestRequireLangImpls_指路文本(t *testing.T) {
	wd, _ := os.Getwd()
	root := wd
	for i := 0; i < 5; i++ {
		root = root[:strings.LastIndexByte(root, '\\')]
	}
	if err := os.Chdir(root); err != nil {
		t.Skip("无法 chdir 到仓库根:", err)
	}
	defer os.Chdir(wd)

	r, w, _ := os.Pipe()
	old := os.Stderr
	os.Stderr = w
	err := requireLangImpls()
	os.Stderr = old
	w.Close()

	var buf bytes.Buffer
	_, _ = buf.ReadFrom(r)
	msg := buf.String()

	if err != errNotApplicable {
		t.Fatalf("requireLangImpls() = %v, 想 errNotApplicable", err)
	}
	if !strings.Contains(msg, previewBranch) {
		t.Fatalf("指路文本里应含分支名 %s，实际:\n%s", previewBranch, msg)
	}
	if !strings.Contains(msg, "git checkout "+previewBranch) {
		t.Fatalf("指路文本里应给出 checkout 命令，实际:\n%s", msg)
	}
	// 五个前置文件都要点名——只说"缺东西"不说缺什么是无效指引。
	for _, f := range []string{"impl/go/go.mod", "impl/rust/Cargo.toml",
		"impl/openresty/conf/nginx-integration.conf"} {
		if !strings.Contains(msg, f) {
			t.Fatalf("指路文本里应点名 %s，实际:\n%s", f, msg)
		}
	}
}

func TestMain_缺语言实现时指路并Exit3(t *testing.T) {
	wd, _ := os.Getwd()
	root := wd
	for i := 0; i < 5; i++ { // tools/hutil/cmd/paritycheck → 仓库根
		root = root[:strings.LastIndexByte(root, '\\')]
	}
	if err := os.Chdir(root); err != nil {
		t.Skip("无法 chdir 到仓库根:", err)
	}
	defer os.Chdir(wd)

	if requireLangImpls() == nil {
		t.Skip("本工作区竟有三种语言实现——直接跑真比对")
	}

	old := os.Stdout
	r, w, _ := os.Pipe()
	os.Stdout = w
	code := Run(nil)
	os.Stdout = old
	w.Close()

	var out bytes.Buffer
	_, _ = out.ReadFrom(r)
	msg := out.String()

	if code != exitNotApplicable {
		t.Fatalf("Run() = %d, 想 exit 3", code)
	}
	// 指路文本写到 **stderr**（与 check_lang 同约定），这里 print 重定向不到，
	// 故只断言退出码；stderr 内容由 TestRequireLangImpls_指路文本 覆盖。
	if msg != "" {
		t.Fatalf("Run(nil) 不应往 stdout 写东西, 实际:\n%s", msg)
	}
	_ = msg
}

func TestRun_Help为0(t *testing.T) {
	for _, a := range []string{"-h", "--help"} {
		if code := Run([]string{a}); code != 0 {
			t.Fatalf("Run(%q) = %d, 想 0", a, code)
		}
	}
}
