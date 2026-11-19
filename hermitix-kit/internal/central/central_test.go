package central

import (
	"errors"
	"fmt"
	"strings"
	"testing"
)

func TestParseGav(t *testing.T) {
	g, a, err := ParseGav("org.apache.groovy:groovy")
	if err != nil || g != "org.apache.groovy" || a != "groovy" {
		t.Fatalf("解析不符:g=%q a=%q err=%v", g, a, err)
	}
	for _, bad := range []string{"", "nocolon", "a:b:c", ":b", "a:"} {
		if _, _, err := ParseGav(bad); err == nil {
			t.Fatalf("坐标 %q 应当报错", bad)
		}
	}
}

func TestSearchURLAndCentralDir(t *testing.T) {
	u := SearchURL("org.apache.groovy", "groovy", 6)
	if !strings.Contains(u, "core=gav") || !strings.Contains(u, "rows=6") ||
		!strings.Contains(u, "g%3A%22org.apache.groovy%22") {
		t.Fatalf("URL 不符:%s", u)
	}
	d := CentralDir("com.zaxxer", "HikariCP")
	if d != "https://repo1.maven.org/maven2/com/zaxxer/HikariCP/" {
		t.Fatalf("目录 URL 不符:%s", d)
	}
}

func TestReverse(t *testing.T) {
	in := []string{"1.0", "1.1", "2.0"}
	out := Reverse(in)
	if len(out) != 3 || out[0] != "2.0" || out[2] != "1.0" {
		t.Fatalf("倒序不符:%v", out)
	}
	if in[0] != "1.0" {
		t.Fatal("入参不得被修改")
	}
}

func goodBody() []byte {
	// 仓库按发布时间升序返回(旧→新);空版本应被剔除,重复版本保留
	return []byte(fmt.Sprintf(
		`{"response":{"docs":[{"v":"4.0.33"},{"v":"5.0.5"},{"v":"5.0.6"},{"v":""},{"v":"5.0.6"}]}}`))
}

func TestLatestVersionsRetry(t *testing.T) {
	c := NewClient()
	c.Sleep = func(int) {} // 测试不真等
	calls := 0
	c.SetFetch(func(u string) (int, []byte, error) {
		calls++
		if calls < 3 {
			return 0, nil, errors.New("连接被重置")
		}
		return 200, goodBody(), nil
	})
	vers, err := c.LatestVersions("g", "a", 6)
	if err != nil {
		t.Fatalf("重试后应成功:%v", err)
	}
	if calls != 3 {
		t.Fatalf("应当恰好尝试 3 次,实际 %d", calls)
	}
	// 空版本剔除;已按时间升序的输入保持原序(重复版本保留)
	if len(vers) != 4 || vers[0] != "4.0.33" || vers[3] != "5.0.6" {
		t.Fatalf("版本列表不符:%v", vers)
	}
}

func TestLatestVersionsHTTPRetry(t *testing.T) {
	c := NewClient()
	c.Sleep = func(int) {}
	calls := 0
	c.SetFetch(func(u string) (int, []byte, error) {
		calls++
		if calls == 1 {
			return 503, nil, nil // 偶发 5xx 也应重试
		}
		return 200, goodBody(), nil
	})
	if _, err := c.LatestVersions("g", "a", 6); err != nil {
		t.Fatalf("5xx 重试后应成功:%v", err)
	}
}

func TestLatestVersionsAllFail(t *testing.T) {
	c := NewClient()
	c.Sleep = func(int) {}
	c.SetFetch(func(u string) (int, []byte, error) {
		return 500, nil, nil
	})
	_, err := c.LatestVersions("g", "a", 6)
	if err == nil || !strings.Contains(err.Error(), "重试 3 次仍失败") {
		t.Fatalf("全部失败应当报重试错误:%v", err)
	}
}

func TestParseVersionsBadJSON(t *testing.T) {
	if _, err := parseVersions([]byte("not json")); err == nil {
		t.Fatal("坏 JSON 应当报错")
	}
}
