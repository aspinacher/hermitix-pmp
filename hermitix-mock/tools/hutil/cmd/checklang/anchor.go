package checklang

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/netlocal"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

// checkAnchors 拿**活的** Java 服务化层 `/__api` 与两条 lang 分支的契约锚逐一比对。
//
// 为什么单独一条模式：锚是冻结样本，只能证明"分支自己的测试没被自造夹具带偏"；
// 它证明不了"样本仍然描述真服务"。这个模式补上后一半。
//
// 做法：起真挡板（照 e2e_extensions 的姿势），拉 `/__api`，与 impl/go、impl/rust 的
// 样本比对。**不一致即失败**，并说明怎么更新。
func checkAnchors() bool {
	fmt.Println("\n=== 契约锚与真服务化层比对 ===")

	jar := fatJarPath()
	if !fileExists(jar) {
		fmt.Println("  [跳过] 找不到 fat jar（先 hutil build clean 再 build package）")
		return true // 跳过不算失败；但原因要说清
	}

	// 建夹具 jar：直接 exec 本二进制的 e2e-ext --build-jar-only（子进程而非 import）
	fixture := buildFixtureForAnchor()
	if fixture == "" {
		fmt.Println("  ✗ 建夹具 jar 失败（详见 .tmp/anchor-fixture.log）")
		return false
	}
	defer os.Remove(fixture)

	log, err := os.Create(filepath.Join(paths.TmpDir, "lang-check", "anchor-stub.log"))
	if err != nil {
		fmt.Println("  ✗ 建日志失败:", err)
		return false
	}
	defer log.Close()
	_ = os.MkdirAll(filepath.Join(paths.TmpDir, "lang-check"), 0o755)

	cmd := exec.Command(javaBin(),
		"-Dhermitix.httpServer.port=11000",
		"-jar", jar, "--mode=httpServer")
	cmd.Dir = paths.Root
	cmd.Stdout = log
	cmd.Stderr = log
	cmd.Env = append(os.Environ(), "HERMITIX_EXT_ENABLED=true")
	if err := cmd.Start(); err != nil {
		fmt.Println("  ✗ 启动挡板失败:", err)
		return false
	}
	defer proc.Stop(cmd, 10*time.Second, "anchor-stub")

	if !waitPortLocal(11000, 40*time.Second) {
		fmt.Println("  ✗ 挡板端口未监听")
		return false
	}

	live, err := waitForAPI(11000, "mybank.Tools", 60*time.Second)
	if err != nil {
		fmt.Println("  ✗", err)
		return false
	}
	fmt.Println("  真服务 /__api 就绪")

	liveCanon := canonical(live)
	ok := true
	for _, a := range anchors {
		if !fileExists(a.path) {
			fmt.Printf("  ✗ %s: 取不到 %s\n", a.channel, a.rel)
			ok = false
			continue
		}
		raw, err := os.ReadFile(a.path)
		if err != nil {
			fmt.Printf("  ✗ %s: 读不了（%v）\n", a.channel, err)
			ok = false
			continue
		}
		anchorCanon, err := canonicalOrErr(string(raw))
		if err != nil {
			fmt.Printf("  ✗ %s: 样本不是合法 JSON（%v）\n", a.channel, err)
			ok = false
			continue
		}
		if anchorCanon == liveCanon {
			fmt.Printf("  ✓ %s 锚与真服务一致\n", a.channel)
			continue
		}
		fmt.Printf("  ✗ %s 锚与真服务**不一致**——分支的假设已过期\n", a.channel)
		fmt.Printf("      真服务: %s\n", truncate(liveCanon, 160))
		fmt.Printf("      锚    : %s\n", truncate(anchorCanon, 160))
		fmt.Printf("      更新: 跑 hutil e2e-ext，从服务日志里抄 discovery json 覆盖 %s 的 %s\n",
			a.channel, a.rel)
		ok = false
	}
	return ok
}

// anchor 一份契约锚样本。
type anchor struct {
	channel string // impl/go / impl/rust
	rel     string // 样本在语言实现里的相对路径
	path    string // 绝对路径
}

