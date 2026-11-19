// Package sink 定义「结果输出目标」：把压测样本写到一个外部存储。
//
// 对齐原 Python 版 deploy/consumer/consumer.py 的四个目标（MySQL / Doris /
// InfluxDB / Elasticsearch）。设计取舍：
//
//   - **接口只有一个方法**。原先 Python 给每类 sink 单独一个 write_samples，
//     这里统一成 Write(rows)——Doris 就是 MySQL 协议（同一份实现，表名不同）。
//   - **目标全部幂等**。位点是「写成功才提交」，失败会重放，所以目标必须能安全
//     重复写：MySQL 唯一键冲突忽略、InfluxDB 同时间戳覆盖、ES doc id 确定性。
//   - **失败即抛错**，由调用方决定退避与重放，sink 内部不吞错。
package sink

import (
	"context"
	"errors"
)

// Sample 是一条压测样本（已由投递端归一化）。
//
// 字段与 agent 侧 SchemaMapping 的逻辑名对齐（见 docs/03_用户手册/05_性能测试.md）：
// 用指针而不是值类型，是为了区分「没这个字段」与「这个字段是 0/false」——
// 落库时前者写 NULL，后者写 0，两者语义不同。
type Sample struct {
	ExecutionID  *int64  `json:"executionId"`
	Ts           *int64  `json:"ts"`
	Label        *string `json:"label"`
	Elapsed      *int64  `json:"elapsed"`
	Latency      *int64  `json:"latency"`
	Connect      *int64  `json:"connect"`
	ResponseCode *string `json:"responseCode"`
	Success      *bool   `json:"success"`
	Thread       *string `json:"thread"`
	Group        *string `json:"group"`
	Bytes        *int64  `json:"bytes"`
	SentBytes    *int64  `json:"sentBytes"`
	URL          *string `json:"url"`
	FailureMsg   *string `json:"failureMessage"`
}

// Sink 是一个结果输出目标。
type Sink interface {
	// Name 返回目标名（日志用，如 "mysql:perf_sample"）。
	Name() string
	// Write 写入一批样本；任一失败返回错误（不提交位点，下轮重放）。
	Write(ctx context.Context, rows []Sample) error
	// Close 释放连接；幂等，可多次调用。
	Close() error
}

// MultiSink 把多个目标当成一个：全部写成功才算成功。
//
// 任一目标失败即整体失败——这样位点不提交，**全部**目标都会重放同一批数据。
// 靠各目标自身的幂等性保证重放安全（见包注释）。
type MultiSink struct {
	sinks []Sink
}

// NewMulti 组合多个目标；空列表时返回 nil（调用方据此走「只打日志」）。
func NewMulti(sinks ...Sink) *MultiSink {
	kept := make([]Sink, 0, len(sinks))
	for _, s := range sinks {
		if s != nil {
			kept = append(kept, s)
		}
	}
	if len(kept) == 0 {
		return nil
	}
	return &MultiSink{sinks: kept}
}

// Names 返回全部目标名（日志用）。
func (m *MultiSink) Names() []string {
	if m == nil {
		return nil
	}
	names := make([]string, 0, len(m.sinks))
	for _, s := range m.sinks {
		names = append(names, s.Name())
	}
	return names
}

// Write 顺序写全部目标；遇第一个失败即停并返回（前面的已写入由幂等性兜底）。
func (m *MultiSink) Write(ctx context.Context, rows []Sample) error {
	if m == nil || len(rows) == 0 {
		return nil
	}
	var errs []error
	for _, s := range m.sinks {
		if err := s.Write(ctx, rows); err != nil {
			errs = append(errs, err)
		}
	}
	return errors.Join(errs...)
}

// Close 关闭全部目标，收拢各目标的错误。
func (m *MultiSink) Close() error {
	if m == nil {
		return nil
	}
	var errs []error
	for _, s := range m.sinks {
		if err := s.Close(); err != nil {
			errs = append(errs, err)
		}
	}
	return errors.Join(errs...)
}
