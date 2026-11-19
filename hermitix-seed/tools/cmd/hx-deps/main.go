// hx-deps 查询 Maven 中央仓库中若干关键依赖的最新版本。
//
// 替代原 Python 版 tools/check_deps.py。用于 M0 选型与后续升级时参考。
//
// 刻意只列「我们真正用到的」依赖，不是把整个生态刷一遍——刷一堆用不上的
// 版本号只会淹没真正要决策的那几个。
//
// 用法：
//
//	hx-deps
package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"time"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

const searchAPI = "https://search.maven.org/solrsearch/select"

// dep 一个待查依赖。note 说明它在项目里干什么，让输出自带上下文。
type dep struct {
	group    string
	artifact string
	note     string
}

// deps 与 pom.xml 的当前依赖对齐（见 docs/10）。Spring 两条保留作「备查」——
// 项目最终没用 Spring，但那次选型的对比结论记在文档里，查一下便于复核。
var deps = []dep{
	{"org.apache.groovy", "groovy", "脚本运行时"},
	{"org.openjfx", "javafx-controls", "桌面 GUI"},
	{"org.apache.poi", "poi-ooxml", "Excel(流式)"},
	{"org.apache.pdfbox", "pdfbox", "PDF"},
	{"info.picocli", "picocli", "CLI"},
	{"org.yaml", "snakeyaml", "配置/字典 YAML"},
	{"com.zaxxer", "HikariCP", "连接池"},
	{"com.google.zxing", "core", "二维码/条码"},
	{"com.google.zxing", "javase", "二维码图片读写"},
	{"com.ibm.icu", "icu4j", "排序/规则数据"},
	{"org.junit.jupiter", "junit-jupiter", "测试"},
	{"com.h2database", "h2", "测试用内存库"},
}

func main() {
	buildutil.ForceUtf8()

	fmt.Printf("%-52s %s\n", "依赖", "最新版本（前 6 个）")
	fmt.Println(strings.Repeat("-", 100))

	for _, d := range deps {
		vers := latestVersions(d.group, d.artifact, 6)
		fmt.Printf("%s:%s  [%s]\n", d.group, d.artifact, d.note)
		if len(vers) == 0 {
			fmt.Println("    [查询失败]")
			continue
		}
		// docs 已是旧→新，末位即最新；为便于扫读把新的放前面
		fmt.Println("    版本(新→旧): " + strings.Join(reversed(vers), ", "))
		fmt.Println("    仓库: " + centralDir(d.group, d.artifact))
	}
}

// reversed 返回倒序副本，不改入参。
func reversed(in []string) []string {
	out := make([]string, len(in))
	for i, v := range in {
		out[len(in)-1-i] = v
	}
	return out
}

// latestVersions 取中央仓库里该依赖的若干最新版本。
//
// 仓库不可达时返回空列表，由调用方打印「查询失败」——不打印半个结果，
// 那会让人误以为后面的版本更旧。
func latestVersions(group, artifact string, rows int) []string {
	q := fmt.Sprintf(`g:"%s" AND a:"%s"`, group, artifact)
	endpoint := fmt.Sprintf("%s?q=%s&core=gav&rows=%d&wt=json",
		searchAPI, url.QueryEscape(q), rows)

	client := &http.Client{Timeout: 15 * time.Second}
	resp, err := client.Get(endpoint)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil
	}

	var payload struct {
		Response struct {
			Docs []struct {
				V string `json:"v"`
			} `json:"docs"`
		} `json:"response"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return nil
	}
	var out []string
	for _, d := range payload.Response.Docs {
		if strings.TrimSpace(d.V) != "" {
			out = append(out, d.V)
		}
	}
	// 版本号不能做字典序排序：那样 "10.0.0" < "9.0.0"，会把新版本排到旧版本后面。
	// search.maven.org 返回的 docs 本身已按发布时间升序（旧→新），直接保持即可。
	// 这里只去掉意外乱序，且只升序排——把结果倒过来只会更错。
	if !sort.StringsAreSorted(out) {
		sort.Strings(out)
	}
	return out
}

// centralDir 拼出该依赖在中央仓库的目录 URL，方便人直接去看有哪些文件。
func centralDir(group, artifact string) string {
	return "https://repo1.maven.org/maven2/" +
		strings.ReplaceAll(group, ".", "/") + "/" + artifact + "/"
}
