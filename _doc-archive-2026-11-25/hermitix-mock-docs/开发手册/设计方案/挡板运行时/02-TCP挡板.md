# 挡板运行时 · 02 TCP 挡板

> **读者**：**挡板开发者**、**使用者 / 联调**
> 代码：`mock/tcp/`（运行时最重模块）
> 上游：《平台公共/02-运行时骨架与脚本引擎》

---

## 1. 职责定位

多端口长连接二进制/文本协议挡板：**银行核心报文格式**（固定头/ISO8583/ISO20022 等）解码 → 路由到交易脚本 → 按协议编码应答。编解码器与路由策略均**可插拔**。

## 2. 多端口动态模型（与单端口协议的最大差异）

```
Starter implements EndpointListener
  扫描发现交易组 → onEndpointsChanged(全量快照)
  → diff:  新端口 → 按 codec 配置建 TcpServerBootstrap 异步启动
           codec 配置变 → 关旧端口重启
           端口消失 → 关闭
  → manualStoppedPorts 集合: 手动停的端口不被热扫描拉起
线程模型:  boss 2 / worker 8 由 Starter 持有，【所有端口共享】一组
Bootstrap: 每端口一个实例；端口专属编解码器（CodecFactory.create(codecType, codecConfig)）
Starter:   无单例 bootstrap（唯一多端口协议），createBootstrap 仅启动引擎扫描后 join 保活
```

## 3. 编解码架构（codec 包）

统一接口：

```java
TcpProtocolDecoder.decode(ctx, ByteBuf) → DecodeResult
    DecodeResult = headers(Map<String,List<String>>) + payload(byte[]) + 三态
                  success(h,p) / needMoreData() / error(msg)
TcpProtocolEncoder.encode(ctx, ResponseContext, ByteBuf)
```

**解码适配器**（`TcpProtocolDecoderAdapter`）继承 Netty `ByteToMessageDecoder` **累积字节**——半包自动拼接、粘包循环解帧；`EncoderAdapter` 负责响应编码写回。

### 3.1 八种编解码器（CodecFactory；代码名单见 `CodecFactory` switch——六种是历史称呼，`swift-mt`/`modbus-tcp` 后补）

| 类型 | 报文格式 | 关键配置 | 解析深度 |
|------|----------|----------|----------|
| `fixed-header`（默认）| Magic(2B=0xAA55)+Ver(1B)+MsgType(1B)+Length(4B BE)+Body | maxBodyLength | headers: magic/version/msgType/**cmdId(别名)**/length；Magic 丢失逐字节找下一 Magic 恢复；响应 MsgType 取响应头 msgType（其次 cmdId）低 8 位、未给则 0 |
| `length-prefixed` | Length(N)+Body | lengthFieldLength(1/2/4)、lengthIncludesHeader | 仅分帧 |
| `delimiter` | 文本+分隔符 | delimiter(默认\n)、stripDelimiter | 仅分帧 |
| `iso8583-raw` | Length(2B)+TPDU(2B)+Body 透传 | lengthBias（银联常见 +2）| headers: length/tpdu(HEX)；编码 TPDU 默认 0x0000，可由响应头指定 |
| `iso8583` | 4B头+msgType(4 ASCII)+位图(8/16B)+域数据 | lengthBias、**fields**（M06 域表整表替换）| **域级解析**：域规格表可配（缺省内置银联表；域2…128，n/a/b 定长/LLVAR/LLLVAR）；headers 输出 tpdu/msgType/bitmap/fieldN；**编码从响应 headers 重建**（msgType 默认 0110；fieldN→位图+域重建；未定义域跳过）|
| `iso20022` | Length(N)+XML 透传 | lengthFieldLength(2/4) | 分帧 + 从 XML 根元素提取 `messageType` header |
| `swift-mt` | 长度前缀(2/4B)+`{1:}{2:}{4:}` 块结构 FIN 报文 | lengthFieldLength(2/4)、validate（入站 MT103/202/940/950/101/300 核心集字段校验，缺省开）| headers: basicHeader/appHeader/messageType(I103→103)/direction/sender/receiver/fieldOrder/fieldN（续行 \n 连接）；编码由响应头重建（缺 fieldN 报错；basicHeader/appHeader 缺省合成 UNKN 地址）；结构非法**明确失败**（T-6 语义）|
| `modbus-tcp` | MBAP：Transaction(2)+Protocol(2)=0+Length(2)+Unit(1)+PDU | maxBodyLength | **工业（M12 + fc 扩展）**：功能码子集 **1/2（读线圈/离散输入，bit-packed LSB first）/ 3/4（读寄存器）/ 5/6（写单，回显）/ 15/16（写多）**——headers 输出 transactionId/unitId/fc/address/quantity/values（十进制逗号分隔；**线圈为 0/1**）；payload=PDU 原始字节；encode 两档（脚本 setPayload 直写 PDU / **便捷组装** fc+address+values）；异常应答（0x83/0x90）与其它功能码走直写；协议标识非 0/长度非法明确失败 |

