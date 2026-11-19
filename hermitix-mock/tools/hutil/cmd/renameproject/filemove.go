package renameproject

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
)

// 文件/目录改名阶段。**内容替换之外的第二维**：脚本 import 改了、包名对了，
// 但目录还叫 com/bb_docs/hermitsim、文件还叫 HermitsimApplication.java，
// javac 照样报"目录与包名不符"——只改内容不改名字 = 白改。
//
// 三条实现要点：
//  1. **深者先改**（文件先于目录）：目录改名会带着内容一起搬，故必须先改
//     目录内文件名，最后改目录本身——否则改完目录，先前按旧路径收集的
//     文件改名对全部失效；
//  2. **tracked 走 git mv**：用 os.Rename 只会让 git 显示"删旧+增新"、
//     丢掉重命名历史（上百个文件时 diff 完全没法看）；
//  3. **重命名记录文档特殊处理**：`docs/项目重命名-*.md` 的名字里带的是
//     **旧项目全称**（记录对象），按短形规则会得到 hermitix.md、丢掉 -mock；
//     故它单独按 NewName 命名。

// renamePair 一次改名：旧路径 → 新路径（仓库相对）。
type renamePair struct {
	old string
	new string
}

// renameDocPattern 重命名记录文档的名字特征（内容替换排除它，但名字要改）。
const renameDocPrefix = "项目重命名-"

// nameOf 按规范改一个**路径段**（目录名/文件名同规则）：类前缀优先、短形兜底。
//
// 记录文档（名字带旧项目全称）特殊处理：按新全称命名，否则会丢掉 -mock 后缀。
func nameOf(base string, s Spec) string {
	if strings.HasPrefix(base, renameDocPrefix) {
		return renameDocPrefix + s.NewName + ".md"
	}
	if s.OldCamel != "" && strings.Contains(base, s.OldCamel) {
		base = strings.ReplaceAll(base, s.OldCamel, s.NewCamel)
	}
	if s.OldSlug != "" && strings.Contains(base, s.OldSlug) {
		base = strings.ReplaceAll(base, s.OldSlug, s.NewSlug)
	}
	return base
}

// renamePath 按规范改**整条相对路径**（逐段）：
// 包目录 com/bb_docs/hermitsim -> com/bb_docs/hermitix 这一步靠它——
// 只改基名会留下目录名与包名不符（javac 报「目录与包名不符」）。
func renamePath(rel string, s Spec) string {
	seg := strings.Split(rel, "/")
	for i, one := range seg {
		seg[i] = nameOf(one, s)
	}
	return strings.Join(seg, "/")
}

// collectRenames 遍历仓库收集改名对（不写盘，与内容替换同一套判定）。
//
// **只收「叶子改名」**：若某文件的**任一祖先目录**也会改名，则该文件不必单列——
// 目录改名会把整棵子树带过去（连同新路径）。否则会出现两种坏结果：
//  1. 重复劳动（300+ 对里绝大多数是冗余的）；
//  2. **顺序错乱**：文件先改（深者先改）后，它的新路径已含新目录名，
//     随后目录改名时旧路径已不存在 ⇒ 报错或留下半改状态。
//
// 例外：重命名记录文档的名字带旧项目全称，它所在的目录**不变**，故仍单列。
func collectRenames(root string, s Spec) []renamePair {
	var pairs []renamePair
	_ = filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
		if err != nil {
			return nil // 读不到跳过：一个权限问题不该让整次改名半途而废
		}
		if p == root {
			return nil
		}
		if d.IsDir() && skipDirs[d.Name()] {
			return filepath.SkipDir
		}
		rel, rerr := filepath.Rel(root, p)
		if rerr != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)
		if isExcludedFile(rel) {
			// **排除只针对内容替换**（映射表不能被改坏）；文件**仍要改名**——
			// 排除项里唯一该改名的是重命名记录文档（名字带旧项目全称）
			if !strings.HasPrefix(filepath.Base(rel), renameDocPrefix) {
				return nil // 自身源码不参与（含映射表与派生规则，改名会让子径失效）
			}
		}
		newRel := renamePath(rel, s)
		if newRel == rel {
			return nil
		}
		pairs = append(pairs, renamePair{rel, newRel})
		return nil
	})

	// 剔除「只因祖先目录改名、自身基名没变」的文件：它们随目录走，不必单列。
	//
	// **但基名变了的文件必须单列**（如 HermitsimApplication.java → HermitixApplication.java）：
	// 目录改名只搬路径，**不改文件自身名字**——漏了它就是「类名与文件名不符」，
	// javac 照样报错。这条区分是本阶段最容易错的一处。
	dirs := map[string]bool{}
	for _, p := range pairs {
		if isDirPath(root, p.old) {
			dirs[p.old] = true
		}
	}
	var leaves []renamePair
	for _, p := range pairs {
		if pathOnlyChanged(p) && hasRenamedAncestor(dirs, p.old) {
			continue // 只随目录搬走，自身名字没变
		}
		leaves = append(leaves, p)
	}
	// 浅者先改（目录先改，文件后改）——与「深者先改」相反：
	// 目录改名会把子树带过去，文件随后在新位置改自身名字
	sort.SliceStable(leaves, func(i, j int) bool {
		return strings.Count(leaves[i].old, "/") < strings.Count(leaves[j].old, "/")
	})
	return leaves
}

