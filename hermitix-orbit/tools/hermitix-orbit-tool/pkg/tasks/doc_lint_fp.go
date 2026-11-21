package tasks

import (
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