### 3.2 ISO8583 域级机制（银行对接核心）

```
解码: 位图(8/16B) → 逐位判断域存在 → 按 域规格表 读定长/LLVAR/LLLVAR
      → headers["field11"]="..."  payload = 去头后的完整报文体
编码: 脚本 response.setHeader("field39", "00") 等按域写
      → 编码器重建位图 + 域数据；msgType/tpdu 可由头覆盖
注意: iso8583 脚本【按 fieldN 写 headers】而非直接写 payload —— 与 raw 模式语义不同（易踩坑）
```

**域表配置化（M06）**：`codec.config.fields` **整表替换**域规格（缺省内置银联表）——
银联/收单/自建变体各配各的域集；配置非法（type 非法/域号越界/定长缺长度）建 codec 时**抛错**（fail-fast，
不静默回落默认表——错位解析比拒绝启动糟）。**注意是替换不是合并**：只配部分域时，默认表的其它域即不存在：

```yaml
codec:
  type: iso8583
  config:
    fields:
      2:  {type: n, varLen: 2}      # type: n=数字 b=二进制(HEX 写作 HEX 字符串) a=字母
      3:  {type: n, fixedLen: 6}    # 定长（varLen 缺省 0）
      39: {type: a, fixedLen: 2}
      55: {type: b, varLen: 3}      # LLLVAR，二进制域按字节数计长、值用 HEX
```

**声明式字段级响应（M09）**：「响应=请求域的简单函数」的 8583 交易**不写脚本**，`response:` 节按域声明
（与 HTTP 的声明式对称；**仅 iso8583**——其它 codec 配了拒绝注册）；模板 `${<请求头名>}` 取请求域，
取不到置空串；字面与占位可混排。渲染结果交 iso8583 编码器重建位图与域（与脚本写 fieldN 同一条路径），
**定长域长度不符仍会被编码期拒绝**——模板产出必须满足域规格：

```yaml
# codec.type: iso8583（fields 见上）
response:
  msgType: "0110"
  tpdu: "0001"
  field39: "00"
  field37: "${field37}"      # echo 请求域
  field38: "AB${field11}"    # 字面量与占位混排（产出须等于定长）
```

> 适用性边界（M05 交互）：故障注入的 `disconnect` 对声明式照常生效（写回前判定）；
> 但 `garbage`/`partial` 是 **payload 级破坏**，对 iso8583（响应由 headers 重建、payload 为空）**不适用**——
> 需要 8583 异常分支请用 disconnect 或脚本内自造。


## 4. 路由架构（route 包）

`RouteStrategy.match(RequestContext, engine) → MatchResult`，`RouteStrategyFactory` 支持别名：

| 策略 | 别名 | 逻辑 |
|------|------|------|
| `CmdIdRouteStrategy` | cmd-id / message-type | headers.cmdId（fallback msgType）→ engine.matchByCmdId |
| `PortRouteStrategy` | port | `portMapping{port→group}`（端口→组映射，可配置注入）；命中取**该组第一个交易** |
| `ConnectionRouteStrategy` | session | 连接 ID→Transaction 绑定表；首包按 routeKey header 绑定、后续复用；`bindConnection` 支持握手后手动改绑；连接关闭自动清理 |
| `CompositeRouteStrategy` | chain | 顺序链首个命中返回；单策略异常吞掉继续。**默认链：cmdId → connection** |

配置：`hermitix.tcpServer.route.strategy`（默认 `port`；多组多端口场景用 port + EndpointListener 驱动）。

