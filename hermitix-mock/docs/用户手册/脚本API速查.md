# 脚本 API 速查

> **读者**：写交易脚本的联调工程师（[用户手册](README.md)）。
> 交易脚本 = Groovy，只依赖 `contract` 两个接口（协议无关）+ 各协议的便捷方法。
> 本页是**索引型速查**：方法名 + 一句话语义；**行为细节以权威源为准**——
> `src/main/java/com/bb_docs/hermitix/mock/server/contract/` 与各协议分册。
> 三端（Java/Go/Rust）契约同构，跨端守卫见[testing](../开发手册/testing.md)。

## 一、request：全协议通用（`RequestContext`）

| 方法 | 语义 |
|---|---|
| `request.getPayload()` | 原始载荷字节数组（TCP 为 codec 解码后） |
| `request.getPayloadText()` | 载荷文本（UTF-8；二进制协议给空串时用 getPayload） |
| `request.getHeaders()` / `getHeader(name)` | 头部/元数据；key 不区分大小写；getHeader 取首个 |
| `request.getQueryParams()` / `getQueryParam(name)` | 查询参数（HTTP query / TCP 自定义） |
| `request.getPathParams()` / `getPathParam(name)` | 路径参数（HTTP `{param}` 模板） |
| `request.getClientIp()` | 客户端 IP |
| `request.getTimestamp()` | 请求时间戳（毫秒） |
| `request.getProtocol()` | 协议标识（`"http"` / `"tcp"` / …） |
| `request.setAttribute(key, v)` / `getAttribute(key[, 默认])` / `hasAttribute` / `removeAttribute` | 扩展属性（拦截器/脚本间传递） |

## 二、response：全协议通用（`ResponseContext`）

| 方法 | 语义 |
|---|---|
| `response.setPayload(bytes)` / `setPayloadText(text)` | 写响应载荷（文本按 UTF-8）；链式调用 |
| `response.setHeader(name, value)` / `setHeaders(map)` | 写响应头；保留头（如 Content-Length）由运行时自算，脚本设了也忽略 |
| `response.getStatusCode()` / `getBody()` | 读取（多用于断言/调试） |

## 三、会话存储（跨请求共享状态，M04）

同一交易组内多个请求共享的键值空间——**登录态、OTP、先签约后支付**等多步场景。
组隔离：会话跟组走，组热加载/卸载即清空，不跨组泄漏。

| 方法 | 语义 |
|---|---|
| `request.session.put(key, value)` | 写入并刷新过期倒计时（滑动过期）；容量满拒写返回 `false` |
| `request.session.get(key)` / `get(key, 默认值)` | 读取；过期键视为不存在（惰性删除） |
| `request.session.has(key)` / `remove(key)` | 判断 / 删除 |

```groovy
// 登录交易：签发 token 存会话
void execute(request, response) {
    def token = java.util.UUID.randomUUID().toString()
    request.session.put("token:" + request.getQueryParam("user"), token)
    response.json([code: 0, token: token])
}

// 业务交易：校验会话里的 token（两步联调的前提是第一步已跑过）
void execute(request, response) {
    if (!request.session.has("token:" + request.getQueryParam("user"))) {
        response.status(401).json([code: "SESS_001", msg: "会话不存在或已过期"])
        return
    }
    response.json([code: 0, msg: "ok"])
}
```

> TTL 由配置 `hermitix.<模式>.sessionTtlSeconds` 控制（默认 1800 秒，`<=0` = 不过期，改后需重启）。
> 容量上限每组 10000 条（超限拒写新键，日志一次性告警）；值为 null 等价「不存在」。
> 权威源：`mock/contract/SessionStore` 与 `mock/base/GroupSessionStore`。

## 四、文件存取（批量文件场景，M01）

以进程 `fileRoot`（配置 `hermitix.fileRoot`，缺省 `files/`）为根的受限读写——对账文件、
批量代发、监管报送等 T+1 批量场景。**典型组合：JOB 调度 + 脚本文件 API**（cron 触发生成/消费）；
文件空间进程内共享（A 组产出、B 组消费），路径逃逸（`..`/绝对路径）一律拒做。

| 方法 | 语义 |
|---|---|
| `request.files.write(path, text)` / `append(path, text)` | 写/追加（UTF-8，父目录自动建）；非法路径返回 `false` |
| `request.files.read(path)` | 读文本（UTF-8）；不存在返回 `null` |
| `request.files.list(dir)` / `exists(path)` / `delete(path)` | 列文件名 / 判断 / 删除 |

