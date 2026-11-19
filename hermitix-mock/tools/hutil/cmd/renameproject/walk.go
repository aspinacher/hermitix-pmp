package renameproject

import (
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/paths"
)

// repoRoot 要遍历的根。**提成变量而不是直接用 paths.Root**：paths.Root 是
// 包级快照（进程启动时定，见 paths.go 的设计说明），直接用它会让 CLI 层的
// 默认不写盘这条安全属性无法被单测覆盖（测试进程的 CWD 是包目录，不是被测仓库）。
// 提出来只为可注入，别处照旧语义不变。
var repoRoot = paths.Root

// changeFile 一个被命中的文件。
type changeFile struct {
	rel string
	n   int
}

// walk 遍历仓库做内容替换。
//
// 顺序：先收集再改（而不是边遍历边改）——这样 --dry-run 与 --apply 走同一套
// 判定，不会出现预演时说改 X 个、真改时变成 Y 个的分叉。
func walk(root string, write bool) ([]changeFile, error) {
	var changed []changeFile

	err := filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
		if err != nil {
			// 读不到的目录跳过而非中断：一个权限问题不该让整次改名半途而废
			// （半途而废比不改更糟——工作区处于改了一半的状态）。
			return nil
		}
		if d.IsDir() {
			if skipDirs[d.Name()] && p != root {
				return filepath.SkipDir
			}
			return nil
		}
		rel, rerr := filepath.Rel(root, p)
		if rerr != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)
		if isExcludedFile(rel) {
			return nil
		}

		lower := strings.ToLower(filepath.Ext(p))
		if lower == ".zip" {
			n, zerr := fixZip(p, write)
			if zerr != nil {
				fmt.Fprintf(os.Stderr, "[跳过] zip 处理失败 %s: %v\n", rel, zerr)
				return nil
			}
			if n > 0 {
				changed = append(changed, changeFile{rel, n})
			}
			return nil
		}
		if skipSuffix[lower] || !exts[lower] {
			return nil
		}

		raw, rerr := os.ReadFile(p)
		if rerr != nil {
			fmt.Fprintf(os.Stderr, "[跳过] 读不到 %s: %v\n", rel, rerr)
			return nil
		}
		text, ok := readableText(raw)
		if !ok {
			return nil // 非 UTF-8 文本不猜编码
		}
		newText, n := applyRules(text)
		if n == 0 {
			return nil
		}
		changed = append(changed, changeFile{rel, n})
		if write {
			if werr := os.WriteFile(p, []byte(newText), 0o644); werr != nil {
				fmt.Fprintf(os.Stderr, "[跳过] 写不回 %s: %v\n", rel, werr)
			}
		}
		return nil
	})
	return changed, err
}

// readAll 读到底（io.ReadAll 的薄封装，集中一处便于测试替换）。
func readAll(r io.Reader) ([]byte, error) { return io.ReadAll(r) }
