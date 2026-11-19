# 离线做不了的三个能力（2026-11-15 实测，勿重复调研）

本仓是**离线环境**（无公网、无依赖下载）。以下三个能力**不是"难做"，是依赖侧封死**——
已用 javap/m2 实查确认，**别再重新调研、别再试错**。

## 1. gRPC wire 传输层（HTTP/2 + framing + trailers）

- `io.grpc:*` / `io.netty.grpc:*` —— 本地 m2 **MISSING** ⇒ 做不了。
- `com.google.protobuf:protobuf-java:3.25.1` **可用** ⇒ **消息层**（描述集 + `DynamicMessage`）可行。
- **protoc 33.5 生成的 Java 代码与 protobuf-java 3.25.1 API 不兼容**
  （生成 `com.google.protobuf.GeneratedFile`/`@Generated`（4.x API），3.25.1 只有
  `GeneratedMessage`）⇒ **只走描述集、不预编译 Java**。
- `protoc --descriptor_set_out` 可用（实测产出 .desc）⇒ 描述集与 protobuf-java 版本无耦合。
- protobuf-java 3.25.1 **不含 .proto 文本解析器**（jar 内无 `ProtoParser`）⇒ 用户需自己跑
  一行 protoc 产出 .desc；**不自写 .proto 解析器**（与「用成熟包」口径冲突）。
- 评估册：`docs/开发手册/设计方案/平台公共/14-gRPC面离线可行性评估.md`

## 2. HTTP/2 服务端（h2c）

- `io.netty:netty-codec-http2:4.1.115.Final` **在位**，但 **API 可见性封死**：
  `Http2FrameCodec` / `Http2MultiplexCodec` / `Http2ConnectionHandler` 的**构造器全为包级私有**；
  `Http2ConnectionHandlerBuilder.build()` 是 **protected** 且类 **final** ⇒ 仓外无法构建 HTTP/2 服务端。
- Netty 官方 h2c 示例能在 `io.netty.handler.codec.http2` 包内跑通，仓外不行。
- **绕行方式已评估并排除**：反射调 protected（JDK 17+ 强封装拦 + 要 `--add-opens`，破坏部署底线）、
  往 netty 包里塞类（split package）、复制 builder 逻辑（等于重写 Netty 内部，升级即失效）、
  自造 HTTP/2 协议栈（明确造轮子）。
- **解锁条件**：Netty 4.2.x+（已把这块 API 公开化，且支持 JDK 21+）⇒ 届时按评估册 §四 形态接入
  （`Http2StreamFrameToHttpObjectCodec` 让业务 handler 零改动）。
- 本机 **curl 8.13.0 无 HTTP2** ⇒ 本机没有现成 h2 客户端；客户端侧可用
  `httpcore5-h2:5.2.4` / `httpclient5:5.3.1`（在位）。
- 评估册：`docs/开发手册/设计方案/平台公共/15-h2c可行性评估.md`

## 3. HTTP/3

`io.netty:netty-codec-http3` 本地缺失，且需要 QUIC 栈——不做。

## 通用纪律

**依赖"在位"不等于"能用"**：动手前先用 `javap -p` 确认**构造器可见性**与**抽象方法签名**
（Netty 尤其容易封成包级私有）。本轮 h2c 按官方示例试了三次都编译失败，正是这条。
失败三次即停手、改为出评估册并回滚半成品（工作区保持干净），不要留半成品代码。
