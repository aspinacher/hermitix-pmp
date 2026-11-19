package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/config"
)

// renameTask：全仓产品改名 sweep（S-301）。
//
// **用法**：rename --from hermitix --to hermitix-orbit [--apply]
//   默认 **dry-run**（只报告将改什么，不落盘）——改名是全仓大动作，
// 先看清单再动手；--apply 才写文件。
type renameTask struct{}

func init() { Register("rename", renameTask{}) }

func (renameTask) Desc() string {
	return "全仓产品改名 sweep（默认 dry-run；--apply 落盘；Java 包豁免）"
}

func (renameTask) Run(opts []config.Option) error {
	return fmt.Errorf("rename 需要 --from/--to 参数（如：rename --from hermitix --to hermitix-orbit）")
}

// skipExts：二进制/产物文件不进文本 sweep（文件名改名走文件改名清单）。
var skipExts = map[string]bool{
	".exe": true, ".jar": true, ".zip": true, ".png": true, ".jpg": true, ".jpeg": true,
	".gif": true, ".ico": true, ".pdf": true, ".jks": true, ".ttf": true, ".woff": true,
	".woff2": true, ".db": true, ".class": true,
}

// skipDirs：生成物/依赖/版本库不扫（未跟踪内容本就不在 git ls-files 里，双保险）。
var renameSkipDirs = map[string]bool{
	".git": true, "node_modules": true, "target": true, "var": true,
	"frontend-dist": true, "dist": true, "__pycache__": true,
}

func (renameTask) RunWith(opts []config.Option, args []string) error {
	from := strings.TrimSpace(flagOr(args, "--from", ""))
	to := strings.TrimSpace(flagOr(args, "--to", ""))
	apply := hasFlag(args, "--apply")
	if from == "" || to == "" {
		return fmt.Errorf("rename 需要 --from 与 --to（identity.yaml 的 rename.from 是缺省旧名）")
	}
	if from == to {
		return fmt.Errorf("--from 与 --to 相同：无事可做")
	}
	toNoHyphen := strings.ReplaceAll(to, "-", "")

	files, err := gitTrackedFiles()
	if err != nil {
		return err
	}
	type hit struct {
		path  string
		count int
	}
	var hits []hit
	total := 0
	for _, rel := range files {
		ext := strings.ToLower(filepath.Ext(rel))
		if skipExts[ext] {
			continue
		}
		if rel == "pnpm-lock.yaml" || rel == "package-lock.json" {
			continue // 锁文件不文本 sweep——apply 后 pnpm install 重建
		}
		path := filepath.Join(RepoRoot(), filepath.FromSlash(rel))
		body, rerr := os.ReadFile(path)
		if rerr != nil {
			continue
		}
		if !isMostlyText(body) {
			continue
		}
		newBody, n := applyRenameMapping(string(body), from, to, toNoHyphen, strings.HasSuffix(rel, ".java"))
		if n == 0 {
			continue
		}
		total += n
		hits = append(hits, hit{rel, n})
		if apply {
			if werr := os.WriteFile(path, []byte(newBody), 0o644); werr != nil {
				return fmt.Errorf("写 %s 失败：%w", rel, werr)
			}
		}
	}
	sort.Slice(hits, func(i, j int) bool { return hits[i].count > hits[j].count })
	mode := "dry-run（未落盘；加 --apply 执行）"
	if apply {
		mode = "APPLIED（已落盘）"
	}
	fmt.Printf("rename %s → %s：%s\n", from, to, mode)
	fmt.Printf("  文本文件改动 %d 个 / 替换 %d 处\n", len(hits), total)
	for i, h := range hits {
		if i >= 12 {
			fmt.Printf("  … 另有 %d 个文件\n", len(hits)-12)
			break
		}
		fmt.Printf("  %-70s %d 处\n", h.path, h.count)
	}

	// 工具目录与二进制改名（文本引用已同步，这里只挪实体）。
	oldToolDir := filepath.Join("tools", from+"-tool")
	newToolDir := filepath.Join("tools", to+"-tool")
	if dirExists(filepath.Join(RepoRoot(), oldToolDir)) {
		if apply {
			if err := gitMv(oldToolDir, newToolDir); err != nil {
				return err
			}
			fmt.Printf("  目录改名：%s → %s\n", oldToolDir, newToolDir)
		} else {
			fmt.Printf("  [计划] 目录改名：%s → %s\n", oldToolDir, newToolDir)
		}
	}
	oldBin := filepath.Join("tools", "bin", from+"-tool.exe")
	newBin := filepath.Join("tools", "bin", to+"-tool.exe")
	if fileExists(filepath.Join(RepoRoot(), oldBin)) {
		if apply {
			if err := gitMv(oldBin, newBin); err != nil {
				return err
			}
			fmt.Printf("  二进制改名：%s → %s\n", oldBin, newBin)
		} else {
			fmt.Printf("  [计划] 二进制改名：%s → %s\n", oldBin, newBin)
		}
	}

	// 其余**文件名含旧名**的入库文件：文本 sweep 已改内容，实体名一并 git mv。
	for _, rel := range files {
		base := filepath.Base(rel)
		if !strings.Contains(base, from) || strings.Contains(base, to) {
			continue
		}
		newRel := filepath.ToSlash(filepath.Join(filepath.Dir(rel), strings.ReplaceAll(base, from, to)))
		if apply {
			if err := gitMv(rel, newRel); err != nil {
				return fmt.Errorf("文件改名 %s → %s 失败：%w", rel, newRel, err)
			}
			fmt.Printf("  文件改名：%s → %s\n", rel, newRel)
		} else {
			fmt.Printf("  [计划] 文件改名：%s → %s\n", rel, newRel)
		}
	}
	if !apply {
		fmt.Println("  dry-run 结束：确认清单后加 --apply 执行。")
	}
	return nil
}

