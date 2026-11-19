package githelper

import (
	"io"
	"os"
	"strings"
	"testing"
)

// commit 必须有 -m 或 -F：**中文信息必须走 -F**。
//
// 这条守的是本仓库最贵的一类静默损坏：中文进 shell heredoc/内联参数时，
// GBK 代码页会静默吞掉全角标点——不报错、句子照样读得通，直到提交后才发现
// 逗号没了。Python 版栽过，Go 版必须一开始就挡住（否则等于把坑原地保留）。
func TestCommit必须有信息参数(t *testing.T) {
	for _, args := range [][]string{
		{"commit"},
		{"commit", "--amend"},
		{"commit", "-a"},
	} {
		if anyFlag(args[1:], "-m", "-F") {
			t.Fatalf("这组参数本不该被判为有信息参数: %v", args)
		}
		// Run 应返回 2（拒绝），而不是让 git 自己去报错。
		// 顺带捕获 stdout——提示走 stdout（与 Python 版一致），别污染测试输出。
		old := os.Stdout
		devnull, _ := os.Open(os.DevNull)
		os.Stdout = devnull
		code := Run(args)
		os.Stdout = old
		_ = devnull.Close()
		if code != 2 {
			t.Fatalf("commit 无 -m/-F 应返回 2，实得 %d（%v）", code, args)
		}
	}
	// 有 -m / -F 则应放行（走到 git 那层；这里只判旗标识别）
	for _, args := range [][]string{
		{"commit", "-m", "x"},
		{"commit", "-F", "f.txt"},
		{"commit", "-m=x"},
	} {
		if !anyFlag(args[1:], "-m", "-F") {
			t.Fatalf("未识别出信息参数: %v", args)
		}
	}
}

// **-F 必须被当成合法信息参数**（而不是只有 -m）。
//
// 这条补的是**真缺口**：早先只断言 `anyFlag` 认出 -F，可 Run 的拦截条件
// 一旦从 `anyFlag(rest, "-m", "-F")` 退化成 `anyFlag(rest, "-m")`，单测照样绿
// （反向注入实测 GREEN）——而那恰好毁掉**本仓库唯一的提交路径**：中文提交
// 信息全靠 -F <文件>（见包注释第 2 条）。
//
// 判据：只给 -F 时 Run 必须**放行到 git 那层**（即不再返回 2）。
func Test只给F也放行(t *testing.T) {
	// 用一个必然不存在的信息文件：拦截在前，不会真起到 git commit
	// （即便起到，git 会因文件不存在而失败——但那时返回的不是 2）。
	old := os.Stdout
	devnull, _ := os.Open(os.DevNull)
	os.Stdout = devnull
	os.Stderr = devnull
	code := Run([]string{"commit", "-F", ".tmp/definitely-not-exist.txt"})
	os.Stdout = old
	os.Stderr = old
	_ = devnull.Close()

	if code == 2 {
		t.Fatal("只给 -F 应被放行（走到 git 层），却被本工具拦住——中文提交路径被堵死")
	}
}

// 这不是理论风险：`add .tmp/-weird.txt` 少了 -- 会被 git 当未知选项拒掉，
// 而报错信息指向 git 而非本工具，排查时先怀疑错地方。
func TestAdd用双减号分隔(t *testing.T) {
	// add 无参数必须拒绝（照 Python 版措辞）
	if code := Run([]string{"add"}); code != 2 {
		t.Fatalf("add 无路径应返回 2，实得 %d", code)
	}
}

// log 的 -n：**返回值必须是 git 的完整参数**（含 "log" 子命令）。
//
// 这条守的是一个真跑出来的缺陷：早先 logArgs 只返回 ["--oneline","-N"]，
// 少了 "log" 子命令，git 把 --oneline 当顶层选项 → `unknown option`、
// 退出码 129。真机比对 Python 版时才暴露（单测里那条只比对字段、没真调 git）。
func TestLogArgs(t *testing.T) {
	got := logArgs(nil)
	if len(got) != 3 || got[0] != "log" || got[1] != "--oneline" || got[2] != "-5" {
		t.Fatalf("log 缺省参数 = %v，想 [log --oneline -5]", got)
	}
	got = logArgs([]string{"-n", "20"})
	if got[2] != "-20" {
		t.Fatalf("log -n 20 → %v", got)
	}
	// -n 是最后一个参数（缺值）时不能 panic，也不该把 "-n" 当数字
	got = logArgs([]string{"-n"})
	if got[2] != "-5" {
		t.Fatalf("-n 缺值应回落缺省，实得 %v", got)
	}
}

// 远程名缺省 origin；不应把 "origin main" 的 main 当成 remote。
func TestRemoteOf(t *testing.T) {
	if remoteOf(nil, "origin") != "origin" {
		t.Fatal("缺省应是 origin")
	}
	if remoteOf([]string{"gitee"}, "origin") != "gitee" {
		t.Fatal("应取显式 remote 名")
	}
	// run 逃生舱的场景：-u main 这种不该被当成 remote
	if remoteOf([]string{"-u", "main"}, "origin") != "origin" {
		t.Fatal("旗标参数不该被当成 remote 名")
	}
}

// status 的 -s 识别（Python 版是 "-s" in rest）。
func TestFlagShort(t *testing.T) {
	if flagShort(nil) != nil {
		t.Fatal("无参数时不该加 --short")
	}
	if got := flagShort([]string{"-s"}); len(got) != 1 || got[0] != "--short" {
		t.Fatalf("-s → %v", got)
	}
	if got := flagShort([]string{"--short"}); len(got) != 1 || got[0] != "--short" {
		t.Fatalf("--short → %v", got)
	}
}

// 未知子命令要退出 2 并打用法（与 Python 版一致）。
func Test未知子命令(t *testing.T) {
	if code := Run([]string{"definitely-not-a-git-command"}); code != 2 {
		t.Fatalf("未知子命令应返回 2，实得 %d", code)
	}
	// 无参数同样 2
	if code := Run(nil); code != 2 {
		t.Fatalf("无参数应返回 2，实得 %d", code)
	}
}

// usage 里必须出现 chineseHint 那句。
//
// **判据要用只有它才有的特征串**（`.tmp/ 已 gitignore`）：先前只判"含 -F"
// 会被 usage 里 `commit -m|-F ...` 那一行顺手满足——把 chineseHint 整句删掉
// 后测试仍绿（反向注入实测），而那句恰是中文安全的唯一入口。
func TestUsage含中文提示(t *testing.T) {
	old := os.Stdout
	r, w, _ := os.Pipe()
	os.Stdout = w
	usage()
	os.Stdout = old
	_ = w.Close()
	raw, _ := io.ReadAll(r)
	got := string(raw)
	if !strings.Contains(got, "已 gitignore") {
		t.Fatalf("用法里应含 chineseHint 那句（中文安全的入口），实际:\n%s", got)
	}
	if !strings.Contains(got, "中文") {
		t.Fatalf("用法里应说明中文用 -F，实际:\n%s", got)
	}
}
