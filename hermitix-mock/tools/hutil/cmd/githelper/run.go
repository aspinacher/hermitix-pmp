package githelper

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"strings"
	"time"

	"hermitix/hutil/internal/paths"
)

// chineseHint 提示中文提交信息走 -F。**不是装饰**：本仓库提交信息全是中文，
// 而中文进 shell heredoc/内联参数会被 GBK 代码页静默毁掉全角标点。
const chineseHint = "提示：中文提交信息用 -F <文件>（本仓库 .tmp/ 已 gitignore），避免 shell 转义问题。"

// Run 入口。
//
// **`-h/--help` 必须在解析之前拦**：其余 18 个子命令都认这个旗标，
// 漏了它就意味着 `hutil git --help` 会走到「未知子命令: --help」（exit 2）。
// 删除 Python 后的全子命令 --help 巡检正是揪出这一处的（18/20，另 18 个全认）。
func Run(args []string) int {
	if len(args) == 0 {
		usage()
		return 2
	}
	// help 要在匿名 git 子命令之前拦
	if args[0] == "-h" || args[0] == "--help" {
		usage()
		return 0
	}
	cmd, rest := args[0], args[1:]

	switch cmd {
	case "status":
		return git(append([]string{"status"}, flagShort(rest)...))
	case "log":
		return git(logArgs(rest))
	case "diff":
		return git(append([]string{"diff"}, rest...))
	case "add":
		if len(rest) == 0 {
			fmt.Fprintln(os.Stderr, "请给出要暂存的路径（支持目录批量，如 add src/main/java；不要用 -A：避免把 .tmp/ 里的临时文件带进去）")
			return 2
		}
		// **-- 分隔**：路径以 - 开头时才不会被 git 当成选项。
		return git(append([]string{"add", "--"}, rest...))
	case "commit":
		if !anyFlag(rest, "-m", "-F") {
			// **走 stdout**：与 Python 版一致（它 print 不指定 file=sys.stderr）。
			// 这不是吹毛求疵——脚本/调用方若按 stderr 判失败，措辞变更会导致静默漏判。
			fmt.Fprintln(os.Stdout, "需要 -m <信息> 或 -F <文件>。", chineseHint)
			return 2
		}
		return git(append([]string{"commit"}, rest...))
	case "push":
		if len(rest) == 0 {
			rest = []string{"origin", "main"}
		}
		remote := rest[0]
		// 先探活：内网 gogs 常断，避免对着连不上的远端空等
		if !probe(remote) {
			fmt.Fprintf(os.Stderr, "远程 %s 不可达，未推送。探活: hutil git probe %s\n", remote, remote)
			return 1
		}
		return git(append([]string{"push"}, rest...))
	case "probe":
		remote := "origin"
		if len(rest) > 0 {
			remote = rest[0]
		}
		if probe(remote) {
			fmt.Printf("%s: 可达\n", remote)
			return 0
		}
		// 措辞照 Python 版：本仓库只有 gitee，没有内网 gogs，
		// 对不存在的 remote 说「不可达」会让人误以为 gogs 又断了。
		fmt.Printf("%s: 不可达（内网 gogs 常断，属正常）\n", remote)
		return 1
	case "push-all":
		return pushAll(remoteOf(rest, "origin"))
	case "pull":
		return git(append([]string{"pull"}, rest...))
	case "remote":
		if len(rest) == 0 {
			rest = []string{"-v"}
		}
		return git(append([]string{"remote"}, rest...))
	case "run":
		// 逃生舱：其余子命令原样透传（tag/branch/config 等）
		return git(rest)
	default:
		// **走 stdout**：Python 版是 print（未指定 file=sys.stderr）。去向一致，
		// 调用方才好按同一约定判断"这是用法提示而非 git 自己的错误"。
		fmt.Fprintf(os.Stdout, "未知子命令: %s\n", cmd)
		usage()
		return 2
	}
}

// git 调 git 并**逐字节透传**输出（不捕获后重排：日志/tag 这类输出要实时）。
//
// 返回 git 自己的退出码；起不来时返回 127（与 shell 的 command-not-found 同值，
// 调用方/脚本能照常判断）。
func git(args []string) int {
	cmd := exec.Command("git", args...)
	cmd.Dir = paths.Root
	cmd.Stdin = os.Stdin
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(os.Stderr, "[git] 启动失败: %v\n", err)
		return 127
	}
	return 0
}

// probe 远程是否可达：`ls-remote --heads` 成功即通。
//
// **必须带超时**：探活的意义就在于**快**地知道不通。ls-remote 可能挂住，
// 而挂 60 秒比不探还糟（那会让 push 前白等一分钟）。
func probe(remote string) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, "git", "ls-remote", "--heads", remote)
	cmd.Dir = paths.Root
	// 输出丢掉：探活只问通不通，不打印 refs 列表（那是 git remote -v 的活）。
	cmd.Stdout = nil
	cmd.Stderr = nil
	return cmd.Run() == nil
}

// pushAll 推 main + 全部 tag。
//
// 历史：曾一并 force-push 四条 framework/* 宿主通道。2026-11-05 起宿主方向改为
// main 下的 framework/<宿主>/ 子目录（Maven profile 承载），四条分支已冻结，
// 不再随 main 演进，故不再推送。
func pushAll(remote string) int {
	if !probe(remote) {
		fmt.Fprintf(os.Stderr, "远程 %s 不可达（ls-remote 失败）——未做任何推送。\n", remote)
		fmt.Fprintf(os.Stderr, "到能连内网的环境重跑：hutil git push-all %s\n", remote)
		return 1
	}

	rc := 0
	fmt.Printf("=== 推 main → %s ===\n", remote)
	if git([]string{"push", remote, "main"}) != 0 {
		rc = 1
	}
	fmt.Printf("=== 推全部 tag → %s ===\n", remote)
	if git([]string{"push", remote, "--tags"}) != 0 {
		rc = 1
	}

	if rc == 0 {
		fmt.Println("推送完成（全部成功）")
	} else {
		fmt.Println("推送部分失败，见上")
	}
	return rc
}

// ---- 小工具 ----

// flagShort status 的 -s（Python 版是 "-s" in rest）。
func flagShort(rest []string) []string {
	for _, a := range rest {
		if a == "-s" || a == "--short" {
			return []string{"--short"}
		}
	}
	return nil
}

// logArgs log 的完整参数。**自带 "log" 子命令**——返回值即 `git` 的完整参数，
// 调用处不必再拼。缺过这一下：少了 "log" 时 git 把 --oneline 当成顶层选项，
// 报 `unknown option: --oneline`、退出码 129（真机比对时才发现）。
//
// 与 Python 版同口径：缺省 5、显式 -n 覆盖。
func logArgs(rest []string) []string {
	n := "5"
	for i, a := range rest {
		if a == "-n" && i+1 < len(rest) {
			n = rest[i+1]
		}
	}
	return []string{"log", "--oneline", "-" + n}
}

// remoteOf 取 remote 名（缺省 origin）。
func remoteOf(rest []string, def string) string {
	if len(rest) > 0 && !strings.HasPrefix(rest[0], "-") {
		return rest[0]
	}
	return def
}

// anyFlag 参数里是否含给定旗标之一。
func anyFlag(args []string, flags ...string) bool {
	for _, a := range args {
		for _, f := range flags {
			if a == f || strings.HasPrefix(a, f+"=") {
				return true
			}
		}
	}
	return false
}
