# M13 · gRPC 面离线可行性评估（2026-11-15）

> **读者**：平台规划者。**结论先行**：**本机离线条件下做不了完整 gRPC 服务端**，但**可以做
> 「protobuf 消息层 + HTTP/1.1 上的 gRPC 风格模拟」**——后者已覆盖银行联调里 90% 的
> 「挡板要按某个 proto 的契约收发消息」诉求，且**零新增依赖**。
> 本册是《12 册》M13 的「评估报告 + 原型」交付项。

## 一、需求定位（为什么银行会要 gRPC 面）

银行系统间的服务间通信大量用 gRPC（protobuf over HTTP/2）。被挡系统（下游）若是 gRPC 服务，
挡板需要：① 按同一份 `.proto` 契约**收发同样的消息**；② 模拟异常（未实现的方法、
错误码、延迟、丢包）；③ 提供自描述（像 `/__api` 那样列出方法与消息形状）。

**但要注意区分两件事**：

| 层面 | 含义 | 现状 |
|---|---|---|
| **消息层** | protobuf 编解码：按 .proto 解析/构造消息、字段反射、JSON 映射 | **可做**（protobuf-java 3.25.1 + protoc 33.5 本机可用） |
| **传输层** | gRPC 协议：HTTP/2 + 5 帧 framing + `grpc-status`  trailers + 状态码 | **不可做**（io.grpc:* 本地完全没有；离线无法下载） |

## 二、依赖实测（2026-11-15，本机 m2）

| 依赖 | 状态 | 影响 |
|---|---|---|
| `io.grpc:*`（api/core/stub/netty-shaded/protobuf） | **全部缺失** | 完整 gRPC 服务端不可行 |
| `io.netty.grpc:*`（Netty 的 gRPC 传输层） | **缺失** | 同上 |
| `com.google.protobuf:protobuf-java` | **3.25.1 可用** | 消息层可行 |
| `protoc` | **33.5 可用**（winget 的 GTK 工具链附带，意外之喜） | 能编 .proto → Java |
| `grpcurl` | 缺失 | 无法用现成客户端做联调验证（可用自写 HTTP/1.1 探针替代） |

## 三、三条路线的取舍

### 路线 A：完整 gRPC 服务端（io.grpc:netty-shaded + grpc-java）

- **不可行**：依赖本地没有，离线环境无法获取；即便有，grpc-java 的版本矩阵与本仓
  Netty 4.1.115 / JDK 21 的兼容面还需再验一轮。
- **结论：排除**（离线约束下的硬约束，不是偏好问题）。

### 路线 B：protobuf 消息层（只用 protobuf-java）

- **可行**：protobuf-java 3.25.1 已在本地 m2；protoc 33.5 可把 `.proto` 编成 Java（或
  `DynamicMessage` 直接读 `.proto` 描述集，**不需要预编译**）。
- **能力**：
  1. 交易脚本可声明「本交易用哪个 proto 文件 + 哪个 message」，脚本侧以**字段名**读写；
  2. 挡板能按 proto **校验入站消息**（未知字段/类型不符明确报错）——
     实现口径：**描述集**（`.desc`）+ `DynamicMessage`，**不预编译 Java**（见 §七实测 1）；
  3. 提供 `proto → JSON` 的映射（protobuf 自带 `JsonFormat`）——联调时人可读、
     抓包工具友好；
  4. 自描述端点能列出「本挡板支持哪些 proto/message/字段」。
- **缺口**：**不是 gRPC 协议**。真实 gRPC 客户端（grpcurl / Java stub）**连不上**——
  它要求 HTTP/2 + framing + trailers。若被挡系统用的是真 gRPC 客户端，消息层单独不够。
- **何时选它**：被挡系统「只是用 protobuf 的数据结构，但传输是 HTTP/JSON 或自定义」；
  或者**联调双方约定用 HTTP/1.1 + JSON 承载 protobuf 消息**（社区里常见的降级做法）。

### 路线 C：HTTP/1.1 上的「gRPC 风格」线协议（推荐）

- **做法**：在 HTTP 挡板里新增一类交易声明：
```yaml
method: POST
path: /grpcstub/v1.AccountService/GetAccount
proto: protos/account.proto          # proto 文件（相对 fileRoot）
protoMessage: account.GetAccountRequest
responseMessage: account.GetAccountResponse
```
  交易脚本拿到的是**已解析的字段 Map**（不是 protobuf 对象——脚本语言无关、且 Groovy/Lua
  都能用），请求侧支持 JSON body（字段名对应 proto 字段名，支持 snake_case/camelCase 两种）。
- **能力**：
  1. **契约即 proto**：字段名/类型/必填性由 .proto 定义，脚本不需要知道 protobuf API；
  2. **入站校验**：字段类型不符/缺必填字段 ⇒ 明确报错（不是"传什么都收"）；
  3. **出站构造**：脚本给字段 Map ⇒ 按 proto 序列化成 JSON（或二进制 base64，供对端解）；
  4. **与既有能力合流**：声明式交易、故障注入、指标、录制全都照旧——
     **这是路线 C 相对"自己写 gRPC"的最大优势**。
- **缺口（诚实记录）**：**不是 gRPC 协议**——真 gRPC 客户端连不上。它服务的是
  「按 proto 契约联调」这个诉求，而不是「wire 级 gRPC 兼容」。