## 5. 交易声明与脚本上下文

### transaction.yaml（TCP 字段）

```yaml
main: main.groovy
entry: execute
cmdId: 100              # cmdId 路由标识
routeKey: handshake     # 连接路由首包标识
port: 10001             # 本组监听端口
codec:                  # 【组维度】取组内第一个声明的交易
  type: iso8583
  config: { lengthBias: 2 }
```

冲突检测三维：cmdId / routeKey / port（`isRouteConflict`）。

### 脚本上下文

```groovy
void execute(TcpRequestContext request, TcpResponseContext response) {
    def cmdId = request.getHeader("cmdId")
    def f11   = request.getHeader("field11")        // ISO8583 域
    response.setHeader("field39", "00")             // 按域写应答
    response.setPayloadText("...")
}
```

TcpRequestContext：payload bytes + headers + attributes（connectionId/localPort/channel 经 attribute 注入）+ getPayloadText。
TcpResponseContext：setPayload/setHeader/getResponseBytes（statusCode 存在但编码器不消费）。

## 6. 执行链路

```
channelRead: ByteBuf → DecoderAdapter → TcpRequestContext
  → routeStrategy.match → null 则回写 "ERROR: No transaction mapped"
  → transaction.execute(req, resp)
  → writeAndFlush → EncoderAdapter 序列化
  异常 → 回写 "ERROR: {msg}" 文本
```

## 7. 测试

| 测试类 | 覆盖 |
|--------|------|
| TcpCodecTest | FixedHeader/LengthPrefixed/Delimiter 编解码（EmbeddedChannel）|
| BankCodecTest | Iso8583Raw / Iso8583（位图+域）/ Iso20022 单测 |
| TcpPipelineTest | 编解码→路由→脚本→编码全链（EmbeddedChannel）+ 组合路由 |
| TcpRouteTest | cmdId 路由（样例 pack.zip/echo.zip）|
| TcpCmdIdRoutingIntegrationTest | 真实端口 + 组内多交易按 cmdId 各自命中 |
| TcpIntegrationTest | 真实端口+Netty 客户端：固定头→端口路由→脚本→响应；多端口共享线程组 |
| 路由单测 | CmdIdRouteStrategyTest / PortRouteStrategyTest / ConnectionRouteLifecycleTest / RouteStrategyFactoryTest |
| 引擎单测 | TcpEngineMatchTest / TcpEngineCodecParseTest / TcpRouteConflictTest / TcpCmdIdConflictTest / TcpEndpointCodecTest / EngineEndpointNotifyTest |
| 启动器 | TcpServerStarterTest / TcpServerStarterIntegrationTest（端点增删、手动停/启）|

## 8. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|------|------|------|--------|
| T-1 | ~~端口路由命中的交易不确定（无序 Map 取「第一个」）~~ **已解决** | — | 端口路由按交易名序取最小者（确定）；组内多交易时告警一次——端口路由本该一对一，多交易请用 cmdId/routeKey 策略（`PortRouteStrategy`）。**2026-11-07 核实三端一致**：Go `Server.Sync` / Rust `Server::sync` 也补了同款一次性告警 | — |
| T-2 | ~~组内多交易 codec 不一致时随机决定端口用哪套~~ **已解决** | — | 端口/编解码器按**名字序**取（确定性），不一致时告警一次（引擎 `notifyEndpointChange`）。**2026-11-07 核实三端一致**：Java `notifyEndpointChange` / Go `Endpoints` / Rust `endpoints` 都按名字序取 + 告警一次（此前 Go/Rust 只静默取一、无告警） | — |
| T-3 | ~~响应 MsgType 恒为 0，应答头与请求不对应~~ **已解决** | — | 响应头 `msgType`（次选 `cmdId`）低 8 位；未给或非法则 0，脚本可控（`FixedHeaderCodec`） | — |
| T-5 | iso8583 编码语义依赖 headers 而非 payload | 脚本写法与 raw 不同、易踩坑 | 文档已标；IDE 模板按类型生成 | 文档化 |
| T-6 | ~~iso8583 未定义域把剩余字节整段塞入并静默吞后续域~~ **已解决** | — | 未定义域无法定界 → **明确失败**（抛出带域号与剩余字节数），不再伪装成正常解析（`Iso8583Codec`） | — |