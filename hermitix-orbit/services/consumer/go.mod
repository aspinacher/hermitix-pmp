module hermitix-orbit/consumer

go 1.24.0

// Kafka 客户端与 MySQL 驱动都是成熟库：
//   - github.com/segmentio/kafka-go    Kafka 原生协议消费者（手写成本极高）
//   - github.com/go-sql-driver/mysql   MySQL / Doris（Doris 走 MySQL 协议）
//
// **为什么这个 module 允许外部依赖**，而 `go/go.mod`（hermitix-orbit-tool）零依赖：
// 定位不同。hermitix-orbit-tool 是开发者本机跑的辅助工具，零依赖换来离线可构建、
// 无依赖审计面；consumer 是常驻容器的数据消费器，Kafka 原生协议
// （record batch、CRC、消费者组协调）手写极易出错——引成熟客户端是明确的更优解。
//
// 依赖只进这个 module，不污染 hermitix-orbit-tool。
//
// 版本选择：go 指令保持 1.21（与 hermitix-orbit-tool 一致，不额外抬高构建门）；
// mysql 驱动锁 v1.9.3（v1.10+ 要求 go >= 1.24，不值得为它抬门）。
require (
	github.com/go-sql-driver/mysql v1.9.3
	github.com/segmentio/kafka-go v0.4.47
)

require (
	filippo.io/edwards25519 v1.2.0 // indirect
	github.com/klauspost/compress v1.15.9 // indirect
	github.com/pierrec/lz4/v4 v4.1.15 // indirect
)
