package main

import (
	"testing"
)

// **每个子命令都要认 -h/--help**（exit 0）。
//
// 这条守的是一个**只在"删掉 Python、做全量巡检"时才暴露的缺陷**：cov 与 git
// 漏了 help 分支，`hutil cov --help` / `hutil git --help` 掉进「未知选项」分支
// （exit 2），而其余 18 个子命令都是 0。 mattered 不是因为难看——是因为
// `--help` 是**用户发现命令行形态的唯一入口**，而这次迁移刚把命令形态从
// `python -m tools.X` 整个换掉。
//
// 竖线分隔的清单：新增子命令时若忘了让这里认 help，测试立刻红。
var allSubcommands = []string{
	"build", "capacity", "check-all", "check-lang", "container-perf", "cov",
	"docs", "e2e-ext", "e2e-lang-stub", "e2e-smoke", "gendecl", "git",
	"load-test", "new-protocol", "packaging", "parity-check",
	"rename", "rename-project", "restart-check", "run", "tmp-clean",
	"test-report", "test-stable", "dist",
}

func Test全子命令都认Help(t *testing.T) {
	// 分发表必须与巡检清单一致——否则测试在守一张过期表
	for _, name := range allSubcommands {
		if _, ok := subcommands[name]; !ok {
			t.Fatalf("子命令 %s 在 allSubcommands 里但不在分发表中（清单过期了）", name)
		}
	}
	// 反向核对：分发表里每个键都必须在巡检清单里（否则新子命令漏检）
	for name := range subcommands {
		found := false
		for _, s := range allSubcommands {
			if s == name {
				found = true
				break
			}
		}
		if !found {
			t.Fatalf("新子命令 %s 未加进 allSubcommands（本测试因此漏检它）", name)
		}
	}

	// 逐个跑 --help：必须 0。**在进程内直调**（不起子进程），快且能拿到真返回值。
	for _, name := range allSubcommands {
		for _, flag := range []string{"-h", "--help"} {
			if code := subcommands[name]([]string{flag}); code != 0 {
				t.Fatalf("%s %s 应返回 0，实得 %d", name, flag, code)
			}
		}
	}
}

// 顶层 --help 同样必须 0（这是用户第一眼看到的东西）。
//
// main() 里 help 是 inline switch（`case "-h","--help","help": usage(); os.Exit(0)`），
// 抽不出可调函数；这里退一步断言「usage 能跑完、且分发表非空」——后者是它
// 真的在遍历 allSubcommands 的前提。
func Test顶层Help(t *testing.T) {
	if len(subcommands) == 0 {
		t.Fatal("分发表为空——usage() 会打出一张空清单")
	}
	if len(allSubcommands) != len(subcommands) {
		t.Fatalf("巡检清单 %d 项 vs 分发表 %d 项，不一致",
			len(allSubcommands), len(subcommands))
	}
	usage() // 不应 panic；输出到 stdout 由 `go test -v` 可见，属可接受噪音
}
