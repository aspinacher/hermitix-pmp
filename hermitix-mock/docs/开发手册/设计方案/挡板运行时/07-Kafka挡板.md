# 07 · Kafka 挡板（M03a）

> **读者**：**使用者 / 联调**、**挡板开发者**
> Kafka **生产端**协议模拟：真 `kafka-clients` 生产者可直接写入挡板，消息落内存存储与日志。
> 定位：**协议层挡板**——无 Groovy 脚本（与 WAR/JOB 的「无引擎」豁免同口径）。

---

## 1. 职责定位

在**离线无 Kafka 集群**的环境里，为上游系统提供可写入的 Kafka broker 端点——让生产者侧
代码路径（序列化 / 分区 / 重试 / 幂等）不必依赖真集群即可联调。消息经 wire 协议解出后
落**进程内存储**（重启即空）并记 INFO 日志（含 topic/partition/长度）。

**不做**（语义边界，诚实记录）：消费端（Fetch / 消费组 / offset 提交）属 **M03b**；
压缩批次不支持（响应回 error 26）；事务、副本/ISR、ACL 均无（单节点内存态）。

## 2. 进程与配置（**双端口**）

```yaml
# application-kafkaServer.yaml
hermitix:
  kafkaServer:
    port: 19092            # 协议端口（避开 11000/10002/16161/18000/11100/19999 端口族）
    queryPort: 19093       # HTTP 查询端口（M03c，缺省 port+1）
    bossThreads: 1
    workerThreads: 2
```

- **`--mode=kafkaServer`**（九模式之一，互斥启动）；脚本目录不适用（无引擎）。
- 监控端点同全局：`:19999/metrics`。
- **每端口一线程**（TCP 多端口同款姿态）：基类 `start()` 阻塞到 `closeFuture()`，
  顺序调两个 start() 会让第二个永远起不来。

## 2.5 HTTP 查询端点（`KafkaQueryHandler`，M03c）

形态评审结论：kafkaServer **无 Groovy 引擎** ⇒ 脚本读 API 不可用；退而给**运维/联调**
一个 HTTP 读侧（低频、与协议端口分离）：

| 端点 | 说明 |
|---|---|
| `GET /__kafka/topics` | 已注册 topic 列表 + counts |
| `GET /__kafka/topics/{topic}/messages?from=0&limit=100` | 消息片：offset / partition / **valueB64**（二进制安全）/ valueText（尽力 UTF-8）/ keyB64 |
| `GET /__kafka/groups/{group}/offsets` | 已提交偏移（-1 = 未提交） |

与协议端口**共享同一份 store/offsets**（查询才有意义）。典型用法：生产者发完后
`curl localhost:19093/__kafka/topics/orders/messages` 验证挡板确实收到了什么。

## 3. 协议实现（wire）

**分帧**：`LengthFieldBasedFrameDecoder`（Kafka 帧 = `int32 size` + payload）。

**已实现 API**（`KafkaServerHandler`）：

| API | key | 版本 | 说明 |
|---|---|---|---|
| ApiVersions | 18 | 0-1 | **版本协商杠杆**：声明下表范围，客户端自动降级到挡板实现的版本 |
| Metadata | 3 | 0-1 | 单 broker（本挡板）+ **请求的 topic 全部自动注册**（无真 topic 校验）；单分区、leader=1 |
| Produce | 0 | 0-3 | 解析 `RecordBatch`（magic=2）records → 逐条 value 入内存存储；应答 `base_offset=0` |
| InitProducerId | 22 | 0-3 | 固定 `producerId=1` / `epoch=0`（幂等语义的最小满足） |
| Fetch | 1 | 0-1 | **消费端（M03b）**：从存储读片 → 组**旧 MessageSet**（magic=1，CRC32 已算）下发；`high_watermark`=已存条数 |
| OffsetCommit | 8 | 0-2 | 消费组偏移落内存（group→topic-partition→offset） |
| OffsetFetch | 9 | 0-1 | 读回 committed offset；未提交返回 **-1**（客户端据此从头消费） |
| SyncGroup | 14 | 0-1 | 把「该成员订阅的 topic 全部分区 0」assign 给它（assignment：version+topics+partitions） |
| JoinGroup | 11 | 0-2 | 单成员即 leader、generation 递增；解析订阅（新版 compact varint 双格式尝试，失败回落全部 known topic） |
| Heartbeat | 12 | 0-3 | 恒 error=0（无 rebalance 校验） |
| LeaveGroup | 13 | 0-3 | 摘除成员，最后一名离开即清组（偏移保留） |

**版本协商是这块的关键设计**：`ApiVersions` 只声明「挡板真实实现」的低版本范围
（Produce≤3、Metadata≤1、InitProducerId≤3），现代 `kafka-clients` 会按
`min(客户端支持, broker 声明)` 自动降级——挡板因此**只需实现一种响应结构**，
不必追新版本（Kafka 协议每个大版本都在改结构）。

**未支持的 API**：分发层回 `UNSUPPORTED_VERSION(35)` 并告警——客户端据此报明确错误，
而非静默挂起。

