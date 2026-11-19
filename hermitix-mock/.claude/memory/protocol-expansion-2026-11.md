# 多协议扩展里程碑（2026-11-11 ~ 11-13）

## 状态（一句话）

**八模式齐备**：HTTP / TCP / MQ(STOMP) / JOB / WAR / PROXY / **Kafka** / **MQTT**；
**693 项单测全绿**、check-all 通过、28 个 commit 全部推 gitee。

## 本批交付清单（按片）

| 片 | commit | 一句话 |
|---|---|---|
| 文档三通道重构（用户手册 / 开发手册 / 运维手册，四字中文目录 + 三通道 README + 脚本 API 速查 + 样例库） | `719c5824` 等 | docs/ 按受众重组 |
| 方案册《12-模拟完备性与多领域扩展》（G1~G10 缺口 / K1~K10 配置债 / M01~M14 最小可交付单元 / 分阶段分层测试） | `d54b6cbb` | 后续所有切片的依据 |
| M04 会话存储 | `92411d71` | `request.session`（登录态/OTP 多步） |
| M05 故障注入 | `31e2bbd3` | `fault:` 节（every 确定性 + http/tcp 三模式） |
| M06 ISO8583 域配置化 | `3fa0c65a` | `codec.config.fields` 整表替换 |
| M09 声明式字段级响应 | `39b0b424` | TCP `response:` 节（`${请求头名}` echo） |
| M01 文件存取 | `c99c17ec` | `request.files` + JOB 组合 |
| M02 SWIFT MT（+字段级校验） | `661a27e1` `d757e634` | `swift-mt` codec（入站校验/出站不校验） |
| M07 代理 HTTPS 上游 | `3c08eeb9` | `scheme: https` + trustFile（JDK provider 零依赖） |
| M10 配置键白名单 + 样例库 | `0baea7e5` | 未知键告警含相似建议 |
| M08 WebSocket（+主动推送） | `597e6887` `9c9e4c75` | `websocket: true` + `request.wsBroadcast` |
| M12 Modbus TCP | `c9444668` | `modbus-tcp` codec（fc 3/4/6/16） |
| M03a/b/d/c Kafka 四片 | `d6eb0aa4` `004cb5a6` `08ab70bb` `9659a7da` | 第八模式；版本协商杠杆；消费闭环；组协调；HTTP 查询端点 |
| M11 MQTT（+QoS1） | `4c0a5384` `5315c355` | 第九…不，第八模式；3.1.1 broker 最小集 |

## 通用坑（新协议接入必读）

1. **多端口启动模型**：`AbstractNettyServerBootstrap.start()` 结尾是
   `serverChannel.closeFuture().sync()`——**阻塞到服务器关闭**。顺序调两个 start()
   第二个永远起不来（RejectedExecutionException / 30s 不 ready）。
   **每端口一线程**（Kafka query 即此姿势）。单端口模式无感（基类自己起一条）。
2. **协议层挡板的命名契约**：newproto 守卫推导 `{P}ServerHandler.java`（proto 整体大写），
   不是 `{P}Handler.java`——KafkaServerHandler 合规、MqttMessageHandler 被拒。
3. **decoder/handler 字节契约**：MQTT 初版 decoder 丢 varint、handler 按含 varint 解，
   全用例无响应。**A/B 隔离探针**（只放 handler vs decoder+handler）三分钟定位。
   契约边界变化时先跑最小探针，别盲猜。
4. **手工 wire 字节测试是离线约束下的利器**（Kafka 11 项 / MQTT 9 项不引客户端库），
   代价是**订阅元数据解析无法与真客户端联调**（K-1）——关键格式要争取一次真客户端验证。
5. **EmbeddedChannel 做 HTTP 测试**：出站是编码后 ByteBuf，需二次解码还原；大 body 会拆多个
   ByteBuf，要拼接。byte 断言必须 `& 0xFF`（符号扩展坑）。
6. **测试间共享状态**：每个用例独立 `new` store；多连接场景 store 是进程单例（扇出前提）。
7. **版本协商杠杆**（Kafka）：ApiVersions 只声明低版本范围，客户端按 min() 自动降级——
   挡板只需一种响应结构，不用追新版本。省掉整套多版本结构。

## 剩余挂账（2026-11-14 复核：**下列已全部交付**，勿再当成缺口）

跨进程事件总线 / SFTP / fileServer / Kafka 压缩批次 / Kafka 消息持久化 /
MQTT QoS2 / retain / will / MQTT 鉴权 / Modbus fc1/2/5/15 —— 全部已交付（见 git log）。

**当前真正剩余的**（2026-11-15 复核）：
- 三端后补：Go/Rust 对 M02/M03/M04/M05/M06/M08/M09/M11 契约对齐（preview/multi-lang 分支）；
- K-1：Kafka 订阅式消费者真客户端联调（本地无 kafka-clients，同属离线封死）；
- Modbus 剩余功能码 **7/8/17 已交付**（2026-11-15：读异常状态 / 诊断 / 报告设备 ID + 字节级测试）；
- **离线做不了的**：gRPC wire 层（无 io.grpc）、h2c（Netty 4.1.115 构造器包级私有）——
  详见 memory/offline-blocked-capabilities.md 与《14/15》评估册，**勿重复调研**。

（变更记录：2026-11-14 复核时 sf5201af/edc34796/549e67ec 等提交已把这批全部落地，本条刷新为现值。）
