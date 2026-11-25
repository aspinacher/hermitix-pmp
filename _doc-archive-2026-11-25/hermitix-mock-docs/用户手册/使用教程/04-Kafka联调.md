# 04 · Kafka 联调

> **场景**：离线环境没有 Kafka 集群——把 broker 端点挡掉，让生产者侧代码路径
> （序列化/分区/重试/幂等/消费/偏移提交）照常联调。**协议层挡板：无交易脚本**，
> 消息落进程内存储，用 HTTP 查询端点验证挡板收到了什么。

## ① 适用

- 真 `kafka-clients` 生产者/消费者直连挡板（无需改客户端版本——版本协商自动降级）；
- 需要验证「到底发出去了什么」：HTTP 查询端点按 topic/偏移读消息；
- 消费闭环（Fetch / OffsetCommit / OffsetFetch / 消费组协调）在挡板内可用。

**不做**（诚实边界）：压缩批次仅支持 **gzip**（snappy/lz4/zstd 明确报 error 26）；
事务、副本/ISR、ACL 均无；单分区单 broker；消息每 topic 上限 1 万条（超限丢最旧）。

## ② 前置

```bash
hutil build package                    # 一次性
hutil run kafkaServer                  # 就绪判据：日志含「组件启动」
```

- 协议端口 **19092**（`hermitix.kafkaServer.port`）；**HTTP 查询端口 19093**（缺省 port+1）；
- 无脚本目录——本模式不使用交易组。

## ③ 步骤

### 1. 生产者直连（真 kafka-clients，零特殊配置）

```java
Properties p = new Properties();
p.put("bootstrap.servers", "127.0.0.1:19092");
p.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
p.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
p.put("compression.type", "gzip");        // 挡板支持 gzip；snappy/lz4/zstd 会回 error 26
KafkaProducer<String, String> producer = new KafkaProducer<>(p);
producer.send(new ProducerRecord<>("orders", "key-1", "{\"orderId\":\"ORD-1\",\"amount\":99.9}"));
producer.flush();
```

发消息时挡板自动注册 topic（无预建 topic 步骤）。

### 2. 验证挡板收到了什么（HTTP 查询端点）

```bash
curl "http://127.0.0.1:19093/__kafka/topics"
# 已注册 topic 列表 + counts，orders 应在内

curl "http://127.0.0.1:19093/__kafka/topics/orders/messages?from=0&limit=100"
# 消息片：offset / partition / valueB64（二进制安全）/ valueText / keyB64
# valueText 应为 {"orderId":"ORD-1","amount":99.9}
```

### 3. 消费端闭环（可选）

```java
Properties c = new Properties();
c.put("bootstrap.servers", "127.0.0.1:19092");
c.put("group.id", "g1");
c.put("key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
c.put("value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
c.put("auto.offset.reset", "earliest");
KafkaConsumer<String, String> consumer = new KafkaConsumer<>(c);
consumer.subscribe(List.of("orders"));
consumer.poll(Duration.ofSeconds(5));     // JoinGroup→SyncGroup→Fetch 在挡板内闭环
consumer.commitSync();                    // OffsetCommit 落挡板内存
```

提交后的偏移可查（已提交返回偏移值，未提交返回 -1）：

```bash
curl "http://127.0.0.1:19093/__kafka/groups/g1/offsets"
```

## ④ 验证

- 查询端点 `/__kafka/topics` 含 `orders` 且 counts≥1；
- `/__kafka/topics/orders/messages` 的 `valueText` 与生产消息一致；
- 消费端 poll 能取出同一批消息；`/__kafka/groups/g1/offsets` 显示已提交偏移。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---|
| 生产端报 error 26 / 编码错误 | 压缩开了 snappy/lz4/zstd | `compression.type=gzip` 或 `none` |
| 客户端报版本不匹配 | 客户端声明了高于挡板的 API 版本 | 无需处理——ApiVersions 协商自动降级；若仍失败查客户端 `api.version.request` 设置 |
| 消费端从头重复消费 | 偏移未提交（未提交 = -1，客户端从头拉） | 消费后调 `commitSync()`；重启进程偏移清零（内存态） |
| 消息「消失」 | 该 topic 超过 1 万条，最旧的被丢 | 挡板定位如此；需持久化用 `persistDir`（见分册 K-4） |

## ⑥ 深入

- 协议实现/存储/查询端点/持久化：[07-Kafka挡板](../../开发手册/设计方案/挡板运行时/07-Kafka挡板.md)
- 监控指标（TPS/成功率）：[监控与压测定标](16-监控与压测定标.md)