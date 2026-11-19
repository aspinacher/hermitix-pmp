package renameproject

import (
	"archive/zip"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"unicode/utf8"
)

// activeSpec 当前生效的命名规范。**进程启动即从 pom 读一份**（见 ReadOld），
// Run 入口再按 CLI 参数覆盖；包级变量而非参数传递，是为了让 fixZip（zip 内嵌脚本）
// 与 walk 不经传参也拿到同一份规则。
var activeSpec = ReadOld("hermitsim", "1.0.0")

// EXTS 只改这些类型（文本）。**白名单**：二进制一个字节不读。
var exts = map[string]bool{
	".java": true, ".go": true, ".rs": true, ".py": true, ".xml": true,
	".yaml": true, ".yml": true, ".md": true, ".groovy": true, ".conf": true,
	".lua": true, ".toml": true, ".json": true, ".txt": true, ".iml": true,
	".properties": true, ".cfg": true, ".ts": true, ".js": true, ".gradle": true,
	".sh": true, ".editorconfig": true, ".gitattributes": true,
}

// SKIP_DIRS 不碰的目录。
var skipDirs = map[string]bool{
	".git": true, ".tmp": true, "target": true, "node_modules": true,
	".next": true, ".idea": true, ".unpacked": true, "__pycache__": true,
}

// SKIP_SUFFIX 二进制/易误伤的后缀（zip 另行处理，不在这层）。
var skipSuffix = map[string]bool{
	".jar": true, ".zip": true, ".war": true, ".png": true, ".jpg": true,
	".gz": true, ".class": true,
}

// applyRules 用当前 activeSpec 替换（walk / fixZip 的无参入口）。
// 真正做替换与排序的是 applyRulesTo。
func applyRules(text string) (string, int) {
	return applyRulesTo(activeSpec, text)
}

// applyRulesTo 按给定规范替换（测试与 Run 共用）。**空旧串一律不产规则**：
// Go 的 strings.Count(text, 空串) 返回 len+1，会把空串当成到处都是而替换全文，
// 故 buildRules 对未装载的规范直接返 nil，这里再兜一层 skip。
//
// **长 token 优先**：按旧串长度降序遍历。
//
// 这条排序现在是承重墙（旧版 disguiser 时代只是防腐石）：本次改名
// hermitsim 到 hermitix 有三条规则靠它才不错位——类名 HermitsimApplication 必须先于
// Hermitsim、jar 名 hermitsim-1.0.0.jar 必须先于 hermitsim、artifactId 标签必须先于
// 裸短形。故 names_test.go 现在断言排序行为。
func applyRulesTo(s Spec, text string) (string, int) {
	ordered := buildRules(s)
	if len(ordered) == 0 {
		return text, 0
	}
	sort.SliceStable(ordered, func(i, j int) bool {
		return len(ordered[i][0]) > len(ordered[j][0])
	})
	total := 0
	for _, r := range ordered {
		if r[0] == "" {
			continue
		}
		if n := strings.Count(text, r[0]); n > 0 {
			text = strings.ReplaceAll(text, r[0], r[1])
			total += n
		}
	}
	return text, total
}

// fixZip 改 zip 内 *.groovy 的 import（交易组引用了宿主类包名）。
//
// 逐条重写：保留条目名/顺序/压缩方式，只替换命中的条目内容。
//
// **分两段做，且中间必须关掉读句柄**：先把整包读进内存、`Close()` 原文件，
// 再写临时文件、改名。Windows 上**原文件还开着时改名会 Access denied**
// （实测踩过：zip.OpenReader 的句柄没关就 os.Rename，两个测试同时红）。
// 顺带这也让"读失败"与"写失败"分开报，不会读到一半就改原文件。
func fixZip(path string, write bool) (int, error) {
	hits, entries, err := readZip(path)
	if err != nil {
		return hits, err
	}
	if hits == 0 || !write {
		return hits, nil
	}
	if err := writeZip(path, entries); err != nil {
		return hits, err
	}
	return hits, nil
}

// zipEntry 一个条目：名字 + 内容 + 原始压缩方式（改写时按原样保留）。
type zipEntry struct {
	name   string
	data   []byte
	method uint16
	isDir  bool
}

