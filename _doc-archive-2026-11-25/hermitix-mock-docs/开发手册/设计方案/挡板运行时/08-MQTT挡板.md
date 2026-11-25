# 08 · MQTT 挡板（M11）

> **读者**：**使用者 / 联调**、**挡板开发者**
> MQTT 3.1.1 broker 最小集：**QoS0 的 connect / publish / subscribe**——IoT/物联网场景
> 的联调闭环（设备上报 → 挡板 broker → 订阅者收到）。**协议层挡板，无 Groovy 脚本**
> （与 Kafka/WAR 的「无引擎」豁免同口径）。

---

## 1. 职责定位

离线无 MQTT broker 的环境里，为设备/应用提供**可连接、可发布、可订阅**的 broker 端点——
让 MQTT 客户端代码路径（连接握手 / 报文序列化 / 通配订阅）不必依赖真 broker 即可联调。
「发布 → 扇出给匹配订阅者」在**单进程内存**中完成。

**不做**（语义边界，诚实记录）：QoS1/2 握手机制（PUBREC/PUBREL/PUBCOMP）、retain 消息、
will 遗嘱、clean session 持久化、鉴权（内网联调定位）、集群桥接。

## 2. 进程与配置

```yaml
# application-mqttServer.yaml
hermitix:
  mqttServer:
    port: 1883            # MQTT 标准端口
    bossThreads: 1
    workerThreads: 2
```

- **`--mode=mqttServer`**（九模式之一，互斥启动）；脚本目录不适用（无引擎）。
- 监控端点同全局：`:19999/metrics`。

## 3. 协议实现（wire）

**帧结构**：固定头（1 字节：type 高 4 位 + flags 低 4 位）+ 剩余长度 varint（1-4 字节）+ 可变头/payload。
`MqttFrameDecoder`（ByteToMessageDecoder）做**帧界判定**，产出「完整 MQTT 报文」字节。

**已实现报文**（`MqttMessageHandler`，MQTT 3.1.1 表 2.2）：

| 报文 | type | 实现 |
|---|---|---|
| CONNECT | 1 | 解析 clientId（空则匿名分配）→ CONNACK（session present=0, rc=0） |
| PUBLISH | 3 | **QoS0/1**：先（qos1）PUBACK 回发布者 → 扇出给匹配订阅者（含发布者自己，若它也订阅）。**QoS2 丢弃并告警**；**RETAIN**（flags bit0）置位留存（broker 级、跨连接存活；空 payload=清除） |
| SUBSCRIBE | 8 | 注册 topic filter → SUBACK（granted qos=0 + packetId 回显） |
| UNSUBSCRIBE | 10 | 摘除 filter → UNSUBACK |
| PINGREQ | 12 | PINGRESP（0xD0 0x00） |
| DISCONNECT | 14 | 正常关闭（清理订阅） |

> **QoS1 语义（2026-11-13 补齐）**：PUBACK 先行、扇出随后——**at-most-once 扇出**
> （订阅侧按 granted=0 下发，不做重传缓存）。QoS2 握手（PUBREC/PUBREL/PUBCOMP）不做。
>
> **RETAIN（2026-11-13 补齐）**：PUBLISH flags bit0 置位即留存（`topic → 最近一条`，
> **broker 级、跨连接存活**——内存态，重启即空）；**空 payload + retain = 清除保留**
> （规范语义）。**订阅成功后**按该 filter 补发全部命中的保留消息（补发与 SUBACK 同批，
> 多命中时按 topic 字典序——`retainedFor` 用 TreeMap 保证序）。will / clean session
> 持久化仍未做（见限制表）。

**通配匹配**（`MqttSubscriptionStore.topicMatches`）：`#` 多层（必须结尾）、`+` 单层、其余字面。
PUBLISH 时**遍历 filter 比 topic**（挡板规模小，不建反查表——过度设计）。

**断连清理**：`channelInactive` 从所有 filter 摘除该连接（无注册表泄漏）。

## 4. 订阅存储（`MqttSubscriptionStore`）

`filter → Set<Channel>`（identity key，防同 id 覆盖）；channel 关闭即摘除、空 filter 即删。

## 5. 测试

| 测试类 | 覆盖 |
|---|---|
| MqttProtocolTest | 手工构造 wire 字节（**不依赖任何 MQTT 客户端库**，离线约束）：CONNACK / PUBLISH 扇出（共享订阅表）/ `+`·`#` 通配（单元 + 端到端）/ UNSUBSCRIBE 后停发 / PINGREQ-PINGRESP / 断连清理 |

> 探针法定位记录：初版 decoder 产出的帧**丢了 varint 字节**（handler 按含 varint 解析，
> 错位致全部用例无响应）——用 A/B 隔离探针（只放 handler vs decoder+handler）三分钟定位，
> 修 decoder 保留 varint。**「契约边界用最小隔离探针验证」又一次省下一轮盲猜。**

## 6. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|---|---|---|---|
| Q-1 | ~~QoS1/2 未实现~~ **均已交付**：QoS1（2026-11-13，PUBACK + at-most-once 扇出）；**QoS2 入站握手（2026-11-14）**——PUBLISH 暂存→PUBREC、PUBREL→PUBCOMP+扇出（PUBREL 前不下发；订阅端仍 granted=0） | 已覆盖全部设备 QoS 档（出站 qos2 无需——SUBACK granted=0） | 出站 qos2（需 SUBACK granted=2，场景无） | 低 |
| Q-2 | ~~retain / will 未实现~~ **均已交付（2026-11-13）**：retain（留存+订阅补发+空 payload 清除，broker 级存活，内存态重启即空）+ will（CONNECT flags bit2 登记 clientId→will topic→will message；**异常断开下发、优雅 DISCONNECT 不发**） | 已覆盖常见断线通知场景 | will retain 标志、will qos>0 | 低 |
| Q-3 | 通配匹配为遍历（无 filter trie） | 万级 filter 时 O(n) | 反查表/trie（场景驱动，挡板规模用不到） | 低 |
| Q-4 | ~~无鉴权~~ **账号鉴权已交付（2026-11-14）**：`auth.users`（user→password 表）非空即启用——CONNECT 必须带 username+password 且匹配，失败 CONNACK rc=4 + 关连接（不发遗嘱）；**缺省不鉴权**（内网联调定位不变）。无 TLS（mqtts 需前置终结） | 公网明文暴露不可用（TLS） | 前置 TLS 终结 | 低 |