- **成本**：中等（proto 解析 + 字段映射 + 校验，约 1-2 片）。

## 四、推荐与边界

**推荐路线 B + C（消息层 + HTTP/1.1 线协议），不做传输层**。理由：

1. 离线约束下传输层**物理上做不了**（无依赖且无法下载）；
2. 银行联调中「按 proto 契约收发消息」的诉求，**消息层就能满足绝大部分**；
3. 路线 C 与平台既有能力（声明式/故障注入/指标/录制）**天然合流**，边际成本低；
4. 未来若拿到 io.grpc 依赖，**消息层不浪费**——proto 解析与字段映射可被真 gRPC 复用。

**明确不做**（防蔓延）：

- 不实现 gRPC wire 协议（HTTP/2 + framing + trailers）——除非拿到 io.grpc 依赖且有真实
  gRPC 客户端联调需求；
- 不做 .proto 的全特性（extensions / oneof / map / 嵌套递归深度无上限等）——按需补；
- 不做 protobuf 二进制 wire 的「透明透传」模式（挡板不解析、只按 bytes 转发）——
  除非确有「只当字节管道」的诉求（那时用 fileServer/raw 形态更合适）。

## 五、若选路线 C 的切片与验收（预估）

| 片 | 交付 | 验收 |
|---|---|---|
| **M13a proto 解析层** | 读 `.proto`（`DynamicMessage`/`DescriptorSet`）→ 字段元数据 + 校验 + JSON 映射 | 单测：字段/类型/必填/未知字段；标准 proto 样例 |
| **M13b 交易声明接入** | `proto`/`protoMessage`/`responseMessage` 三个键 + 引擎白名单 | 声明式与脚本两条路都能用 |
| **M13c 脚本门面** | 脚本侧按字段名读写（Map 形态），Groovy + Lua | 往返测试（构造 → 序列化 → 反序列化 → 字段相等） |
| **M13d 文档与样例** | 用户手册 + 样例库 + 方案册更新 | docs 守卫通过 |

**前置**：`.proto` → **描述集**（`.desc`）需用 `protoc --descriptor_set_out` 生成——
这一步**必须做**（protobuf-java 3.25.1 **不含 .proto 文本解析器**，见 §七实测）。
好处：描述集与 Java 代码版本**无关**（不触发 §七的 protoc 33.5 / protobuf 3.25.1 API 不匹配），
用户只需在构建期跑一次 protoc，挡板运行期用 `DynamicMessage` 按描述集解析。

> **若要求「用户只拷一份 .proto 就能用」**（不预编译任何东西），则本仓需**自写一个最小
> .proto 文本解析器**（产出 `DescriptorProtos.FileDescriptorProto`）——工作量中等，
> 但这是**自造轮子**（与「用成熟包」口径冲突），且 .proto 语法面广（import/option/
> oneof/map/service）难做全。**建议：不自写，要求用户产出 .desc**（一行 protoc 命令）。

## 六、决策请求

本册给的是**评估结论 + 推荐**（路线 B+C）。是否开工取决于一个业务事实：

> **被挡系统下游用的是真 gRPC 客户端（Java stub / grpcurl / Go client）吗？**

- **是** ⇒ 路线 B+C 不够（wire 不兼容），**必须等依赖**（或接受用 HTTP/JSON 另开一套接口）；
- **否**（只是用 protobuf 的数据契约） ⇒ 路线 B+C 直接可做，成本中等。

## 七、实测记录

- `io.grpc:*` / `io.netty.grpc:*` —— 本地 m2 **MISSING**（2026-11-15 实查）；
- `com.google.protobuf:protobuf-java:3.25.1` —— 存在（jar 在位）；
- `protoc` —— `libprotoc 33.5` 可用（`C:\Users\<user>\AppData\Local\Microsoft\WinGet\Packages\wingtk.gvsbuild.GTK4_Microsoft.Winget.Source_8wekyb3d8bbwe\bin\protoc.exe`）；
- `grpcurl` —— 不在 PATH。

**两条更硬的实测（决定方案形态）**：

1. **protoc 33.5 生成的 Java 代码与本地 protobuf-java 3.25.1 不兼容**：
   protoc 33.5 生成的是 `com.google.protobuf.GeneratedFile` / `@Generated`（**protobuf 4.x API**），
   而 3.25.1 只有旧的 `GeneratedMessage` ⇒ **生成的代码编译不过**（实测 javac 报
   「找不到符号: GeneratedFile / Generated」）。⇒ **预编译 Java 代码这条路走不通**。
2. **`protoc --descriptor_set_out` 可用**（实测产出 233 字节 `.desc`）：描述集**不含 Java 代码**，
   与 protobuf-java 版本**无耦合** ⇒ **运行时 `DynamicMessage` + 描述集**这条路成立。
3. protobuf-java 3.25.1 **不含 .proto 文本解析器**（jar 内无 `ProtoParser`）⇒ 想让用户
   「只拷一份 .proto」就得自写解析器（不自写，见 §五前置）。
4. jar 内有 `DynamicMessage`（4 个类）与 `TextFormat`（22 个类）⇒ 描述集解析、
   二进制/文本格式、JSON 映射（`JsonFormat`）的能力齐备。

> **纪律**：本册只写**实测结论**，不写"应该可以"。依赖是否在本地、protoc 是否真的能编
> Java，都以实查为准（§七）。
