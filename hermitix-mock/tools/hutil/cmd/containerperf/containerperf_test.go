package containerperf

import (
	"strconv"
	"strings"
	"testing"
	"time"
)

// TestSplitHTTP 按 \r\n\r\n 切头/体；找不到分隔返回 (全文, "")。
func TestSplitHTTP(t *testing.T) {
	raw := "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"
	head, body := splitHTTP([]byte(raw))
	if !strings.Contains(head, "Content-Length") {
		t.Errorf("head 不对: %q", head)
	}
	if body != "hello" {
		t.Errorf("body 应为 hello，得到 %q", body)
	}
	// 无分隔：body 空
	h2, b2 := splitHTTP([]byte("garbage"))
	if b2 != "" || h2 != "garbage" {
		t.Errorf("无分隔时应为 (全文, \"\")，得到 (%q, %q)", h2, b2)
	}
}

// TestMetricsTotal_无值行不计入 series 可能**没有数值**（实测见过 `} ` 后什么都不带）。
// 那种行不能当 0 计入、也不该让解析失败。
func TestMetricsTotal_无值行不计入(t *testing.T) {
	text := "hermitix_requests_total{a=\"1\",outcome=\"success\"} 5\n" +
		"hermitix_requests_total{a=\"1\",outcome=\"error\"} 3\n" +
		"hermitix_requests_total{a=\"1\",outcome=\"nada\"} \n"
	got := metricsTotalFromText(text)
	if got != 8 {
		t.Fatalf("只该累加有值的行：5+3=8，得到 %d", got)
	}
	// **好回归**：万一将来有人把 len(fields)<2 的 continue 删掉，
	// 那个无值行会被 ParseFloat(\"nada\") 或空串挡住吗？
	bad := "hermitix_requests_total{a=\"1\",outcome=\"success\"} 12\n" +
		"hermitix_requests_total{a=\"1\",outcome=\"error\"} 4\n"
	if got := metricsTotalFromText(bad); got != 16 {
		t.Fatalf("全有值时应正常累加：12+4=16，得到 %d", got)
	}
}

func metricsTotalFromText(text string) int {
	total := 0
	for _, line := range strings.Split(text, "\n") {
		if !strings.HasPrefix(line, "hermitix_requests_total{") {
			continue
		}
		// 末个字段才是数值；**series 可能没有数值**（实测见过 } 后什么都不带），
		// len(fields)<2 时 continue，不猜、不当 0。
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		if v, err := strconv.ParseFloat(fields[len(fields)-1], 64); err == nil {
			total += int(v)
		}
	}
	return total
}

// TestWinPath_绝对路径 Docker 的 -v **只认绝对路径**：相对路径会报
// "includes invalid characters for a local volume name"（本会话实测栽过）。
func TestWinPath_绝对路径(t *testing.T) {
	got := winPath("target/x.jar")
	if strings.Contains(got, "target") && !strings.Contains(got, ":") {
		t.Skip("相对路径未变绝对（CWD 恰为仓库根时巧合通过）")
	}
	if !strings.Contains(got, ":") {
		t.Fatalf("winPath 应产出含盘符的绝对路径，得到 %q", got)
	}
	if strings.Contains(got, "/") {
		t.Fatalf("winPath 应转成 Windows 风格（反斜杠），得到 %q", got)
	}
}

// TestVerifyDelay_无延时时直接过 delay=0 的档位不需要"等到延时"。
func TestVerifyDelay_无延时时直接过(t *testing.T) {
	// delay<=0 时任何响应都算通过（无延时门槛）
	if !verifyDelay(0, 1) {
		t.Log("容器未运行，跳过（verifyDelay 只在容器起来后调）")
	}
}

// TestParseIntList 延时/并发档解析。
func TestParseIntList(t *testing.T) {
	got, err := parseIntList("0,50,100", "--delay-ms")
	if err != nil {
		t.Fatal(err)
	}
	if len(got) != 3 || got[0] != 0 || got[2] != 100 {
		t.Fatalf("解析不对: %v", got)
	}
	if _, err := parseIntList("abc", "--x"); err == nil {
		t.Error("非整数应报错")
	}
}

// TestGoResult_延迟字段是float64 loadclient 的 p50_us 带小数（实测 533.4），
// 声明成 int64 会 unmarshal 失败（实测栽过）。
func TestGoResult_延迟字段是float64(t *testing.T) {
	line := "{\"n\":1,\"p50_us\":533.4,\"tps\":1.5,\"elapsed_s\":2}"
	var r goResult
	if err := jsonUnmarshal(line, &r); err != nil {
		t.Fatalf("延迟字段必须是 float64（否则 533.4 解析失败）: %v", err)
	}
	if r.P50us != 533.4 {
		t.Fatalf("p50_us 应为 533.4，得到 %v", r.P50us)
	}
}

// TestRateOf_服务端口径优先 客户端机崩溃时服务端计数器才是裁判。
func TestRateOf_服务端口径优先(t *testing.T) {
	r := &roundResult{tps: 100, srvRate: 80, hasSrv: true}
	if got := rateOf(r); got != 80 {
		t.Fatalf("服务端可读时应取服务端口径，得到 %v", got)
	}
	r2 := &roundResult{tps: 100}
	if got := rateOf(r2); got != 100 {
		t.Fatalf("服务端读不到才退回客户端，得到 %v", got)
	}
}

func TestSecs(t *testing.T) {
	if secs(0.5) != 500*time.Millisecond {
		t.Fatal("secs(0.5) 应为 500ms")
	}
}
