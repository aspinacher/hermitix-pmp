# 挡板运行时 · 01 HTTP 挡板

> **读者**：**挡板开发者**、**使用者 / 联调**
> 代码：`mock/http/`+ `mock/engine/http/`
> 上游：《平台公共/02-运行时骨架与脚本引擎》

---

## 1. 职责定位

单端口 REST mock 挡板：`method + path` 路由到 Groovy 脚本。**被测系统用 HTTP 调挡板，挡板以脚本构造的 JSON/XML 应答**。

## 2. 进程与配置

| 项 | 值 |
|----|-----|
| 启动 | `--mode=httpServer`（profile：application-httpServer.yaml）|
| 端口 | `hermitix.httpServer.port`，默认 **11000**（env `HERMITIX_HTTP_PORT`）|
| 线程 | boss 2 / worker 8（自持线程组，单实例服务）|
| 聚合上限 | maxContentLength 默认 10MB |
| 脚本根 | scripts/httpServer（zip 投放）|

## 3. 请求处理链路

```
FullHttpRequest
  → HttpObjectAggregator(10MB)
  → HttpServerHandler.channelRead0
      ├─ QueryStringDecoder 分离 path / query
      ├─ engine.matchTransaction(path, method)     ← null 则 404 JSON
      ├─ buildRequestContext: headers(多值) + UTF-8 body + pathParams + clientIp
      ├─ transaction.execute(request, response)    ← 脚本构造应答
      └─ sendResponse: 原样写出脚本给的响应字节；Content-Type 与脚本设的头透传（长度/连接由服务端掌管）；Keep-Alive 按请求
  异常 → 500 JSON
```

## 4. 路由设计（transaction.yaml 的 method + path）

三种 path 写法**自动识别**（`HttpTransaction` 构造时预编译）：

| 写法 | 识别规则 | 编译结果 |
|------|----------|----------|
| 模板 `/api/users/{id}` | `{param}` 标识符花括号 | `(?<id>[^/]+)` 命名捕获组，锚定 `^...$` |
| 显式正则 `^/api/\d+$` | 以 `^` 开头或 `$` 结尾 | 原样 |
| 自动正则 | 含元字符 `\ | + [ ( ?` 或非标识符花括号（如 `{2,3}`）| 按正则处理并自动补锚点 |

**命名捕获组** `(?<name>...)` 自动提取为 pathParams → 脚本 `request.getPathParam("name")`。
**优先级**：**确定性**——字面 > 模板 > 正则；同类别内更长路径优先，末位按 路径 / 组名 / 交易名 字典序兜底。

## 5. 交易声明与脚本上下文

### transaction.yaml

```yaml
method: GET
path: /api/users/{id}     # 三种写法见 §4
main: main.groovy
entry: execute             # 可空 = 顶层 run
```

### 交易声明的通用键（`main` / `entry` / `scriptType` / `response` / `fault`）

- `main` + `entry`：Groovy 脚本入口（缺省 `run()` 顶层）
- **`scriptType`（M13）**：`groovy`（缺省，**存量交易零改动**）/ `lua`——
  Lua 交易见《平台公共/02》§5 与 [用户手册/样例库 §13](../../../用户手册/样例库.md)；
  能力经**全局函数** `api:hquery/hbody/htext/hjson/...`（冒号调用）取用，
  ThreadLocal 绑定当前请求（finally clear 防串号）
- `response` / `line`：声明式响应（无脚本，互斥）
- `fault`：故障注入（M05）

### 脚本上下文（HttpRequestContext / HttpResponseContext）

```groovy
void execute(HttpRequestContext request, HttpResponseContext response) {
    def id  = request.getPathParam("id")          // 模板参数
    def q   = request.getQueryParam("verbose")     // 查询参数
    def body = request.getBody()                   // 请求体文本
    response.status(200).json([code: 0, data: [id: id]])
}
```

ResponseContext 链式 API：`status(int|HttpResponseStatus) / setHeader / body(String) / setPayload(bytes) / setPayloadText / json(obj) / text / html / xml`。默认头 `Content-Type: application/json; charset=utf-8` + `Server: Hermitix-HTTP-Server`。

## 6. 测试

| 测试类 | 覆盖 |
|--------|------|
| HttpRegexRoutingTest | 模板/显式正则/自动正则识别、命名捕获组提取（引擎层，不编译脚本）|
| HttpGroovyScriptEngineIsolationTest | 组类加载隔离：组私有 jar 不泄漏、_common 共享可见 |
| HttpWebSocketTest | WebSocket 交易（M08）：握手/逐消息/会话联动/426/非 ws 不受影响 |
| WsBroadcastBridgeTest | 跨进程事件总线（M08 收尾）：POST /__ws/broadcast/{组} → 另一条连接（模拟 jobServer/curl）推送 → 该组 WS 客户端收到；组不存在 delivered=0 仍 200 |
| SseBroadcastTest | SSE 交易与主动推送（M14）：注册位（sse/websocket/response 互斥判定）、响应头 chunked、脚本 request.sseBroadcast 扇出、POST /__sse/broadcast/{组} 内部端点、断连摘除、组重建清表 |

