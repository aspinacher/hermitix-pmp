// hx-stamp 报告「源码与构建产物的新旧关系」。
//
// 为什么单独做个工具：本会话连续三次因为调了已删除的 `python tools/mvn.py`
// （命令实际没执行），拿旧 jar 测、得出「修复没生效」的错误结论。
// 根子是**「我刚才跑的是新代码还是旧产物」这个判断太容易出错**，
// 而它决定后面所有结论的真假。
//
// 用法：
//
//	hx-stamp          # 人类可读的对比
//	hx-stamp --json   # 机器可读，便于脚本断言
package main

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

func main() {
	buildutil.ForceUtf8()

	root := buildutil.RepoRoot()
	if root == "" {
		buildutil.Die("未找到仓库根目录（向上找不到 pom.xml）；请在 hermitix-seed 仓库内调用")
	}

	srcNewest, jarTime, err := stampOf(root)
	if err != nil {
		buildutil.Die("%v", err)
	}

	stale := jarTime.Before(srcNewest)
	// Go 辅助脚本与文档改动不影响 jar 内容，单独提示、不判 stale
	toolNewest := newestMtime(root, "tools", ".go")
	docNewest := newestMtime(root, "docs", ".md")
	notes := []string{}
	if toolNewest.After(jarTime) {
		notes = append(notes, fmt.Sprintf("tools/ 有更新（%s），如需生效要 go build -o bin/... ./cmd/...",
			toolNewest.Format("15:04:05")))
	}
	if docNewest.After(srcNewest) {
		notes = append(notes, "docs/ 有更新（不影响 jar）")
	}
	report := map[string]any{
		"root":        root,
		"newestSrc":   srcNewest.Format(time.RFC3339Nano),
		"jar":         jarTime.Format(time.RFC3339Nano),
		"stale":       stale,
		"notes":       notes,
		"driftSecs":   int(srcNewest.Sub(jarTime).Seconds()),
	}

	// --json 供脚本断言；人类默认看可读格式
	if len(os.Args) > 1 && os.Args[1] == "--json" {
		b, _ := json.Marshal(report)
		fmt.Println(string(b))
		if stale {
			os.Exit(1)
		}
		return
	}

	fmt.Println("最新源码改动：", report["newestSrc"])
	fmt.Println("已构建 jar  ：", report["jar"])
	if stale {
		fmt.Printf("⚠ 产物过期 %d 秒——现在跑 CLI 验的是旧代码。先 `hx-mvn -o -q -DskipTests package` 再下结论。\n",
			report["driftSecs"])
		os.Exit(1)
	}
	for _, n := range notes {
		fmt.Println("  ·", n)
	}
	fmt.Println("✓ Java 产物比源码新，可以放心验证。")
}

// stampOf 取「源码最新改动时间」与 target/*.jar 的改动时间。
//
// 源码范围刻意包含 src/ 与 tools/： jar 里既有 Java 产物，也受 Go 辅助脚本影响
// （改 tools/ 后 jar 不会变，但那不影响 CLI 验证——真正要防的是改了 Java 却拿旧 jar 验）。
// 只扫 src/ 会漏掉 Java 侧的改动被 Go 侧时间戳掩盖的情况，所以两边都取最大者。
func stampOf(root string) (time.Time, time.Time, error) {
	var newest time.Time
	for _, rel := range []string{"src", "tools"} {
		dir := filepath.Join(root, rel)
		if _, err := os.Stat(dir); err != nil {
			continue
		}
		err := filepath.Walk(dir, func(p string, info os.FileInfo, err error) error {
			if err != nil {
				return nil
			}
			if info.IsDir() {
				// target/ 与 bin/ 是产物，不该参与「源码时间」比较
				base := filepath.Base(p)
				if base == "target" || base == "bin" || base == ".git" {
					return filepath.SkipDir
				}
				return nil
			}
			if strings.HasSuffix(p, ".java") {
				if m := info.ModTime(); m.After(newest) {
					newest = m
				}
			}
			return nil
		})
		if err != nil {
			return newest, time.Time{}, err
		}
	}
	if newest.IsZero() {
		return newest, time.Time{}, fmt.Errorf("在 %s 下没找到 .java/.go 文件", root)
	}

	matches, err := filepath.Glob(filepath.Join(root, "target", "*.jar"))
	if err != nil || len(matches) == 0 {
		return newest, time.Time{}, fmt.Errorf("未找到 target/*.jar，先构建")
	}
	sort.Strings(matches)
	var jarTime time.Time
	for _, m := range matches {
		if info, e := os.Stat(m); e == nil && info.ModTime().After(jarTime) {
			jarTime = info.ModTime()
		}
	}
	return newest, jarTime, nil
}

// newestMtime 取某目录下指定后缀的最新改动时间。
func newestMtime(root, rel, suffix string) time.Time {
	var newest time.Time
	dir := filepath.Join(root, rel)
	if _, err := os.Stat(dir); err != nil {
		return newest
	}
	_ = filepath.Walk(dir, func(p string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		if strings.HasSuffix(p, suffix) {
			if m := info.ModTime(); m.After(newest) {
				newest = m
			}
		}
		return nil
	})
	return newest
}
