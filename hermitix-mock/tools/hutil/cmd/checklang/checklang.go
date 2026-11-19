// Package checklang lang/* 的构建守卫：改共享契约后跑一次，确认 Go / Rust /
// OpenResty 三条路线还活着。
//
// 从 `tools/dev/check_lang.py` 迁来。
//
// ## 为什么要有这个工具
//
// **并行分支最大的腐烂风险是"契约变了、另一边没人知道"**。
// 《多语言重构/02-多语言运行对接》的 wire 契约是 Java 服务化层与三条 lang/*
// 分支的唯一共同语言，但它没有编译器帮你看守——Java 侧改了 `/__api` 的字段名，
// Go/Rust 那侧要到下次有人手工构建时才报错，那时可能已经过了几周。
//
// 本工具把"那下次"变成一条命令。
//
// ## main 上的行为：**exit 3 + 指路**（必须逐字保留）
//
// 2026-11-09 起 main 只保留 Java 实现，三条语言实现整体在 `preview/multi-lang` 分支。
// 若不做事前检查，它会在每个 probe 里各报一次「未找到 impl/go/go.mod」，
// 看起来像工具链坏了，实际只是分支不对（Python 版实测过这种误导）。
//
// **exit 3 是约定俗成的「本分支不适用」**——`check_all` 据此判 SKIP 而非 FAIL。
// 没有这个约定，main 上跑 check_all 会永远红一项，很快被当成噪音忽略掉。
package checklang

import (
	"fmt"
	"os"
	"path/filepath"
)

// previewBranch 三条语言实现所在的分支。
const previewBranch = "preview/multi-lang"

// langRoot impl/（语言实现的父目录）。
var langRoot = filepath.Join(pathsRoot(), "impl")

// langDirs 三条语言实现的目录名（与 impl/ 下的子目录同名）。
var langDirs = []string{"go", "rust", "openresty"}

func langDir(name string) string { return filepath.Join(langRoot, name) }

// requireLangImpl main 上没有三语言实现时，明确指路并返回 false。
//
// 输出与 Python 版逐字一致（它是用户照做的话术，改了会让两分支提示不同）。
func requireLangImpl() bool {
	var missing []string
	for _, d := range langDirs {
		if !isDir(langDir(d)) {
			missing = append(missing, "impl/"+d)
		}
	}
	if len(missing) == 0 {
		return true
	}
	fmt.Fprintln(os.Stderr, "本分支只有 Java 挡板实现（仓库根 Maven 工程）；三条语言实现不在 main 上。")
	fmt.Fprintf(os.Stderr, "它们整体维护在 `%s` 分支（含 impl/go、impl/rust、impl/openresty、impl/testdata）。\n",
		previewBranch)
	fmt.Fprintf(os.Stderr, "契约同步校验请在该分支上跑：git checkout %s && hutil check-lang\n",
		previewBranch)
	fmt.Fprintf(os.Stderr, "（缺少: %s）\n", joinCN(missing, ", "))
	return false
}

func isDir(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && fi.IsDir()
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

// joinCN 用中文顿号风格的逗号连接（Python 版是 ", "，保持不变以免两分支措辞分叉）。
func joinCN(list []string, sep string) string {
	out := ""
	for i, s := range list {
		if i > 0 {
			out += sep
		}
		out += s
	}
	return out
}