// readZip 整包读进内存（**读完即关句柄**）。
func readZip(path string) (int, []zipEntry, error) {
	zr, err := zip.OpenReader(path)
	if err != nil {
		return 0, nil, err
	}
	defer zr.Close() // 必须在任何写/改名之前关闭——见 fixZip 注释

	entries := make([]zipEntry, 0, len(zr.File))
	hits := 0
	for _, f := range zr.File {
		if f.FileInfo().IsDir() {
			entries = append(entries, zipEntry{f.Name, nil, f.Method, true})
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return hits, nil, fmt.Errorf("读条目 %s 失败: %w", f.Name, err)
		}
		raw, err := readAll(rc)
		_ = rc.Close()
		if err != nil {
			return hits, nil, fmt.Errorf("读条目 %s 内容失败: %w", f.Name, err)
		}
		// 只 groovy 参与替换——**其余条目一个字节不动**（二进制不该被当文本猜）
		if strings.HasSuffix(f.Name, ".groovy") {
			if text, n := applyRules(string(raw)); n > 0 {
				hits += n
				raw = []byte(text)
			}
		}
		entries = append(entries, zipEntry{f.Name, raw, f.Method, false})
	}
	return hits, entries, nil
}

// writeZip 写临时文件再改名：**改坏不留半成品**。
//
// Windows 上**改名之前必须先 Close 写句柄**：文件还开着时 os.Rename 报
// "being used by another process"（实测两个测试同时红）。故这里显式
// Close 再改名，不用 defer 兜（defer 要到函数返回才跑，赶不上改名）。
func writeZip(path string, entries []zipEntry) error {
	tmp := path + ".renametmp"
	_ = os.Remove(tmp) // 上次残留的临时文件先清掉，否则 Create 会追加

	f, err := os.Create(tmp)
	if err != nil {
		return err
	}
	zw := zip.NewWriter(f)

	fail := func(e error) error {
		_ = zw.Close()
		_ = f.Close() // **先关再删**：否则 Windows 上 Remove 也报占用
		_ = os.Remove(tmp)
		return e
	}

	for _, e := range entries {
		h := &zip.FileHeader{Name: e.name, Method: zip.Store}
		if !e.isDir {
			h.Method = e.method
		}
		w, err := zw.CreateHeader(h)
		if err != nil {
			return fail(err)
		}
		if e.isDir || len(e.data) == 0 {
			continue
		}
		if _, err := w.Write(e.data); err != nil {
			return fail(err)
		}
	}
	if err := zw.Close(); err != nil {
		return fail(err)
	}
	// **落盘 + 关句柄，两步都在改名之前**。
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// isExcludedFile 自身源码 + 重命名记录文档。
//
// 排除理由（两条都不是洁癖，是实测踩过）：
//  1. 自身含映射表，替换会毁掉规则本身。按**目录**排而不是按文件名排：
//     Go 侧有 names.go/rules.go/rename.go/renameproject.go/run.go/filemove.go，
//     按名列会漏（重构改名就又漏一次）
//     （重构改名就又漏一次），按目录 "cmd/renameproject" 则与文件名无关；
//  2. 记录文档的「旧 → 新」两列若被替换，会退化成「hermitsim → hermitsim」
//     这种读不通的自我引用——旧名在那里是**被记录的对象**，不是待改的残留。
func isExcludedFile(rel string) bool {
	// 记录文档按**前缀模式**匹配（下次改名后叫 项目重命名-<新名>.md，写死旧名会漏）
	if strings.HasPrefix(filepath.Base(rel), renameDocPrefix) && strings.HasSuffix(rel, ".md") {
		return true
	}
	if strings.HasPrefix(rel, "tools/dev/") && strings.Contains(filepath.Base(rel), "rename_project") {
		return true
	}
	return strings.Contains(rel, "cmd/renameproject/")
}

// readableText 读文件并判是否为 UTF-8 文本。
//
// 非 UTF-8 **跳过而非猜编码**：猜错会把二进制当文本改、或把 GBK 中文改乱。
func readableText(raw []byte) (string, bool) {
	if !utf8.Valid(raw) {
		return "", false
	}
	return string(raw), true
}