## 6.5 WebSocket 交易（M08）

交易声明 `websocket: true`（method/path 照常声明）——客户端对该 path 发起 **WS 升级**即进入会话：

```yaml
method: GET
path: /ws/quotes
websocket: true
main: main.groovy
entry: execute
```

**逐消息语义**：每条客户端文本帧执行一次脚本——`request.getPayloadText()` 为消息文本，
`response.setPayloadText(...)` 以文本帧回推；升级时的查询参数/请求头随会话带入；
**与 M04 会话联动**（同一连接内跨消息可见，可做订阅计数等状态）。走与 HTTP 相同的
业务池/超时/指标（升级与每条消息各记一次）。

- 普通（非 Upgrade）请求打 ws 交易 ⇒ **426 Upgrade Required**（语义清晰，不静默当 HTTP 处理）
- `websocket` 与声明式 `response:` 互斥（WS 的响应是逐消息的）——同配则忽略 response 节
- **主动推送（组内扇出，M08 补完）**：脚本经 `request.wsBroadcast.broadcast(text)` 向**本交易组**
  建立的所有 WS 会话广播文本帧（返回送达数；`clientCount()` 观测连接数）——
  典型用法：客户端 A 发「订阅」，脚本扇出给本组其它会话（B 收到）。
  组热加载/卸载即清表（既有连接不关闭，由连接自身生命周期管理）
- **跨进程事件总线（M08 收尾）**：`POST/GET /__ws/broadcast/{组}?text=...`（body 亦可）——
  **内部端点**（早于路由表匹配），把消息扇出给该交易组当前 WS 会话，回
  `{"group":..,"delivered":N,"length":..}`。
  典型形态：**jobServer 的 JOB 脚本**定时算出行情 → Groovy stdlib/curl POST 本端点 →
  订阅该组的 WS 客户端收到。**边界**：内部端点无鉴权（同机/内网联调定位）；
  组不存在或无客户端 ⇒ `delivered:0` 仍回 200（「没人在听」不是发送方错误）
- 其余边界：文本帧；二进制帧忽略；wss 需前置 TLS 终结（代理/网关）
- 断连清理：连接关闭即从注册表摘除（主动推送不再发给该连接）

## 6.6 SSE 交易（M14）

交易声明 `sse: true`（method/path 照常声明）——客户端（EventSource）对该 path 发起
普通 **GET** 即挂起长连接（非请求-响应语义，**连接上不执行脚本**——连接即订阅）：

```yaml
method: GET
path: /sse/quotes
sse: true
main: main.groovy        # 连接本身不跑脚本；main/entry 仅为注册位完整（推送走另外两条路）
entry: execute
```

**响应与分帧**：200 + `text/event-stream; charset=utf-8` + `Cache-Control: no-cache`，
**显式 `Transfer-Encoding: chunked`**（无 Content-Length 的长连接必选分帧）；每条事件以
chunk 写出（编码器补长度头），帧格式 `data: <文本>\n\n`（心跳为注释行 `: ping\n\n`，
EventSource 客户端不显示但保活）。

- **注册位互斥规则**：`sse` 与 `websocket` 同配 → **websocket 赢**（两种长连接语义，
  日志 WARN 后忽略 sse）；`sse` 与声明式 `response:` 同配 → **sse 赢**（忽略 response 节）
- **主动推送（组内扇出）**：脚本 `request.sseBroadcast.broadcast(text)` 向本交易组全部
  SSE 连接推 `data: text` 帧（返回送达数；`clientCount()` 观测连接数）——与 M08 的
  `request.wsBroadcast` 完全同构（组内闭环、组重建清表、连接不关）
- **跨进程事件总线**：`POST/GET /__sse/broadcast/{组}?text=...`（body 亦可）——内部端点
  （早于路由表匹配），回 `{"group":..,"delivered":N,"length":..}`；无鉴权；组不存在或无连接
  ⇒ `delivered:0` 仍回 200。典型形态：jobServer 的 JOB 脚本定时 POST 本端点（用法同
  [样例库 §14](../../../用户手册/样例库.md)）
- **指标**：连接建立记一次（组, 交易）；后续事件不计（长连接无请求边界）
- **客户端零依赖**：浏览器 EventSource / curl -N 即收；不需要 WS 升级协商
- h2c（HTTP/2）单独列片（M15），本片只做 HTTP/1.1 明文 SSE

## 7. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|------|------|------|--------|
| H-3 | ~~matchTransaction 线性遍历~~ **已解决** | — | 已建两张索引：字面精确表 + 模板/正则有序列（热扫描后重建，见《平台公共/02》§3.2） | — |
