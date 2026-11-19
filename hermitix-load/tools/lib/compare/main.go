// compare —— 跨语言实现指标比对（docs/13 §2.4，Go 版替代 compare.py）。
//
// 用法:
//
//	go run ./tools/lib/compare out/go/result.json out/java/result.json
//	go run ./tools/lib/compare a.json b.json --json    // 机器可读输出
//	go run ./tools/lib/compare a.json b.json --strict  // 任一硬指标 FAIL 即非零退出
//
// 阈值见 docs/13 §2.2。误差百分比对两个方向都算（|a-b| / max）。
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"math"
	"os"
	"sort"
)

// hardMetrics 是硬指标与宽松度（切片保序:输出顺序必须稳定,map 不保序）。
// FAIL 即阻断;宽松度见 docs/13 §2.2。
var hardMetrics = []struct {
	Name string
	Tol  float64
}{
	{"iterations", 0.01}, // 1%
	{"tps", 0.02},        // 2%
	{"tx_count", 0.00},   // 必须完全相等
	{"p50_ms", 0.05},     // 5%
	{"p95_ms", 0.08},     // 8%
	{"p99_ms", 0.15},     // 15%
	{"error_count", 0.00}, // 必须完全相等
	{"init_failed", 0.00}, // 必须完全相等
}

type row struct {
	Metric  string  `json:"metric"`
	A       any     `json:"a"` // nil = 缺字段
	B       any     `json:"b"`
	Status  string  `json:"status"` // PASS / FAIL / N/A
	DiffPct float64 `json:"diff_pct"` // N/A 时无意义
	HasDiff bool    `json:"-"`
}

func main() {
	aPath := flag.String("a", "", "基线(如 Go 版) result.json")
	bPath := flag.String("b", "", "对照 result.json")
	asJSON := flag.Bool("json", false, "机器可读输出")
	strict := flag.Bool("strict", false, "任一硬指标 FAIL 即非零退出")

	// Go 的 flag 包在遇到第一个位置参数后就停止解析,
	// 而 python 版允许 `compare a.json b.json --strict` 这种尾置开关——
	// 预扫描把 --json/--strict 从参数流里摘出来,兼容两种写法。
	var rest []string
	for _, arg := range os.Args[1:] {
		switch arg {
		case "--json", "-json":
			*asJSON = true
		case "--strict", "-strict":
			*strict = true
		default:
			rest = append(rest, arg)
		}
	}
	flag.CommandLine.Parse(rest)

	// 位置参数兼容旧用法:compare a.json b.json [--json --strict]。
	pos := flag.Args()
	if len(pos) >= 2 {
		if *aPath == "" {
			*aPath = pos[0]
		}
		if *bPath == "" {
			*bPath = pos[1]
		}
	}
	if *aPath == "" || *bPath == "" {
		fmt.Println("用法: compare <a.json> <b.json> [--json] [--strict]")
		os.Exit(2)
	}

	a, err := load(*aPath)
	if err != nil {
		fmt.Printf("!!! 读 %s 失败: %v\n", *aPath, err)
		os.Exit(2)
	}
	b, err := load(*bPath)
	if err != nil {
		fmt.Printf("!!! 读 %s 失败: %v\n", *bPath, err)
		os.Exit(2)
	}

	rows := compareRows(a, b)

	if *asJSON {
		out, _ := json.MarshalIndent(rows, "", "  ")
		fmt.Println(string(out))
	} else {
		fmt.Printf("%-16s%14s%14s%10s  判定\n", "指标", "A", "B", "差异%")
		fmt.Println(repeatStr("-", 64))
		for _, r := range rows {
			fmt.Printf("%-16s%14s%14s%10s  %s\n",
				r.Metric, fmtAny(r.A), fmtAny(r.B), fmtDiff(r), r.Status)
		}
		fmt.Println(repeatStr("-", 64))
	}

	pass, fails, nas := 0, 0, 0
	for _, r := range rows {
		switch r.Status {
		case "FAIL":
			fails++
		case "N/A":
			nas++
		default:
			pass++
		}
	}
	fmt.Printf("\n合计: PASS %d / FAIL %d / N/A %d\n", pass, fails, nas)
	if nas > 0 {
		fmt.Println("提示: N/A 表示某侧 result.json 缺该字段，检查输出结构。")
	}
	if *strict && fails > 0 {
		os.Exit(1)
	}
}

func load(path string) (map[string]any, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var m map[string]any
	if err := json.Unmarshal(data, &m); err != nil {
		return nil, err
	}
	return m, nil
}

