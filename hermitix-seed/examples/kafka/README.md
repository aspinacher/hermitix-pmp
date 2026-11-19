# Kafka 消息输出

```bash
cd ../../ && hx run examples/kafka/scripts/订单消息.groovy -w examples/kafka
```

**需要本地 Kafka**（`localhost:9092`）。kafka-clients 是 provided 依赖（重依赖不进
shaded jar）——运行时缺类会报中文指路；要用时把 kafka-clients jar 放 classpath
（`--classpath` 分支的 cp 缓存不含它，需手工加）。

`key:` 指定消息键（默认行号文本）；`format: "csv"` 切 CSV 行（默认 JSON 一行一对象）；
`acks: "all"` 交付数据宁可慢不可丢。