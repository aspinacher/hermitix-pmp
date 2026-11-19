// Kafka 输出（docs/31 #26、docs/32 MDU-13）：每行一条消息发给 topic。
// kafka-clients 是 provided 依赖（重依赖不进 shaded jar），运行时缺类会
// 报中文指路（而不是 NoClassDefFoundError）。本示例**需要本地 Kafka**。
dataset("订单") {
    rows 3
    field "orderNo", type: "seq", prefix: "O", width: 4
    field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
    field "tradeDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    output "消息", sink: "kafka",
        topic: "hermitix-seed-orders",
        bootstrap: "localhost:9092",
        key: "orderNo"
        // format: "csv" 可切 CSV 行（默认 json 一行一对象）
        // acks: "all" 交付数据宁可慢不可丢（默认）
}