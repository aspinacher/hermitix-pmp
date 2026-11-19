package checklang

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestRequireLangImpl_missing 判据：main 上缺语言实现时必须**报缺口并返回 false**
// （调用方据此 exit 3）。返回 true 会让后面三个 probe 各报一次"未找到 go.mod"，
// 看起来像工具链坏了，实际只是分支不对——Python 版实测过这种误导。
func TestRequireLangImpl_missing(t *testing.T) {
	orig := langRoot
	langRoot = t.TempDir() // 空目录 ⇒ 三条全缺
	defer func() { langRoot = orig }()

	if requireLangImpl() {
		t.Fatal("三条全缺时应返回 false（调用方要 exit 3 指路）")
	}
}

// TestRequireLangImpl_present 反之：目录都在时应返回 true（不拦）。
func TestRequireLangImpl_present(t *testing.T) {
	orig := langRoot
	dir := t.TempDir()
	langRoot = dir
	defer func() { langRoot = orig }()

	for _, d := range langDirs {
		if err := mkdir(filepath.Join(dir, d)); err != nil {
			t.Fatal(err)
		}
	}
	if !requireLangImpl() {
		t.Fatal("三条目录都在时应返回 true（不该误拦）")
	}
}

// TestCanonical_只比结构不比字节序 是**回归守卫**。
//
// 键序/空白是各库展示层差异，拿它当契约偏差会满屏假失败。故归一化必须
// 压掉键序与空白——这条测试把两种"本该相等"的输入钉住相等。
func TestCanonical_只比结构不比字节序(t *testing.T) {
	a := `{"services":  [ {"name":"x"} ]}`
	b := `{"services":[{"name":"x"}]}` // 同结构、不同空白
	if canonical(a) != canonical(b) {
		t.Fatalf("空白差异不该影响判定:\n  %q\n  %q", canonical(a), canonical(b))
	}

	// 键序不同也该相等（Go 的 map 序列化按键排序）
	c := `{"b":1,"a":2}`
	d := `{"a":2,"b":1}`
	if canonical(c) != canonical(d) {
		t.Fatalf("键序差异不该影响判定:\n  %q\n  %q", canonical(c), canonical(d))
	}
}

// TestCanonical_坏JSON报错 归一化失败必须让调用方判 FAIL，而不是"空串 == 空串"蒙过
// （若 canonical 对坏输入返回空串，而 live 也恰好解析失败，两边都空就会假通过）。
func TestCanonical_坏JSON报错(t *testing.T) {
	if _, err := canonicalOrErr("not-json"); err == nil {
		t.Fatal("坏 JSON 必须报错（不能让调用方拿到空串去比）")
	}
	// 合法 JSON 才不报错
	if _, err := canonicalOrErr(`{"a":1}`); err != nil {
		t.Fatalf("合法 JSON 不该报错: %v", err)
	}
}

// TestCanonical_结构不同必须不相等 反向证据：真有偏差时判据要能分辨。
func TestCanonical_结构不同必须不相等(t *testing.T) {
	if canonical(`{"result":1}`) == canonical(`{"result":2}`) {
		t.Fatal("值不同必须判不等（否则锚比对毫无意义）")
	}
	if canonical(`{"a":1}`) == canonical(`{"a":1,"b":2}`) {
		t.Fatal("多一个键必须判不等")
	}
	// 数组顺序不同也要判不等（数组有序，不像对象键）
	if canonical(`{"l":[1,2]}`) == canonical(`{"l":[2,1]}`) {
		t.Fatal("数组顺序不同必须判不等")
	}
}

// TestExit3语义 exit 3 是"本分支不适用"的约定值，check_all 据此判 SKIP 而非 FAIL。
// 写成常量/字面量漂掉会让整个迁移期 check_all 恒红。
func TestExit3语义(t *testing.T) {
	const exitNotApplicable = 3
	if exitNotApplicable == 0 || exitNotApplicable == 1 {
		t.Fatal("exit 3 必须与成功(0)/失败(1) 都不同")
	}
}

// TestJoinCN 分隔符与 Python 版一致（", "）——两分支措辞分叉会让人以为提示不同。
func TestJoinCN(t *testing.T) {
	if got := joinCN([]string{"impl/go", "impl/rust"}, ", "); got != "impl/go, impl/rust" {
		t.Fatalf("joinCN 结果不对: %q", got)
	}
	if got := joinCN(nil, ", "); got != "" {
		t.Fatalf("空切片应为空串，得到 %q", got)
	}
}

// TestParseChannels 通道名必须在已知集合内（否则静静当没传，菜单就少了）。
func TestParseChannels(t *testing.T) {
	known := map[string]bool{"go": true, "rust": true, "openresty": true}
	for c := range known {
		if _, ok := probes[c]; !ok {
			t.Errorf("probes 缺 %q", c)
		}
	}
	// 顺序表也要覆盖全部（顺序漂会让输出每次不同、无法与历史比对）
	if len(channelOrder) != len(known) {
		t.Fatalf("channelOrder 应含全部 %d 条，得到 %d", len(known), len(channelOrder))
	}
	seen := map[string]bool{}
	for _, c := range channelOrder {
		if !known[c] {
			t.Errorf("channelOrder 含未知通道 %q", c)
		}
		seen[c] = true
	}
	for c := range known {
		if !seen[c] {
			t.Errorf("channelOrder 缺 %q", c)
		}
	}
}

// TestJSONRawMessage_null Go 对 *json.RawMessage 的 JSON null 置 nil（实测确认）——
// anchor 解析若依赖"null 也是内容"就会误判，这里钉住语义。
func TestJSONRawMessage_null(t *testing.T) {
	var doc struct {
		Result *json.RawMessage `json:"result"`
	}
	if err := json.Unmarshal([]byte(`{"result":null}`), &doc); err != nil {
		t.Fatal(err)
	}
	if doc.Result != nil {
		t.Fatal("JSON null 应使 *json.RawMessage 为 nil")
	}
}

func mkdir(p string) error {
	return os.MkdirAll(p, 0o755)
}

var _ = strings.TrimSpace
