package checklang

import (
	"fmt"
	"os/exec"
	"strings"
)

// 分支文档滞后检查（gK8 记账项的根治）。
//
// ## 问题（实测）
//
// 并行分支（preview/multi-lang 等）不自动跟随 main 的共用文档变更——
// testing.md 里 python -m tools.* 的引用在语言分支上烂了几周，直到一次
// main 合并才顺带修掉。人肉记忆靠不住，此检查把它机械检测：
//
//   当前分支非 main 时，列出「merge-base(main, HEAD) 以降 main 改了、
//   而本分支未跟进」的共用文档（advisory：不改退出码，亮清单与修法）。
//
// ## 语义
//
//  - 在 main 上 = 参照本身，不检查（调用方也只在非 main 分支走到这）；
//  - 分支刚 merge 过 main ⇒ merge-base == main tip ⇒ 自然零滞后（真负例）；
//  - main 上改过 docs/ 设计方案、CLAUDE.md、CHANGELOG 等而分支没跟 ⇒ 逐文件列出。

// sharedDocPaths 共用文档路径（单一来源）：跨分支应保持同步的仓库级约定与文档。
var sharedDocPaths = []string{
	"CLAUDE.md",
	"CONTEXT.md",
	"README.md",
	"CHANGELOG.md",
	"docs",
}

// staleSharedDocs 返回（滞后文件列表, 是否检查了, 错误）。
// checked=false = 不适用（在 main 上或 detached）。
func staleSharedDocs() (stale []string, checked bool, err error) {
	branch, err := gitOut("branch", "--show-current")
	if err != nil {
		return nil, false, err
	}
	branch = strings.TrimSpace(branch)
	if branch == "" || branch == "main" {
		return nil, false, nil
	}
	base, err := gitOut("merge-base", "main", "HEAD")
	if err != nil {
		return nil, false, fmt.Errorf("求 merge-base 失败: %w", err)
	}
	base = strings.TrimSpace(base)
	mainTip, err := gitOut("rev-parse", "main")
	if err != nil {
		return nil, false, fmt.Errorf("求 main tip 失败: %w", err)
	}
	if strings.TrimSpace(mainTip) == base {
		return nil, true, nil // 已含 main 全部提交,自然同步
	}
	args := append([]string{"diff", "--name-only", base, "main", "--"}, sharedDocPaths...)
	out, err := gitOut(args...)
	if err != nil {
		return nil, false, fmt.Errorf("diff 共用文档失败: %w", err)
	}
	for _, l := range strings.Split(out, "\n") {
		if l = strings.TrimSpace(l); l != "" {
			stale = append(stale, l)
		}
	}
	return stale, true, nil
}

// gitOut 跑一条 git 命令取输出（工作树操作；hutil 的 git 包装器对个别
// 子命令返回码不稳，这里直接用原生 git——本包内不再经包装器）。
func gitOut(args ...string) (string, error) {
	b, err := exec.Command("git", args...).CombinedOutput()
	return string(b), err
}
