package tasks

import (
	"encoding/json"
	"fmt"
	"os/exec"
	"regexp"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/config"
)

// contract_probe：契约对齐探针——比对 main 与重构分支的**声明层差异**，输出可排期的「对齐包」。
//
// 由 Python 版等价迁移（T-20 切片 1，Python 版已退役；输出逐字 diff 等价）：
// 比对三样跨语言可消费的声明——接口面（openapi.json 的 (method,path)）、SQL 目录（`-- name:` key）、
// 建表脚本（schema-*.sql 的表名）。探针只读（git show / ls-tree），不改任何工作区状态。
// 输出与 Python 版逐字同构，便于迁移期 diff 验收。
type contractProbeTask struct{}

func (contractProbeTask) Run(opts []config.Option) error { return runContractProbe(nil) }

func (contractProbeTask) RunWith(opts []config.Option, args []string) error { return runContractProbe(args) }

func (contractProbeTask) Desc() string {
	return "契约对齐探针：比对 main 与重构分支的声明层差异"
}

func init() { Register("contract_probe", contractProbeTask{}) }

// probeBranches 参与比对的分支：本地名 → ref + 契约文件候选（按序取第一份存在的）+ SQL 根 glob。
// go 分支把声明搬到了 go/plugins/<id>/，SQL 根与 main 不同（这正是差异来源之一）。
var probeBranches = map[string]struct {
	Ref      string
	OpenAPI  []string
	SQLRoots []string
}{
	"main": {
		Ref:      "origin/main",
		OpenAPI:  []string{"docs/06_接口参考/openapi.json", "docs/openapi.json"},
		SQLRoots: []string{"app/plugins/*/sql/*.sql"},
	},
	"go": {
		Ref:      "origin/feature/go-refactor",
		OpenAPI:  []string{"docs/openapi.json"},
		SQLRoots: []string{"go/plugins/*/sql/*.sql"},
	},
	"rust": {
		Ref:      "origin/feature/rust-refactor",
		// openapi.json 是同步过的那份；openapi-rust.json 是同分支旧导出，只作兜底，别放前面。
		OpenAPI:  []string{"docs/openapi.json", "docs/openapi-rust.json"},
		SQLRoots: []string{"app/plugins/*/sql/*.sql"},
	},
}

var (
	probeNameRE  = regexp.MustCompile(`(?m)^--\s*name:\s*(\S+)`)
	probeTableRE = regexp.MustCompile(`(?i)create\s+table\s+(?:if\s+not\s+exists\s+)?[` + "`" + `"]?(\w+)`)
)

// probeGitShow 取某分支上某文件内容；不存在返回 ("", false)。
func probeGitShow(ref, path string) (string, bool) {
	cmd := exec.Command("git", "show", ref+":"+path)
	cmd.Dir = RepoRoot()
	out, err := cmd.Output()
	if err != nil {
		return "", false
	}
	return string(out), true
}

// probeGitFiles 列某分支全部文件（一次 ls-tree，多 pattern 复用）。
func probeGitFiles(ref string) []string {
	cmd := exec.Command("git", "ls-tree", "-r", "--name-only", ref)
	cmd.Dir = RepoRoot()
	out, err := cmd.Output()
	if err != nil {
		return nil
	}
	return strings.Split(strings.TrimRight(string(out), "\n"), "\n")
}

// probeGlob 把 python 风格 glob（app/plugins/*/sql/*.sql）编译成正则（与原版同口径：段间 .*?）。
func probeGlob(pattern string) *regexp.Regexp {
	parts := strings.Split(pattern, "*")
	for i, p := range parts {
		parts[i] = regexp.QuoteMeta(p)
	}
	return regexp.MustCompile(".*?" + strings.Join(parts, ".*?"))
}

func probeInterface(ref string, candidates []string) map[string]bool {
	for _, path := range candidates {
		raw, ok := probeGitShow(ref, path)
		if !ok {
			continue
		}
		var doc struct {
			Paths map[string]map[string]json.RawMessage `json:"paths"`
		}
		if json.Unmarshal([]byte(raw), &doc) != nil {
			continue
		}
		out := map[string]bool{}
		for p, methods := range doc.Paths {
			for m := range methods {
				out[strings.ToUpper(m)+" "+p] = true
			}
		}
		return out
	}
	return map[string]bool{}
}

func probeSQLKeys(ref string, files []string, roots []string) map[string]bool {
	keys := map[string]bool{}
	for _, root := range roots {
		re := probeGlob(root)
		for _, path := range files {
			if !re.MatchString(path) {
				continue
			}
			if raw, ok := probeGitShow(ref, path); ok && raw != "" {
				for _, m := range probeNameRE.FindAllStringSubmatch(raw, -1) {
					keys[m[1]] = true
				}
			}
		}
	}
	return keys
}

func probeTables(ref string, files []string) map[string]bool {
	tables := map[string]bool{}
	for _, pattern := range []string{"app/plugins/*/db/schema-*.sql", "go/plugins/*/db/schema-*.sql"} {
		re := probeGlob(pattern)
		for _, path := range files {
			if !re.MatchString(path) {
				continue
			}
			if raw, ok := probeGitShow(ref, path); ok && raw != "" {
				for _, m := range probeTableRE.FindAllStringSubmatch(raw, -1) {
					tables[m[1]] = true
				}
			}
		}
	}
	return tables
}

