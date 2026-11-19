package sink

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

// EsSink 写 Elasticsearch（_bulk 批量索引）。
//
// **幂等性来自确定性 doc id**：`executionId:行号:ts`。同一批数据重放会命中
// 同一个 id，ES 直接覆盖，不产生重复文档。
type EsSink struct {
	baseURL string // http://elasticsearch:9200
	index   string
	client  *http.Client
}

// NewEsSink 从 `http://elasticsearch:9200,perf-samples` 形式的配置创建目标。
func NewEsSink(spec string) (*EsSink, error) {
	url, index := splitTwo(spec, "perf-samples")
	url = strings.TrimRight(url, "/")
	if url == "" {
		return nil, fmt.Errorf("Elasticsearch 目标地址为空")
	}
	return &EsSink{
		baseURL: url,
		index:   index,
		client:  &http.Client{Timeout: 20 * time.Second},
	}, nil
}

// Name 实现 Sink。
func (s *EsSink) Name() string { return "es:" + s.index }

// Write 实现 Sink：NDJSON bulk。
func (s *EsSink) Write(ctx context.Context, rows []Sample) error {
	if len(rows) == 0 {
		return nil
	}
	var buf bytes.Buffer
	for i, row := range rows {
		meta := map[string]any{"index": map[string]any{"_index": s.index, "_id": docID(row, i)}}
		metaLine, err := json.Marshal(meta)
		if err != nil {
			return err
		}
		buf.Write(metaLine)
		buf.WriteByte('\n')
		docLine, err := json.Marshal(row)
		if err != nil {
			return err
		}
		buf.Write(docLine)
		buf.WriteByte('\n')
	}

	url := s.baseURL + "/_bulk?refresh=false"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, &buf)
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-ndjson")

	resp, err := s.client.Do(req)
	if err != nil {
		return err
	}
	defer func() { _ = resp.Body.Close() }()

	body, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
	if resp.StatusCode/100 != 2 {
		return fmt.Errorf("ES bulk HTTP %d：%s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	// bulk 是「逐条结果」型接口：HTTP 200 仍可能有单条失败，必须看 errors 标记
	var payload struct {
		Errors bool `json:"errors"`
	}
	if err := json.Unmarshal(body, &payload); err == nil && payload.Errors {
		return fmt.Errorf("ES bulk 部分条目失败：%s", strings.TrimSpace(string(body)))
	}
	return nil
}

// Close 实现 Sink。
func (s *EsSink) Close() error { return nil }

// docID 算文档 id：执行 id + 行号 + 时间戳。
//
// 与 Python 版一致（`execution_id:index:ts`）——换算法会让重放变成新增，
// 破坏幂等假设。
func docID(row Sample, index int) string {
	return fmt.Sprintf("%d:%d:%d", intPtr(row.ExecutionID), index, intPtr(row.Ts))
}
