// Command consumer 是 hermitix-orbit 的结果输出消费器：把压测样本从 Kafka 落到外部存储。
//
// 替代原 Python 版 deploy/consumer/consumer.py。设计目标不变：
//
//  1. **写成功才提交消费位点**——任何目标写失败就不提交，下轮重放；
//     目标全部幂等（MySQL 唯一键 ignore / InfluxDB 同时间戳覆盖 / ES 确定性
//     doc id），所以重放安全。
//  2. **单目标连续失败重试**（指数退避），重试耗尽则整体报错、不提交位点；
//     交给 compose 的 restart: unless-stopped 兜底。
//  3. **没配目标就只打日志**——不报错、不阻塞（便于先跑通链路再接存储）。
package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"hermitix-orbit/consumer/internal/config"
	"hermitix-orbit/consumer/internal/sink"

	"github.com/segmentio/kafka-go"
)

const (
	// 单目标重试次数与初始退避（指数退避：2s → 4s → 8s）
	sinkRetries     = 3
	sinkBackoffBase = 2 * time.Second
)

func main() {
	if err := run(); err != nil {
		log.Fatalf("consumer 退出：%v", err)
	}
}

func run() error {
	cfg := config.Load()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	sinks := buildSinks(cfg)
	if sinks == nil {
		log.Printf("未配置任何目标存储（SINK_MYSQL / SINK_INFLUX / SINK_ES / SINK_DORIS）——消费到日志为止")
	} else {
		log.Printf("目标已启用：%s", strings.Join(sinks.Names(), "、"))
	}

	reader := kafka.NewReader(kafka.ReaderConfig{
		Brokers:        []string{cfg.KafkaBootstrap},
		GroupID:        cfg.GroupID,
		GroupTopics:    cfg.Topics,
		CommitInterval: 0,              // 0 = 手工提交：写完目标才 CommitMessages
		MinBytes:       1,              // 有数据就尽快返回（别为凑批量干等）
		MaxBytes:       10e6,           // 10 MB：一条样本消息远小于此，防异常大消息
		SessionTimeout: 30 * time.Second,
		HeartbeatInterval: 3 * time.Second,
		Dialer: &kafka.Dialer{
			Timeout: 10 * time.Second,
		},
	})
	defer func() { _ = reader.Close() }()

	log.Printf("消费 %s", cfg.Describe())

	for {
		if err := ctx.Err(); err != nil {
			log.Print("收到退出信号，consumer 结束")
			return nil
		}

		msg, err := reader.FetchMessage(ctx)
		if err != nil {
			if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
				continue
			}
			if isConnErr(err) {
				log.Printf("读取消息失败（稍后重试）：%v", err)
				time.Sleep(sinkBackoffBase)
				continue
			}
			return err
		}

		if err := handleMessage(ctx, sinks, msg); err != nil {
			// 不提交位点：kafka-go 在下一次 FetchMessage 时自然重放同一条
			log.Printf("处理失败（不提交位点，将重放）：%v", err)
			time.Sleep(sinkBackoffBase)
			continue
		}
		if err := reader.CommitMessages(ctx, msg); err != nil && !errors.Is(err, context.Canceled) {
			log.Printf("提交位点失败（将重放）：%v", err)
			continue
		}
	}
}

// handleMessage 解析一条消息并写全部目标。
func handleMessage(ctx context.Context, sinks *sink.MultiSink, msg kafka.Message) error {
	rows, err := parseRows(msg.Value)
	if err != nil {
		// 消息体不合法：跳过它但**照样提交位点**，否则一条毒消息会永久卡住链路
		log.Printf("跳过无法解析的消息（offset %d）：%v", msg.Offset, err)
		return nil
	}
	if len(rows) == 0 {
		return nil
	}

	if sinks == nil {
		log.Printf("样本 %d 条（无目标，仅记录）topic=%s offset=%d", len(rows), msg.Topic, msg.Offset)
		return nil
	}

	if err := writeWithRetry(ctx, sinks, rows); err != nil {
		return err
	}
	log.Printf("已写 %d 条样本（topic=%s offset=%d）", len(rows), msg.Topic, msg.Offset)
	return nil
}

// writeWithRetry 带指数退避的重试；耗尽返回最后一次错误。
func writeWithRetry(ctx context.Context, sinks *sink.MultiSink, rows []sink.Sample) error {
	var lastErr error
	for attempt := 0; attempt < sinkRetries; attempt++ {
		if err := sinks.Write(ctx, rows); err != nil {
			lastErr = err
			if attempt < sinkRetries-1 {
				delay := sinkBackoffBase << attempt
				log.Printf("写目标失败（第 %d/%d 次，%v 后重试）：%v",
					attempt+1, sinkRetries, delay, err)
				time.Sleep(delay)
			}
			continue
		}
		return nil
	}
	return fmt.Errorf("连续 %d 次写目标失败：%w", sinkRetries, lastErr)
}

// parseRows 解析消息体：单个对象或对象数组都接受（与 Python 版一致）。
func parseRows(raw []byte) ([]sink.Sample, error) {
	trimmed := strings.TrimSpace(string(raw))
	if trimmed == "" {
		return nil, nil
	}
	var rows []sink.Sample
	if strings.HasPrefix(trimmed, "[") {
		if err := json.Unmarshal([]byte(trimmed), &rows); err != nil {
			return nil, err
		}
		return rows, nil
	}
	var one sink.Sample
	if err := json.Unmarshal([]byte(trimmed), &one); err != nil {
		return nil, err
	}
	return []sink.Sample{one}, nil
}

// buildSinks 按配置建目标；一个都没配返回 nil。
func buildSinks(cfg config.Config) *sink.MultiSink {
	var sinks []sink.Sink
	var failures []string

	if cfg.MySQLSpec != "" {
		if s, err := sink.NewMySQLSink(cfg.MySQLSpec, "perf_sample"); err != nil {
			failures = append(failures, "MySQL: "+err.Error())
		} else {
			sinks = append(sinks, s)
			log.Print("目标已启用：MySQL")
		}
	}
	if cfg.DorisSpec != "" {
		if s, err := sink.NewMySQLSink(cfg.DorisSpec, "perf_sample"); err != nil {
			failures = append(failures, "Doris: "+err.Error())
		} else {
			sinks = append(sinks, s)
			log.Print("目标已启用：Doris（MySQL 协议）")
		}
	}
	if cfg.InfluxSpec != "" {
		if s, err := sink.NewInfluxSink(cfg.InfluxSpec); err != nil {
			failures = append(failures, "InfluxDB: "+err.Error())
		} else {
			sinks = append(sinks, s)
			log.Print("目标已启用：InfluxDB")
		}
	}
	if cfg.EsSpec != "" {
		if s, err := sink.NewEsSink(cfg.EsSpec); err != nil {
			failures = append(failures, "Elasticsearch: "+err.Error())
		} else {
			sinks = append(sinks, s)
			log.Print("目标已启用：Elasticsearch")
		}
	}

	for _, f := range failures {
		log.Printf("目标配置无效，已跳过：%s", f)
	}
	return sink.NewMulti(sinks...)
}

// isConnErr 判断是否是连接类错误（值得退避重试）。
func isConnErr(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	for _, marker := range []string{"connection refused", "no route to host",
		"i/o timeout", "broken pipe", "connection reset", "network is unreachable",
		"kafka: client has run out of available brokers"} {
		if strings.Contains(msg, marker) {
			return true
		}
	}
	return false
}