// dig 沿键链下钻;任何一层不是对象或缺键返回 nil。
func dig(d map[string]any, keys ...string) any {
	cur := any(d)
	for _, k := range keys {
		m, ok := cur.(map[string]any)
		if !ok {
			return nil
		}
		cur, ok = m[k]
		if !ok {
			return nil
		}
	}
	return cur
}

// pctOf 从样本列表算分位数（最近秩法,与 Go 侧 PercentileOf 一致）。
// 不直接读 p50/p95/p99 字段:hermitix-load 的 LatencyStat 只输出原始 samples,
// 分位数由比对工具统一算,两个语言实现才用同一口径
// ——否则某侧若直接上报分位数,PercentileOf 的实现差异会混进"实现差异"里。
func pctOf(samples any, p float64) any {
	arr, ok := samples.([]any)
	if !ok || len(arr) == 0 {
		return nil
	}
	vals := make([]float64, 0, len(arr))
	for _, v := range arr {
		if f, ok := toFloat(v); ok {
			vals = append(vals, f)
		}
	}
	sort.Float64s(vals)
	idx := int(p*float64(len(vals))) - 1
	if p >= 1 {
		idx = len(vals) - 1
	}
	if idx < 0 {
		idx = 0
	}
	if idx > len(vals)-1 {
		idx = len(vals) - 1
	}
	return vals[idx]
}

// extract 从 result.json 提取比对指标;找不到返回 nil(该行标记 N/A)。
// 刻意宽容:两个语言实现的 JSON 结构可能略有差异,能提出来的比报错更有用。
func extract(r map[string]any) map[string]any {
	out := map[string]any{}
	out["iterations"] = dig(r, "total", "iterations")
	out["tps"] = r["tps"]

	if tx, ok := dig(r, "total", "tx").(map[string]any); ok {
		// first_tx_count:第一个事务的 count(map 遍历序不定——
		// 与 python 版同limitation,单事务场景才是主要用法)。
		for _, v := range tx {
			if m, ok := v.(map[string]any); ok {
				if c, ok := m["count"]; ok {
					out["tx_count"] = c
				}
				break
			}
		}
	}

	netSamples := dig(r, "total", "netMs", "samples")
	out["p50_ms"] = pctOf(netSamples, 0.50)
	out["p95_ms"] = pctOf(netSamples, 0.95)
	out["p99_ms"] = pctOf(netSamples, 0.99)

	if errors, ok := dig(r, "total", "errors").(map[string]any); ok {
		sum := 0.0
		has := false
		for k, v := range errors {
			if k == "ok" {
				continue
			}
			if f, ok := toFloat(v); ok {
				sum += f
				has = true
			}
		}
		if has {
			out["error_count"] = sum
		}
		out["init_failed"] = errors["init_failed"]
	}
	return out
}

func compareRows(a, b map[string]any) []row {
	ma, mb := extract(a), extract(b)
	rows := make([]row, 0, len(hardMetrics))
	for _, hm := range hardMetrics {
		va, vb := ma[hm.Name], mb[hm.Name]
		r := row{Metric: hm.Name, A: va, B: vb}
		fa, aok := toFloat(va)
		fb, bok := toFloat(vb)
		if !aok || !bok {
			r.Status = "N/A"
		} else if fa == fb {
			r.Status = "PASS"
			r.DiffPct = 0
			r.HasDiff = true
		} else {
			denom := math.Max(math.Abs(fa), math.Abs(fb))
			if denom < 1e-9 {
				denom = 1e-9
			}
			diff := math.Abs(fa-fb) / denom
			r.DiffPct = math.Round(diff*10000) / 100 // 两位小数
			r.HasDiff = true
			if diff <= hm.Tol {
				r.Status = "PASS"
			} else {
				r.Status = "FAIL"
			}
		}
		rows = append(rows, r)
	}
	return rows
}

// toFloat 把 json 解出的数字统一成 float64(bool 不是数字)。
func toFloat(v any) (float64, bool) {
	f, ok := v.(float64)
	return f, ok
}

// fmtAny 输出对齐 python 版:缺字段 "-",整数不带小数点,浮点两位。
func fmtAny(v any) string {
	if v == nil {
		return "-"
	}
	f, ok := toFloat(v)
	if !ok {
		return fmt.Sprintf("%v", v)
	}
	if f == math.Trunc(f) && math.Abs(f) < 1e15 {
		return fmt.Sprintf("%d", int64(f))
	}
	return fmt.Sprintf("%.2f", f)
}

func fmtDiff(r row) string {
	if !r.HasDiff {
		return "-"
	}
	return fmt.Sprintf("%.2f", r.DiffPct)
}

func repeatStr(s string, n int) string {
	out := ""
	for i := 0; i < n; i++ {
		out += s
	}
	return out
}