**Produce 解析**：`RecordBatch` 逐字段读取（baseOffset/batchLength/magic/crc/attributes/
时间戳/producerId/baseSequence/recordCount），records 用 **zigzag varint** 读长度前缀；
**压缩 codec**：0=直读、**1=gzip**（纯 JDK `GZIPInputStream` 解压后按同一逐条格式解析，
`recordCount` 即解压流条数）、2/3/4（snappy/lz4/zstd）拒（error 26）；批次无论成败都
**对齐到 batchSize 边界**（否则后续分区解析串位）。

## 4. 消息存储（`KafkaMessageStore`）与偏移（`KafkaOffsetStore`）

`topic → List<StoredMessage(partition, key, value)>`，append-only；每 topic 上限
**10000 条**（超限丢最旧，防内存涨爆）。**Fetch 数据源**：`fetch(topic, fromOffset, max)` 按下标切片。

消费组偏移：`group → topic/partition → committed offset`（OffsetCommit 写 / OffsetFetch 读）。

> 读侧（Fetch）已闭环（M03b）：**脚本读 API** 与 Fetch 响应中的新格式（RecordBatch 下发）
> 仍未做——kafkaServer 无 Groovy 引擎，脚本读需另一种接入形态（HTTP 查询端点等），M03c 评估。

## 5. 测试

| 测试类 | 覆盖 |
|---|---|
| KafkaWireTest | 手工构造 wire 字节（**不依赖 kafka-clients**，离线约束）：ApiVersions 声明范围 / Metadata 自动注册 / Produce 解析入存储 / InitProducerId / 未支持 API 回 35 / **M03b 消费闭环：Produce→OffsetCommit→Fetch 读出同值、Fetch 分页游标、OffsetFetch 提交/未提交、空 topic 空集、版本声明含消费 API** / **M03d 协调链：JoinGroup→SyncGroup→Heartbeat→LeaveGroup 全链 error=0 + assignment 含订阅 topic 的 partition 0、空 member_id 分配 + 世代递增、版本声明含协调 API** |
| KafkaQueryTest | M03c 查询端点：topics 列表+counts / messages 片（offset/valueB64/valueText/key null）/ groups offsets（42/-1）/ 404+hint |
| KafkaStarterSmokeTest | 双端口启动：真起 Starter，19092 协议 + 19093 查询均 LISTEN（抓到「start() 阻塞到 closeFuture ⇒ 顺序调第二端口永远不 ready」） |

> 测试**手工拼字节**而非引 kafka-clients：离线可构建是硬约束，且手工字节能精确构造
> 边界（压缩位、magic 非 2、varint 长度等）。真客户端联调由使用者在联调环境做。

## 6. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|---|---|---|---|
| K-1 | 订阅式消费者的**订阅解析**为「新版 compact + 旧版」双格式尝试，未与真客户端联调验证 | 订阅式消费者可能在 metadata 解析失败时拿到全部 known topic 的分配（客户端侧过滤） | 与真 `kafka-clients` 联调一次，固定一种格式 | 中 |
| K-2 | ~~压缩批次不支持~~ **gzip 已支持（2026-11-14，纯 JDK 解压）**；snappy/lz4/zstd 仍拒（error 26）。**依赖评估结论（2026-11-14）：不做**——纯 Java 解压库（aircompressor）只提供 raw block 级 API，而 Kafka 分别用 **xerial snappy framing**（magic 0x82"SNAP"+chunk）/ **LZ4 frame**（0x184D2204+block checksum）/ **标准 zstd 帧**封装，需手工实现三种 frame 解析+CRC32C 校验且必须真客户端联调验证；native 库（snappy-java/lz4-java/zstd-jni）违反单 jar 离线约定。收益端：gzip 已覆盖常用档，其余客户端得 error 26 明确报错（非静默）。**若真有 snappy 联调需求再启**（届时优先评估 aircompressor + 自研 frame 层） | 生产者开 gzip 正常；开 snappy/lz4/zstd 失败（明确 error） | —（评估结论：不做） | — |
| K-3 | 单分区/单 broker、无副本语义 | 分区选择逻辑无法验证 | 按 Metadata 声明多分区；副本仍不做 | 低 |
| K-4 | ~~消息仅存内存~~ **持久化已交付（2026-11-14）**：`persistDir` 非空即开启——JSON 行 append（`<dir>/<topic>.log`）+ 启动重放（坏行跳过）；不逐条 force（崩溃可能丢尾部，正常关闭兜底）；缺省仍内存态。脚本读（无引擎）已由 M03c 查询端点覆盖 | — | — | — |
| K-5 | 无鉴权（SASL/ACL） | 内网联调定位，可接受 | 不做（场景驱动） | — |
| K-6 | offset = 消息下标（超限丢弃后重新连续），非真 Kafka 单调 offset | 极端场景（超 1 万条后消费）偏移与真 Kafka 不同 | 真 offset 计数器（需记录首条 offset） | 低 |
| K-7 | 无 rebalance 状态机（单成员直接全量 assign） | 多消费者同组场景不真实 | 选举/再平衡协议 | 低（内网联调少多消费者） |