// isDirPath 判断绝对路径是否是目录。
func isDirPath(root, rel string) bool {
	fi, err := os.Stat(filepath.Join(root, filepath.FromSlash(rel)))
	return err == nil && fi.IsDir()
}

// pathOnlyChanged 判断这次改名**只动了路径、没动基名**（基名相同 ⇒ 目录改名会带着走）。
func pathOnlyChanged(p renamePair) bool {
	return filepath.Base(p.old) == filepath.Base(p.new)
}

// hasRenamedAncestor 判断该路径是否有祖先在待改名集合里。
func hasRenamedAncestor(dirs map[string]bool, rel string) bool {
	for d := range dirs {
		if d != rel && strings.HasPrefix(rel, d+"/") {
			return true
		}
	}
	return false
}

// applyRenames 执行改名。返回实际改动数。
func applyRenames(pairs []renamePair, write bool) (int, error) {
	if len(pairs) == 0 {
		return 0, nil
	}
	tracked, gerr := trackedFiles()
	if gerr != nil {
		return 0, gerr
	}
	n := 0
	for _, p := range pairs {
		oldAbs := filepath.Join(repoRoot, filepath.FromSlash(p.old))
		newAbs := filepath.Join(repoRoot, filepath.FromSlash(p.new))
		if _, err := os.Stat(oldAbs); err != nil {
			// 已被父目录改名带走：理论上深者先改不会发生，留痕不静默
			fmt.Fprintf(os.Stderr, "[跳过] 改名来源不存在 %s: %v\n", p.old, err)
			continue
		}
		n++
		if !write {
			continue
		}
		if err := os.MkdirAll(filepath.Dir(newAbs), 0o755); err != nil {
			return n, fmt.Errorf("建目标目录失败 %s: %w", p.new, err)
		}
		if tracked[p.old] {
			if err := gitMv(p.old, p.new); err != nil {
				return n, fmt.Errorf("git mv 失败 %s -> %s: %w", p.old, p.new, err)
			}
		} else if err := os.Rename(oldAbs, newAbs); err != nil {
			return n, fmt.Errorf("改名失败 %s -> %s: %w", p.old, p.new, err)
		}
	}
	return n, nil
}

// trackedFiles 被 git 跟踪的相对路径集合（一次 ls-files，别每个文件调一次）。
func trackedFiles() (map[string]bool, error) {
	out, err := exec.Command("git", "ls-files").Output()
	if err != nil {
		// 不是 git 仓库（或没有 git）：全部走 os.Rename，不算失败
		return map[string]bool{}, nil
	}
	set := map[string]bool{}
	for _, line := range strings.Split(string(out), "\n") {
		if s := strings.TrimSpace(line); s != "" {
			set[filepath.ToSlash(s)] = true
		}
	}
	return set, nil
}

// gitMv 用 git mv 改名（保重命名历史）。
func gitMv(oldRel, newRel string) error {
	cmd := exec.Command("git", "mv", filepath.FromSlash(oldRel), filepath.FromSlash(newRel))
	cmd.Dir = repoRoot
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("%v: %s", err, string(out))
	}
	return nil
}
