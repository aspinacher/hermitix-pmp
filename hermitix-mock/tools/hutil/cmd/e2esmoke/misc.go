package e2esmoke

import (
	"archive/zip"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"hermitix/hutil/internal/netlocal"
)

// get 本机 GET，返回响应（调用方负责 readAll 读体与关闭）。
func get(port int, path string) (*http.Response, error) {
	return netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, path), 5*time.Second)
}

// localGet 本机 GET 并直接取响应体文本（带头部可选）。
func localGet(port int, path string, timeout time.Duration, headers map[string]string) (string, error) {
	url := fmt.Sprintf("http://127.0.0.1:%d%s", port, path)
	req, err := http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		return "", err
	}
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := netlocal.Do(req, timeout)
	if err != nil {
		return "", err
	}
	return readAll(resp), nil
}

// writeTxZip 造一个交易组 zip 投到 scripts/proxyServer/<group>.zip。
//
// 结构与 Python 版一致：zip 根直接是交易目录（多包一层组名会被引擎当空组静默处理）。
func writeTxZip(scriptsDir, group, txName, path, extraYAML, groovy string) {
	groupDir := filepath.Join(scriptsDir, group, txName)
	if err := os.MkdirAll(groupDir, 0o755); err != nil {
		return
	}
	yaml := "method: GET\npath: " + path + "\n" +
		"upstream:\n  scheme: http\n  host: 127.0.0.1\n  port: " + itoa(upstream1) + "\n" +
		"record:\n  enabled: true\n"
	if extraYAML != "" {
		yaml += extraYAML + "\n"
	}
	yaml += "main: main.groovy\nentry: execute\n"
	_ = os.WriteFile(filepath.Join(groupDir, "transaction.yaml"), []byte(yaml), 0o644)
	_ = os.WriteFile(filepath.Join(groupDir, "main.groovy"), []byte(groovy+"\n"), 0o644)

	// 打包：zip 根直接是交易目录
	if err := os.MkdirAll(scriptsDir, 0o755); err != nil {
		return
	}
	zf, err := os.Create(filepath.Join(scriptsDir, group+".zip"))
	if err != nil {
		return
	}
	defer zf.Close()
	zw := zip.NewWriter(zf)
	defer zw.Close()
	_ = filepath.Walk(filepath.Join(scriptsDir, group), func(p string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		rel, rerr := filepath.Rel(filepath.Join(scriptsDir, group), p)
		if rerr != nil {
			return nil
		}
		w, werr := zw.Create(filepath.ToSlash(rel))
		if werr != nil {
			return nil
		}
		b, _ := os.ReadFile(p)
		_, _ = w.Write(b)
		return nil
	})
}

// waitRecordFile 轮询等记录文件出现（落盘有节拍，别赌同步）。
func waitRecordFile(dir string, timeout time.Duration) string {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if ents, err := os.ReadDir(dir); err == nil {
			for _, e := range ents {
				if !e.IsDir() && strings.HasPrefix(e.Name(), "records-") &&
					strings.HasSuffix(e.Name(), ".jsonl") {
					return filepath.Join(dir, e.Name())
				}
			}
		}
		time.Sleep(200 * time.Millisecond)
	}
	return ""
}

func lastLine(path string) string {
	t := readFileText(path)
	lines := strings.Split(strings.TrimSpace(t), "\n")
	if len(lines) == 0 {
		return ""
	}
	return lines[len(lines)-1]
}

func readFileText(path string) string {
	b, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	return string(b)
}

// contains 判据是**子串包含**（不是相等）。
//
// 这与 Python 侧的 `want in bodies` / `want in line` 同口径：记录是 JSON 行，
// Base64 只是其中一个字段的值，两侧常有引号或别的键——相等永远不成立。
// 第一版写成相等，靠该字段恰好是整行蒙混过关；用真实记录一打就漏。
func contains(list []string, want string) bool {
	for _, s := range list {
		if strings.Contains(s, want) {
			return true
		}
	}
	return false
}

func itoa(n int) string { return strconv.Itoa(n) }

var _ = io.Discard