```groovy
// JOB 交易：每天 20:00 生成对账文件（transaction.yaml 配 cron: "0 0 20 * * ?"）
void execute(request, response) {
    def date = new Date().format("yyyyMMdd")
    request.files.write("recon/${date}.dat", "对账文件|商户=001|金额=1500.00\n")
}
```

## 五、协议特有方法

### HTTP（权威：[挡板运行时/01-HTTP挡板](../开发手册/设计方案/挡板运行时/01-HTTP挡板.md)）

| 侧 | 方法 | 语义 |
|---|---|---|
| request | `getUri()` / `getMethod()` / `getMethodName()` | 完整 URI / 方法枚举 / 方法名文本 |
| response | `status(int)` / `status(HttpResponseStatus)` | 设状态码（默认 200） |
| response | `json(obj)` / `text(s)` / `html(s)` / `xml(s)` | 一步设体 + Content-Type |

### TCP（权威：[挡板运行时/02-TCP挡板](../开发手册/设计方案/挡板运行时/02-TCP挡板.md)）

| 侧 | 方法 | 语义 |
|---|---|---|
| request | `getCmdId()` / `getRouteKey()` / `getPort()` | 命中本交易的路由键（按交易 yaml 的路由策略给） |
| response | `setPayload(bytes)` + `setStatusCode(int)` | 写回**同 codec 编码**的载荷 |
| 特殊 | ISO8583 | 应答域按 **fieldN 写 response headers**（非 payload），运行时负责组包——写法见分册 §编解码 |

### MQ（权威：[挡板运行时/03-MQ挡板](../开发手册/设计方案/挡板运行时/03-MQ挡板.md)）

| 侧 | 方法 | 语义 |
|---|---|---|
| request | `getDestination()` | 命中的目的地（SEND 路由精确匹配；订阅支持 `*`/`**` 通配） |
| response | `setPayload / setHeader / setStatusCode` | 客户端带 `reply-to` 头 → 应答回发；不带 → 发布给订阅者 |

### JOB（权威：[挡板运行时/04-JOB挡板](../开发手册/设计方案/挡板运行时/04-JOB挡板.md)）

无请求方——脚本自身实现对外动作（HTTP 调用 / 发消息 / 写文件）；
`println` 输出进控制台日志；执行失败自动重试到下个周期。

### 代理（权威：[挡板运行时/06-代理挡板](../开发手册/设计方案/挡板运行时/06-代理挡板.md)）

| 侧 | 方法 | 语义 |
|---|---|---|
| request（拦截阶段） | `setUpstream(Upstream.of(host, port))` | 指定下游——**必须全限定名** `com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream`（脚本无预设 import） |
| request（拦截阶段） | `setHeader(name, value)` | 加出站头 |
| response（观测阶段） | `getUpstreamStatus()` / `getUpstreamBodyText()` / `getUpstreamHeader(name)` / `isUpstreamOk()` | 读上游结果后改写客户端响应 |
| response | `setStatus(int)` / `setClientStatus(int)` | 改写状态（语义差异见分册 §两级上游） |
| 备注 | `setUpstream(null)` + `response.setStatus/setPayloadText` | 短路自答；**脚本抛错不影响转发** |

### WebSocket（M08）

`websocket: true` 交易：逐消息执行脚本（`getPayloadText()`=消息文本，`setPayloadText` 回推）；
**主动推送**：`request.wsBroadcast.broadcast(text)` 向本组全部 WS 会话扇出（返回送达数）、
`request.wsBroadcast.clientCount()` 观测连接数。边界：文本帧、同组、主动定时推送列 P2。
权威：[挡板运行时/01-HTTP挡板 §6.5](../开发手册/设计方案/挡板运行时/01-HTTP挡板.md)。

### SSE（M14）

`sse: true` 交易：GET 该 path 挂起长连接（`text/event-stream`，chunked 分帧），
**连接即订阅、连接上不执行脚本**。推送两条路（与 WebSocket 同构）：
`request.sseBroadcast.broadcast(text)` 组内扇出（返回送达数）、`request.sseBroadcast.clientCount()`
观测连接数；跨进程推走内部端点 `POST/GET /__sse/broadcast/{组}?text=...`（body 亦可）。
权威：[挡板运行时/01-HTTP挡板 §6.6](../开发手册/设计方案/挡板运行时/01-HTTP挡板.md)。

### 工具库（`request.tools`，见《平台公共/13》）