var anchors = []anchor{
	{"impl/go", "internal/api/testdata/api-real.json",
		filepath.Join(langRoot, "go", "internal", "api", "testdata", "api-real.json")},
	{"impl/rust", "tests/fixtures/api-real.json",
		filepath.Join(langRoot, "rust", "tests", "fixtures", "api-real.json")},
}

// canonical 归一化 JSON：键排序、无空白——**只比结构，不比字节序**。
//
// 这一点很重要：键序/空白是各库的展示层差异，拿它当契约偏差会满屏假失败
// （Python 的 e2e_lang_stub 早年被"逐字一致"误导过，见《08》§9）。
func canonical(jsonText string) string {
	c, err := canonicalOrErr(jsonText)
	if err != nil {
		return ""
	}
	return c
}

func canonicalOrErr(jsonText string) (string, error) {
	var v any
	if err := json.Unmarshal([]byte(jsonText), &v); err != nil {
		return "", err
	}
	b, err := json.Marshal(v) // Go 的 map 序列化已按键排序
	if err != nil {
		return "", err
	}
	// 进一步压掉空白，与 Python 的 separators=(",",":") 同口径
	var buf bytes.Buffer
	if err := json.Compact(&buf, b); err != nil {
		return "", err
	}
	return buf.String(), nil
}

// waitForAPI 轮询等 `/__api` 含 marker（扩展真装载了，不只是端口通）。
func waitForAPI(port int, marker string, timeout time.Duration) (string, error) {
	deadline := time.Now().Add(timeout)
	var last string
	for time.Now().Before(deadline) {
		st, body := httpGet(port, "/__api", 4*time.Second)
		if st == 200 && strings.Contains(body, marker) {
			return body, nil
		}
		last = body
		time.Sleep(500 * time.Millisecond)
	}
	return "", fmt.Errorf("%ds 内没拿到含 %s 的 /__api（末次: %s）",
		int(timeout.Seconds()), marker, truncate(last, 120))
}

func httpGet(port int, p string, timeout time.Duration) (int, string) {
	resp, err := netlocal.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, p), timeout)
	if err != nil {
		return 0, err.Error()
	}
	defer resp.Body.Close()
	b := new(bytes.Buffer)
	_, _ = b.ReadFrom(resp.Body)
	return resp.StatusCode, b.String()
}

// buildFixtureForAnchor 调本二进制的 `e2e-ext --build-jar-only` 建夹具。
//
// **用子进程而不是 import**：被 import 时 JDK `jar` 工具的临时文件/move 行为
// 与 `__main__` 下不一致（Python 版实测 %TEMP% → D: 跨盘 move 失败）。
// 子进程隔离让夹具构建与"我在跑 check-lang"这件事互不影响。
func buildFixtureForAnchor() string {
	self, err := os.Executable()
	if err != nil {
		return ""
	}
	log, _ := os.Create(filepath.Join(paths.TmpDir, "anchor-fixture.log"))
	defer log.Close()
	out, err := exec.Command(self, "e2e-ext", "--build-jar-only").CombinedOutput()
	if log != nil {
		_, _ = log.Write(out)
	}
	if err != nil {
		return ""
	}
	// stdout 末行是 jar 路径
	lines := strings.Split(strings.TrimSpace(string(out)), "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		s := strings.TrimSpace(lines[i])
		if fileExists(s) {
			return s
		}
	}
	return ""
}

func waitPortLocal(port int, timeout time.Duration) bool {
	return waitDial(port, timeout)
}

func javaBin() string { return jdk.JavaBin() }

func fatJarPath() string { return paths.FatJarPath() }

func truncate(s string, n int) string {
	s = strings.ReplaceAll(s, "\n", " ")
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}

// waitDial 等端口可连（与 e2e_smoke 的 dial 口径一致：0.5s 单次、200ms 轮询）。
func waitDial(port int, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port),
			500*time.Millisecond)
		if err == nil {
			_ = conn.Close()
			return true
		}
		time.Sleep(200 * time.Millisecond)
	}
	return false
}

// procKill 强制杀掉进程树（构建超时时用；与 proc.Stop 的强杀分支同一意图）。
func procKill(cmd *exec.Cmd) error {
	if cmd == nil || cmd.Process == nil {
		return nil
	}
	return cmd.Process.Kill()
}
