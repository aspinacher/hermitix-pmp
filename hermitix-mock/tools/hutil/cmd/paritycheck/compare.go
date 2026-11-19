package paritycheck

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
)

// canonical 把响应体归一化成可比较的串。
//
// ## 口径（这是本工具的核心）——三层，缺一不可
//
//  1. **先解析 JSON**：解析不了就**原样返回**（把"都是纯文本但不同"误判成
//     "都不可解析所以相同"是比假失败更糟的假通过）；
//  2. **键排序**：三端 JSON 库的键序不同（Go/Rust 排序、Java 随源）；
//  3. **整平转义与键序**（Go 的 encoding/json 默认 HTML 转义）。
//
// 项目记忆记着同源教训：早前判"逐字一致有盲区"，实测证伪——比较本身
// 就把编码差异抹掉了（注入 `<` 仍逐字过）。故这里只声称"解码后一致"。
//
// **数组顺序不可整平**：数组有序，语义不同（那是真分歧）。
func canonical(body string) string {
	var v any
	if err := json.Unmarshal([]byte(body), &v); err != nil {
		return body
	}
	b, err := json.Marshal(normalize(v))
	if err != nil {
		return body
	}
	return string(b)
}

func normalize(v any) any {
	switch x := v.(type) {
	case map[string]any:
		out := make(map[string]any, len(x))
		for k, e := range x {
			out[k] = normalize(e)
		}
		return out
	case []any:
		out := make([]any, len(x))
		for i, e := range x {
			out[i] = normalize(e)
		}
		return out
	default:
		return v
	}
}

// resultField 从响应文本里取 `result` 字段的紧凑序列化。
//
// 用于"从原始文本里取出 result"与客户端库解出的值比对——**这是两档口径的
// 桥**：nginx 拿到的是原始文本，Go/Rust 的库已解成值，不能直接放一个集合比
// （那是口径不一致，不是前端的错）。
func resultField(text string) string {
	var doc struct {
		Result json.RawMessage `json:"result"`
	}
	if err := json.Unmarshal([]byte(text), &doc); err != nil {
		return ""
	}
	b, err := json.Marshal(doc.Result)
	if err != nil {
		return ""
	}
	return string(b)
}

func sortedKeys(m map[string]any) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

// shape 一个用例：shape 名 / 方法 / 入参 JSON。
//
// **必须覆盖响应形状会分叉的几类**（字符串/数值/整数值的 double/整型/布尔/
// 数组/byte[]/void）——早版只测 string 与 double 两种，其余五种纯属摆设，
// 而那几种恰恰是分歧高发区（见 08 册 §9）。
type shape struct {
	name   string
	method string
	args   string
}

// shapes 七种 shape。
var shapes = []shape{
	{"string", "text", `\"hi\"`},
	{"double", "num", `1520.405`},
	{"wholeDouble", "wholeDouble", ``},
	{"int", "integer", `7`},
	{"boolean", "flag", `true`},
	{"array", "list", `\"a\", \"b\"`},
	{"base64", "echo", `\"aGk=\"`},
	{"void", "nothing", ``},
}

// fixtureSrc 夹具 Java 源码（把三侧要调的方法集中在一处）。
const fixtureSrc = `package parity;

public class Tools {
    public String text(String s) { return \"R:\" + s; }
    public double num(double d) { return d * 2; }
    public int integer(int i) { return i + 1; }
    public boolean flag(boolean b) { return !b; }
    public String[] list(String a, String b) { return new String[]{a, b}; }
    public byte[] echo(byte[] in) { return in; }
    public void nothing() { }
    /** 整数值的 double：1.0 该序列化成 \"1.0\" 还是 \"1\"？——这才真能抓出分叉。 */
    public double wholeDouble() { return 1.0; }
}
`

// buildFixtureJar 建共用 jar 到 extensions 目录，返回 jar 路径。
func buildFixtureJar(jdkHome string) (string, error) {
	src := filepath.Join(".tmp", "parity-src")
	if err := rmAll(src); err != nil {
		return "", err
	}
	if err := mkdirAll(filepath.Join(src, "parity")); err != nil {
		return "", err
	}
	srcFile := filepath.Join(src, "parity", "Tools.java")
	if err := writeFile(srcFile, fixtureSrc); err != nil {
		return "", err
	}

	extDir := filepath.Join("scripts", "httpServer", "extensions")
	if err := mkdirAll(extDir); err != nil {
		return "", err
	}
	jar := filepath.Join(extDir, "parity.jar")
	_ = os.Remove(jar)

	// -encoding UTF-8 **必须显式给**：javac 在 Windows 上默认按平台代码页
	// （GBK）读源文件，含中文的源文件会报「编码 GBK 的不可映射字符」
	// （Python 版实测踩过——夹具里有中文注释）。
	javac := filepath.Join(jdkHome, "bin", "javac.exe")
	if !fileExists(javac) {
		javac = filepath.Join(jdkHome, "bin", "javac")
	}
	if out, err := run(javac, "-encoding", "UTF-8", "-d", src, srcFile); err != nil {
		return "", fmt.Errorf("javac 失败: %s", tail(out, 400))
	}

	// **先建到同盘临时路径再搬**：JDK 的 jar 工具会在 %TEMP% 写临时文件再 move
	// 到目标；本机 %TEMP% 在 C:、目标在 D: ⇒ 跨盘 move 直接 NoSuchFileException
	// （日志只说 move 失败，看不出是盘符问题）。
	tmpJar := filepath.Join(".tmp", "parity.jar.tmp")
	_ = os.Remove(tmpJar)
	jarTool := filepath.Join(jdkHome, "bin", "jar.exe")
	if !fileExists(jarTool) {
		jarTool = filepath.Join(jdkHome, "bin", "jar")
	}
	if out, err := run(jarTool, "cf", tmpJar, "-C", src, "parity"); err != nil {
		return "", fmt.Errorf("jar 失败: %s", tail(out, 400))
	}
	if err := os.Rename(tmpJar, jar); err != nil {
		return "", fmt.Errorf("搬到 %s 失败: %v", jar, err)
	}
	return jar, nil
}
