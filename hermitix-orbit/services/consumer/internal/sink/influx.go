package sink

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

// InfluxSink 写 InfluxDB 1.x（line protocol）。
//
// **幂等性来自协议本身**：同 measurement + tag + timestamp 的行，后写覆盖先写。
// 所以重放不会产生重复点，也不需要唯一键。
type InfluxSink struct {
	endpoint string // http://influxdb:8086/write
	database string
	client   *http.Client
}

// NewInfluxSink 从 `http://influxdb:8086,jmeter` 形式的配置创建目标。
//
// 第二段是库名，缺省 jmeter（与 Python 版一致）。
func NewInfluxSink(spec string) (*InfluxSink, error) {
	url, database := splitTwo(spec, "jmeter")
	url = strings.TrimRight(url, "/")
	if url == "" {
		return nil, fmt.Errorf("InfluxDB 目标地址为空")
	}
	return &InfluxSink{
		endpoint: url + "/write",
		database: database,
		client:   &http.Client{Timeout: 15 * time.Second},
	}, nil
}

// Name 实现 Sink。
func (s *InfluxSink) Name() string { return "influx:" + s.database }

// Write 实现 Sink。
func (s *InfluxSink) Write(ctx context.Context, rows []Sample) error {
	if len(rows) == 0 {
		return nil
	}
	var buf bytes.Buffer
	for _, row := range rows {
		line, ok := formatLine(row)
		if !ok {
			continue // 没时间戳的行 InfluxDB 无法定位，跳过（Python 版同此取舍）
		}
		buf.WriteString(line)
		buf.WriteByte('\n')
	}
	if buf.Len() == 0 {
		return nil
	}

	url := fmt.Sprintf("%s?db=%s&precision=ms", s.endpoint, s.database)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, &buf)
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "text/plain")

	resp, err := s.client.Do(req)
	if err != nil {
		return err
	}
	defer func() { _ = resp.Body.Close() }()

	body, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if resp.StatusCode != http.StatusNoContent {
		return fmt.Errorf("InfluxDB 写入 HTTP %d：%s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	return nil
}

// Close 实现 Sink（HTTP 无状态，无需释放）。
func (s *InfluxSink) Close() error { return nil }

// formatLine 把一条样本转成 line protocol。
//
// 转义是硬要求：tag 值里的空格与逗号必须转义，否则 InfluxDB 会把它拆成多个
// tag 或直接拒收。字段值若是字符串也要转义空格/逗号/等号（本例字段全是数字
// 或布尔，仍按协议写全）。
func formatLine(row Sample) (string, bool) {
	ts := intPtr(row.Ts)
	if ts <= 0 {
		return "", false
	}
	label := escapeTag(strPtr(row.Label))
	if label == "" {
		label = "unknown"
	}
	success := "false"
	if row.Success != nil && *row.Success {
		success = "true"
	}
	return fmt.Sprintf("perf_sample,label=%s elapsed=%di,latency=%di,success=%s,execution_id=%di %d",
		label, intPtr(row.Elapsed), intPtr(row.Latency), success, intPtr(row.ExecutionID), ts), true
}

// ---------- 小工具 ----------

// splitTwo 把 `a,b` 拆成两段，第二段缺省用 fallback。
func splitTwo(spec, fallback string) (string, string) {
	parts := strings.SplitN(spec, ",", 2)
	first := strings.TrimSpace(parts[0])
	second := fallback
	if len(parts) > 1 && strings.TrimSpace(parts[1]) != "" {
		second = strings.TrimSpace(parts[1])
	}
	return first, second
}

func intPtr(p *int64) int64 {
	if p == nil {
		return 0
	}
	return *p
}

func strPtr(p *string) string {
	if p == nil {
		return ""
	}
	return *p
}

// escapeTag 转义 line protocol 的 tag / 字段值：逗号、等号、空格。
func escapeTag(v string) string {
	v = strings.ReplaceAll(v, " ", "\\ ")
	v = strings.ReplaceAll(v, ",", "\\,")
	v = strings.ReplaceAll(v, "=", "\\=")
	return v
}