// probeGroup 把 path 按第 4 段（/api/v1/<段>/…）归组，便于看出「缺的是哪个特性」。
func probeGroup(items []string) map[string][]string {
	out := map[string][]string{}
	for _, item := range items {
		segs := strings.Split(item, "/")
		seg := "(其它)"
		if len(segs) > 3 {
			seg = segs[3]
		}
		out[seg] = append(out[seg], item)
	}
	return out
}

func sortedKeysSet(set map[string]bool) []string {
	out := make([]string, 0, len(set))
	for k := range set {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}

func runContractProbe(args []string) error {
	branch := flagOr(args, "--branch", "")
	format := flagOr(args, "--format", "text")
	if format != "text" && format != "md" {
		return fmt.Errorf("--format 只支持 text|md，收到：%s", format)
	}
	targets := make([]string, 0, len(probeBranches))
	for name := range probeBranches {
		if name != "main" {
			targets = append(targets, name)
		}
	}
	sort.Strings(targets)
	if branch != "" {
		if _, ok := probeBranches[branch]; !ok || branch == "main" {
			return fmt.Errorf("--branch 只支持 go|rust，收到：%s", branch)
		}
		targets = []string{branch}
	}

	mainRef := probeBranches["main"].Ref
	mainFiles := probeGitFiles(mainRef)
	baseIface := probeInterface(mainRef, probeBranches["main"].OpenAPI)
	baseSQL := probeSQLKeys(mainRef, mainFiles, probeBranches["main"].SQLRoots)
	baseTables := probeTables(mainRef, mainFiles)
	fmt.Printf("基线 %s：接口 %d · SQL key %d · 表 %d\n\n", mainRef, len(baseIface), len(baseSQL), len(baseTables))

	total := 0
	for _, name := range targets {
		b := probeBranches[name]
		files := probeGitFiles(b.Ref)
		iface := probeInterface(b.Ref, b.OpenAPI)
		sql := probeSQLKeys(b.Ref, files, b.SQLRoots)
		tables := probeTables(b.Ref, files)
		// 接口面缺口按 path 归并（python 版丢 method 只留 path）
		missIfaceSet := map[string]bool{}
		for k := range baseIface {
			if !iface[k] {
				missIfaceSet[strings.SplitN(k, " ", 2)[1]] = true
			}
		}
		missIface := sortedKeysSet(missIfaceSet)
		var missSQL, missTables []string
		for _, k := range sortedKeysSet(baseSQL) {
			if !sql[k] {
				missSQL = append(missSQL, k)
			}
		}
		for _, k := range sortedKeysSet(baseTables) {
			if !tables[k] {
				missTables = append(missTables, k)
			}
		}

		gap := len(missIface) + len(missSQL) + len(missTables)
		total += gap
		head := fmt.Sprintf("=== %s（ref %s）缺口 %d 项 ===", name, b.Ref, gap)
		fmt.Println(head)
		if gap == 0 {
			fmt.Printf("  无差异——声明层与 main 一致\n\n")
			continue
		}
		if format == "md" {
			fmt.Printf("\n#### %s\n", head)
			fmt.Println("| 层 | 缺口数 | 分布 |")
			fmt.Println("|---|---|---|")
		} else {
			fmt.Printf("  接口面缺 %d 个 path · SQL key 缺 %d 条 · 表缺 %d 个\n", len(missIface), len(missSQL), len(missTables))
		}

		for _, layer := range []struct {
			label string
			items []string
			iface bool
		}{{"接口", missIface, true}, {"SQL", missSQL, false}, {"表", missTables, false}} {
			if len(layer.items) == 0 {
				continue
			}
			var grouped map[string][]string
			if layer.iface {
				grouped = probeGroup(layer.items)
			} else {
				grouped = map[string][]string{"(SQL/表)": layer.items}
			}
			if format == "md" {
				type kv struct {
					k string
					n int
				}
				rows := make([]kv, 0, len(grouped))
				for k, v := range grouped {
					rows = append(rows, kv{k, len(v)})
				}
				sort.Slice(rows, func(i, j int) bool { return rows[i].n > rows[j].n })
				dist := make([]string, 0, len(rows))
				for _, r := range rows {
					dist = append(dist, fmt.Sprintf("/%s %d", r.k, r.n))
				}
				fmt.Printf("| %s | %d | %s |\n", layer.label, len(layer.items), strings.Join(dist, "；"))
			} else {
				fmt.Printf("  ── %s（%d）──\n", layer.label, len(layer.items))
				type kv struct {
					k string
					v []string
				}
				rows := make([]kv, 0, len(grouped))
				for k, v := range grouped {
					rows = append(rows, kv{k, v})
				}
				sort.Slice(rows, func(i, j int) bool { return len(rows[i].v) > len(rows[j].v) })
				for _, r := range rows {
					fmt.Printf("    /%s: %d\n", r.k, len(r.v))
					for i, p := range r.v {
						if i >= 6 {
							fmt.Printf("       …另 %d 条\n", len(r.v)-6)
							break
						}
						fmt.Printf("       %s\n", p)
					}
				}
			}
		}
		fmt.Println()
	}
	fmt.Printf("合计缺口 %d 项。按《跨分支协作机制》把聚成同一特性的缺口做成一个「对齐包」逐个跟。\n", total)
	return nil
}