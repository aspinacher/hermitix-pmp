// Package config 从环境变量装载消费器配置。
//
// 全部配置走环境变量（compose 传）——与 Python 版完全一致，容器里不需要
// 额外的配置文件，`docker run -e` 就能改。
package config

import (
	"fmt"
	"os"
	"strings"
)

// Config 是消费器的全部配置。
type Config struct {
	KafkaBootstrap string
	Topics         []string
	GroupID        string

	// 目标存储（可选，不配就只打日志）
	MySQLSpec  string
	DorisSpec  string
	InfluxSpec string
	EsSpec     string
}

const (
	envBootstrap = "KAFKA_BOOTSTRAP"
	envTopics    = "KAFKA_TOPICS"
	envGroup     = "KAFKA_GROUP"
	envMySQL     = "SINK_MYSQL"
	envDoris     = "SINK_DORIS"
	envInflux    = "SINK_INFLUX"
	envEs        = "SINK_ES"

	defaultBootstrap = "kafka:9092"
	defaultTopics    = "perf.samples,perf.logs"
	defaultGroup     = "hermitix-orbit-consumer"
)

// Load 读环境变量；缺失的用默认值。
func Load() Config {
	return Config{
		KafkaBootstrap: getOr(envBootstrap, defaultBootstrap),
		Topics:         splitList(getOr(envTopics, defaultTopics)),
		GroupID:        getOr(envGroup, defaultGroup),

		MySQLSpec:  os.Getenv(envMySQL),
		DorisSpec:  os.Getenv(envDoris),
		InfluxSpec: os.Getenv(envInflux),
		EsSpec:     os.Getenv(envEs),
	}
}

// AnySinkConfigured 是否配了至少一个目标存储。
func (c Config) AnySinkConfigured() bool {
	return c.MySQLSpec != "" || c.DorisSpec != "" || c.InfluxSpec != "" || c.EsSpec != ""
}

// Describe 返回一行人类可读的摘要（启动日志用）。
func (c Config) Describe() string {
	return fmt.Sprintf("topics=%s @ %s，组 %s", strings.Join(c.Topics, "+"), c.KafkaBootstrap, c.GroupID)
}

func getOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func splitList(v string) []string {
	out := []string{}
	for _, part := range strings.Split(v, ",") {
		if p := strings.TrimSpace(part); p != "" {
			out = append(out, p)
		}
	}
	if len(out) == 0 {
		return splitList(defaultTopics)
	}
	return out
}
