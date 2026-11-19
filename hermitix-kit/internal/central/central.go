// Package central Maven 中央仓库版本查询(hx deps)。
// 蓝本 hermitix-seed tools/cmd/hx-deps:search.maven.org 的 gav 检索,
// 版本号按「发布时间序」保持仓库返回顺序(字典序会把 10.0.0 排到 9.0.0 前面,不能排)。
// 在蓝本之上加重试:网络抖动/偶发 5xx 是查询失败的主因,重试 3 次再认输。
package central

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"time"
)

// SearchAPI 中央仓库检索端点。
const SearchAPI = "https://search.maven.org/solrsearch/select"

// ParseGav 解析 "groupId:artifactId";格式不对时报错(不猜)。
func ParseGav(s string) (group, artifact string, err error) {
	parts := strings.Split(s, ":")
	if len(parts) != 2 || parts[0] == "" || parts[1] == "" {
		return "", "", fmt.Errorf("坐标 %q 必须是 <groupId>:<artifactId> 两段", s)
	}
	return parts[0], parts[1], nil
}

// SearchURL 拼 gav 检索 URL(rows = 返回条数)。
func SearchURL(group, artifact string, rows int) string {
	q := fmt.Sprintf("g:%q AND a:%q", group, artifact)
	return fmt.Sprintf("%s?q=%s&core=gav&rows=%d&wt=json", SearchAPI, url.QueryEscape(q), rows)
}

// CentralDir 拼该依赖在中央仓库的目录 URL,方便人直接浏览全部文件。
func CentralDir(group, artifact string) string {
	return "https://repo1.maven.org/maven2/" +
		strings.ReplaceAll(group, ".", "/") + "/" + artifact + "/"
}

// Reverse 倒序副本(仓库返回旧→新,展示要新→旧);不改入参。
func Reverse(in []string) []string {
	out := make([]string, len(in))
	for i, v := range in {
		out[len(in)-1-i] = v
	}
	return out
}

// Client 查询客户端。零值不可用,用 NewClient;测试可注入 fetch 与 Sleep。
type Client struct {
	Timeout time.Duration // 单次请求超时,缺省 15s
	Tries   int           // 总尝试次数,缺省 3
	// Sleep 第 n 次失败后的等待;缺省线性退避 n 秒。测试注入免真等。
	Sleep func(attempt int)

	fetch func(u string) (status int, body []byte, err error)
}

// NewClient 构造默认客户端。
func NewClient() *Client {
	return &Client{Timeout: 15 * time.Second, Tries: 3, fetch: httpFetch}
}

// SetFetch 注入取数函数(测试用):返回 HTTP 状态码、响应体与传输错误。
func (c *Client) SetFetch(f func(u string) (int, []byte, error)) {
	c.fetch = f
}

// LatestVersions 查某坐标的最新若干版本(仓库时间序升序)。
// 全部重试失败 → 错误;调用方决定是否继续查下一个坐标。
func (c *Client) LatestVersions(group, artifact string, rows int) ([]string, error) {
	if c.Tries <= 0 {
		c.Tries = 3
	}
	u := SearchURL(group, artifact, rows)
	var lastErr error
	for attempt := 1; attempt <= c.Tries; attempt++ {
		status, body, err := c.fetch(u)
		switch {
		case err != nil:
			lastErr = fmt.Errorf("请求失败:%w", err)
		case status != 200:
			lastErr = fmt.Errorf("HTTP %d", status)
		default:
			vers, perr := parseVersions(body)
			if perr != nil {
				return nil, perr // 响应格式坏了重试也没用,直接报
			}
			return vers, nil
		}
		if attempt < c.Tries && c.Sleep != nil {
			c.Sleep(attempt)
		}
	}
	return nil, fmt.Errorf("重试 %d 次仍失败:%w", c.Tries, lastErr)
}

// parseVersions 从 gav 检索响应提取版本列表(纯函数,便于单测)。
func parseVersions(body []byte) ([]string, error) {
	var payload struct {
		Response struct {
			Docs []struct {
				V string `json:"v"`
			} `json:"docs"`
		} `json:"response"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return nil, fmt.Errorf("解析中央仓库响应失败:%w", err)
	}
	var out []string
	for _, d := range payload.Response.Docs {
		if strings.TrimSpace(d.V) != "" {
			out = append(out, d.V)
		}
	}
	// 响应本身已按发布时间升序(旧→新);只去意外乱序,且只升序排——倒过来只会更错。
	if !sort.StringsAreSorted(out) {
		sort.Strings(out)
	}
	return out, nil
}

// httpFetch 真实取数:单次 GET,带超时,非 2xx 由调用方按状态码重试。
func httpFetch(u string) (int, []byte, error) {
	client := &http.Client{Timeout: 15 * time.Second}
	resp, err := client.Get(u)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return resp.StatusCode, nil, err
	}
	return resp.StatusCode, body, nil
}