按**域**分组：`encode`（base64/hex/url）· `digest`（md5/sha1/sha256/hmacSha256/crc32）·
`crypto`（AES/RSA）· `sm`（国密 SM2/SM3/SM4，BouncyCastle）· `random`（digits/alnum/uuid/intBetween）·
`date`（now/timestamp/plusDays/parse）· `amount`（元↔分/金额大写/定长补零）· `mask`（卡号/手机/身份证/姓名）·
`str`（补位/截取/正则/替换）· `payload`（JSON↔XML/定长/**按域填充**/分隔符/KV）· `params`（CSV/JSON/YAML/Excel 参数化）·
`cache`（组级 TTL KV + 原子 incr）· `db`（HikariCP + JDBC；H2 需组 lib/ 自带——2026-11-18 起平台不再内置）· `redis`（可带口令/库号）·
`http`（出站 HTTP）· `tcp`（出站 TCP：发字节收字节，支持 4 字节大端长度头帧）。

```groovy
def serial = request.tools.random.digits(20)
def mac = request.tools.sm.sm3Hex("a=1")
def row = request.tools.params.csv("cards.csv").next()   // 轮转取样，并发不重行
request.tools.cache.put("idem:" + serial, "1", 60)
def db = request.tools.db("jdbc:h2:mem:demo")   // H2 需放组 lib/（2026-11-18 起平台不再内置）；其他驱动同
def rows = db.query("select * from account where acct = ?", row.acct)
// 按域填充：账号左补零、户名右补空格（逐域不同）
def fixed = request.tools.payload.jsonToFixedByField('{"acct":"6222","name":"张三"}', "acct:8:0;name:6")
// 出站 TCP（银行前置的裸 TCP 接口）
def resp = request.tools.tcp.sendText("10.0.0.1", 9000, "REQ", 128, 5000)
```

Lua 侧同能力走**扁平全局函数** `tools:xxx(...)`（`tools:digits(20)` / `tools:sm3Hex(..)` /
`tools:csvField(path,row,field)` / `tools:tcpSend(host,port,payload,len)` 等，只收 String/number
——复杂能力 Groovy 优先）。
权威：[平台公共/13-脚本工具库](../开发手册/设计方案/平台公共/13-脚本工具库.md)。

### Lua 脚本（M13：`scriptType: lua`，与 Groovy 并存）

`scriptType: lua` 一锤定音（缺省 `groovy`，**存量零改动**）。Lua 侧无需 request/response
参数，能力经**全局函数**（冒号调用）取用；入口 `main.lua` 的 `entry` 函数：

| 函数 | 说明 |
|---|---|
| `api:hquery(name)` / `api:hheader(name)` | 查询参数/请求头首值；无则 `nil` |
| `api:hbody()` / `api:hpath(name)` | 请求体文本 / HTTP 模板路径参数 |
| `api:htext(t)` / `api:hjson(jsonText)` | 文本 / JSON 响应（JSON 经 `json.encode(table)`） |
| `api:hstatus(code)` / `api:hout(k, v)` | 状态码 / 响应头 |

```lua
function execute()
  local name = api:hquery("name")
  api:hout("X-Source", "lua")
  api:htext("你好, " .. (name or "陌生人"))
end
```

边界：Lua 侧无沙箱；死循环无指令钩子（同 Groovy，L-4）；`json.encode` 简化版。
样例见 [样例库 §13](样例库.md)，设计口径见 [平台公共/02 §5](../开发手册/设计方案/平台公共/02-运行时骨架与脚本引擎.md)。

### SWIFT MT（权威：[挡板运行时/02-TCP挡板](../开发手册/设计方案/挡板运行时/02-TCP挡板.md) §3.3，M02）

`codec.type: swift-mt` 下 headers 即契约：`messageType`（I103→103）、`sender`/`receiver`、
`field20`/`field32A`...（`:TAG:` 字段，续行以 `\n` 连接）、`fieldOrder`（保序，脚本可覆盖自定义重建顺序）。

### WAR

无脚本——`wars/` 目录放 war 包即自动部署（[挡板运行时/05-WAR挡板](../开发手册/设计方案/挡板运行时/05-WAR挡板.md)）。

## 五、怎么验证我写的脚本对不对

- **本地跑**：`hutil build test` 内置校验器测试；或直接投放看日志（`处理组 zip` / `注册交易路由`）。
- **校验三档**：`hermitix.scriptValidation` = `strict`（默认拒载）/ `warn` / `off`——红线三条（语法 / 死循环 / 危险调用）见[快速开始 §4](快速开始.md)。
- **快速判断「为什么没生效」**：[快速开始 §7](快速开始.md) 按日志关键行定位。
