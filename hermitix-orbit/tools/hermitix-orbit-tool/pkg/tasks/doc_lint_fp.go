package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

// S-312 P4：功能设计一致性四查（先行两查；接口新鲜度与模块边界待 module.json 化后启用）。

var fpIDRe = regexp.MustCompile("[A-Z]{1,4}-[0-9]+")

// checkFpReconcile：功能点总览与各域 01_功能点清单 的 FP 编号对账（域清单有而总览无 → 报）。
func checkFpReconcile(docs string) []string {
	var problems []string
	ovPath := filepath.Join(docs, "08_功能设计", "00_功能点总览.md")
	ovBytes, err := os.ReadFile(ovPath)
	if err != nil {
		return []string{"缺功能点总览：08_功能设计/00_功能点总览.md"}
	}
	ovIds := map[string]bool{}
	for _, id := range fpIDRe.FindAllString(string(ovBytes), -1) {
		ovIds[id] = true
	}
	for _, dom := range domainDirsOf(filepath.Join(docs, "08_功能设计")) {
		listPath := filepath.Join(docs, "08_功能设计", dom, "01_功能点清单.md")
		lb, err := os.ReadFile(listPath)
		if err != nil {
			continue
		}
		for _, id := range fpIDRe.FindAllString(string(lb), -1) {
			if !ovIds[id] {
				problems = append(problems, "FP 对账："+dom+"/"+id+" 在域清单但总览未登记")
			}
		}
	}
	return problems
}

// checkDesignFreshness：设计册册头「最后核对」超 30 天 → stale（未标注的册暂不报）。
func checkDesignFreshness(docs string) []string {
	var problems []string
	cutoff := time.Now().AddDate(0, 0, -30)
	dateRe := regexp.MustCompile("最后核对[:：] *(2026-[0-9]{2}-[0-9]{2}|20[0-9]{2}-[0-9]{2}-[0-9]{2})")
	for _, f := range globMdUnder(filepath.Join(docs, "08_功能设计")) {
		b, err := os.ReadFile(f)
		if err != nil {
			continue
		}
		m := dateRe.FindStringSubmatch(string(b))
		if m == nil {
			continue
		}
		d, err := time.Parse("2006-01-02", m[1])
		if err == nil && d.Before(cutoff) {
			rel := strings.TrimPrefix(filepath.ToSlash(f), filepath.ToSlash(docs)+"/")
			problems = append(problems, "设计册新鲜度："+rel+"（最后核对 "+m[1]+" 超 30 天）")
		}
	}
	return problems
}

// checkModuleRequires：module.json 的 requires / imports 声明的模块 id 必须存在——
// app/modules/<id>/（模块目录）或内核内嵌 app/backend/src/main/resources/modules/<id>/ 二者有其一，
// 缺失即报（D5 拍板点 4 配套：requires 保留为纯声明，但对账必须机械可验、不许烂掉）。
func checkModuleRequires(root string) []string {
	var problems []string
	known := map[string]bool{}
	type moduleDecl struct {
		rel      string
		requires []string
		imports  []string
	}
	var declared []moduleDecl
	roots := []string{
		filepath.Join(root, "app", "modules"),
		filepath.Join(root, "app", "backend", "src", "main", "resources", "modules"),
	}
	for _, base := range roots {
		entries, err := os.ReadDir(base)
		if err != nil {
			continue
		}
		for _, e := range entries {
			if !e.IsDir() {
				continue
			}
			data, err := os.ReadFile(filepath.Join(base, e.Name(), manifestName))
			if err != nil {
				continue
			}
			var head struct {
				ID       string   `json:"id"`
				Requires []string `json:"requires"`
				Imports  []string `json:"imports"`
			}
			if json.Unmarshal(data, &head) != nil || head.ID == "" {
				continue
			}
			known[head.ID] = true
			rel, _ := filepath.Rel(root, filepath.Join(base, e.Name(), manifestName))
			declared = append(declared, moduleDecl{rel: filepath.ToSlash(rel), requires: head.Requires, imports: head.Imports})
		}
	}
	if len(declared) == 0 {
		return []string{"requires 对账：app/modules 与内核内嵌均未发现 " + manifestName + "——模块目录口径或结构变了，请核对该查"}
	}
	for _, d := range declared {
		for _, ref := range d.requires {
			if ref != "" && !known[ref] {
				problems = append(problems, fmt.Sprintf("requires 对账：%s 的 requires=[%s] 指向的模块 id 不存在（app/modules 与内核内嵌均无）", d.rel, ref))
			}
		}
		for _, ref := range d.imports {
			if ref != "" && !known[ref] {
				problems = append(problems, fmt.Sprintf("requires 对账：%s 的 imports=[%s] 指向的模块 id 不存在（app/modules 与内核内嵌均无）", d.rel, ref))
			}
		}
	}
	return problems
}

func domainDirsOf(base string) []string {
	var out []string
	entries, err := os.ReadDir(base)
	if err != nil {
		return out
	}
	for _, e := range entries {
		if e.IsDir() {
			out = append(out, e.Name())
		}
	}
	return out
}

func globMdUnder(base string) []string {
	var out []string
	_ = filepath.Walk(base, func(p string, info os.FileInfo, err error) error {
		if err == nil && !info.IsDir() && strings.HasSuffix(p, ".md") {
			out = append(out, p)
		}
		return nil
	})
	return out
}