// applyRenameMapping 按序替换；返回新内容与替换处数。
//
// **防二次命中**（S-300 实测踩坑）：to / toNoHyphen 都以 from 为子串，规则②③的产出若不保护，
// 会被步骤④的泛规则再打一次（hermitixorbit → hermitix-orbit → 修复后仍残留）。
// 故在泛规则**之前**把 to / toNoHyphen 藏进 ASCII 占位符（ZZTONAMEZZ 等，文本里不可能自然出现），
// 泛规则只吃真正的旧裸名，最后统一还原；顺带自愈「改名的文档里先写的 hermitix-orbit」。
// Java 包 token 同理全程占位（包名是组织命名空间，不随产品变——CLAUDE.md 第三十条）。
func applyRenameMapping(content, from, to, toNoHyphen string, isJava bool) (string, int) {
	before := content
	pkgPH := "ZZJAVAPKGZZ"
	toPH := "ZZTONAMEZZ"
	noHyPH := "ZZTONOHYPHENZZ"
	// 1) 保护 Java 包 token（声明 / 导入 / 字符串引用一并）
	content = strings.ReplaceAll(content, "com.bb_docs."+from, pkgPH)
	// 2) 禁连字符语境：MySQL 库名 / 用户 / 密码（产出 = toNoHyphen）
	content = strings.ReplaceAll(content, "db:3306/"+from+","+from+","+from, "db:3306/"+toNoHyphen+","+toNoHyphen+","+toNoHyphen)
	content = strings.ReplaceAll(content, "db:3306/"+from+"?", "db:3306/"+toNoHyphen+"?")
	content = strings.ReplaceAll(content, ":-"+from+"}", ":-"+toNoHyphen+"}")
	content = strings.ReplaceAll(content, "DB_USERNAME="+from, "DB_USERNAME="+toNoHyphen)
	content = strings.ReplaceAll(content, "DB_PASSWORD="+from, "DB_PASSWORD="+toNoHyphen)
	content = strings.ReplaceAll(content, "DB_NAME="+from, "DB_NAME="+toNoHyphen)
	content = strings.ReplaceAll(content, "-u"+from, "-u"+toNoHyphen)
	content = strings.ReplaceAll(content, "-p"+from, "-p"+toNoHyphen)
	// 2b) 小写连写标识符（hermitixhttp / hermitix_jvm_memory_bytes——产出 = toNoHyphen 前缀）
	idRE := regexp.MustCompile(regexp.QuoteMeta(from) + "([a-z0-9_]+)")
	content = idRE.ReplaceAllString(content, toNoHyphen+"$1")
	// 3) 展示层大写（仅非 .java；产出 = to）
	if !isJava {
		content = strings.ReplaceAll(content, "Hermitix", to)
	}
	// 3b) **防二次命中**：to 与 toNoHyphen 藏起来，泛规则只吃旧裸名
	content = strings.ReplaceAll(content, to, toPH)
	content = strings.ReplaceAll(content, toNoHyphen, noHyPH)
	// 4) 泛规则：from → to
	content = strings.ReplaceAll(content, from, to)
	// 5) 还原全部占位
	content = strings.ReplaceAll(content, noHyPH, toNoHyphen)
	content = strings.ReplaceAll(content, toPH, to)
	content = strings.ReplaceAll(content, pkgPH, "com.bb_docs."+from)
	if content == before {
		return content, 0
	}
	return content, strings.Count(before, from)
}

// gitTrackedFiles 列出全部入库文件（相对 slash 路径）。
func gitTrackedFiles() ([]string, error) {
	out, err := shellOutput(RepoRoot(), "git", "ls-files", "-z")
	if err != nil {
		return nil, fmt.Errorf("git ls-files 失败：%w", err)
	}
	var files []string
	for _, rel := range strings.Split(out, "\x00") {
		rel = strings.TrimSpace(rel)
		if rel == "" {
			continue
		}
		skip := false
		for _, seg := range strings.Split(rel, "/") {
			if renameSkipDirs[seg] {
				skip = true
				break
			}
		}
		if !skip {
			files = append(files, rel)
		}
	}
	return files, nil
}

// isMostlyText 粗判：前 8KB 内没有 NUL 即按文本处理。
func isMostlyText(body []byte) bool {
	n := len(body)
	if n > 8192 {
		n = 8192
	}
	for i := 0; i < n; i++ {
		if body[i] == 0 {
			return false
		}
	}
	return true
}

// gitMv 用 git mv 改名（保留历史）。
func gitMv(oldRel, newRel string) error {
	_, err := shellOutput(RepoRoot(), "git", "mv", oldRel, newRel)
	return err
}
