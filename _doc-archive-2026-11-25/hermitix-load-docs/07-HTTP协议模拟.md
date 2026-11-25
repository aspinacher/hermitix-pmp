# HTTP 协议模拟方式设计（纯接口 / 浏览器）

> 状态：v1.0（2026-11-09）

## 1. 为什么必须区分两种模式

同一个 HTTP 目标，纯接口压测与浏览器压测测出来的**根本不是同一条曲线**：

| 差异点 | 浏览器真实行为 | 纯接口压测 |
|---|---|---|
| 单页请求数 | 一个 HTML 触发 CSS/JS/图片/字体/XHR 数十个子请求 | 脚本写几个就发几个 |
| 并行度 | 同域名 6 并发连接，跨域另算 | 看脚本 |
| 请求顺序 | 受资源依赖与优先级约束 | 完全按脚本顺序 |
| 服务端视角 | TLS 指纹、Header 顺序、HTTP/2 伪头全是浏览器特征 | Go 默认指纹，一眼识别 |

后果：**用纯接口压一个前端页，得出的 TPS 与"能支撑多少真实用户"没有换算关系**。
服务端的 SSL offload、WAF、限流组件很多是按浏览器指纹配置的，
用非浏览器客户端压，可能测出 5000 QPS 很好，真实用户进来却被 WAF 挡住。

所以两种模式不是"配置项多一个"，而是**两种不同的负载模型**。

## 2. 总体设计

```
                       ┌─────────────────────────────┐
                       │  api.Http(step, req)        │  ← 脚本写法不变
                       └──────────────┬──────────────┘
                                      ▼
                       ┌─────────────────────────────┐
                       │  ProtocolDriver（可插拔）     │
                       └───┬──────────┬──────────┬────┘
                           ▼          ▼          ▼
                      ApiDriver  BrowserDriver  (扩展: H2C/WebSocket/自定义)
                      (纯接口)    (浏览器模拟)
```

`api.Http` 的签名与用法**完全不变**。差异全部收敛在 driver 内部，
脚本与上层 pipeline 都无感知——这是为了不把复杂度泄漏给脚本作者。

## 3. 纯接口模式（ApiDriver）

即当前 `internal/httpclient` 的行为，定位是**压服务端容量**：

- 只发脚本明确写的那几个请求；
- 不做子资源展开、不执行 JS；
- 连接池按 host 分，keep-alive 复用；
- 每用户 Cookie 隔离（已有）。

适用：接口性能基线、容量规划、长稳压测。

**这一档不需要改**，现有实现就是它。

## 4. 浏览器模式（BrowserDriver）

目标：让服务端认为对面是真实浏览器。

### 4.1 明确不做的

**不做无头浏览器（chromedp / playwright）。** 理由：

1. 一个 Chrome 实例 100~300MB 内存 + 一个 CPU 核，**16 个虚拟用户就能吃掉一台机器**；
2. 页面渲染耗时（几十到几百 ms）完全淹没掉真正的服务端 RT，
   指标失去意义；
3. 启动、崩溃恢复、版本管理的运维成本极高。

结论：浏览器模拟要做到"**行为像**"与"**网络特征像**"，不是"真的跑一个浏览器"。

### 4.2 BrowserDriver 的六层实现

按投入产出比排序，前四层是性价比核心：

#### L1 静态资源展开（必做，收益最大）

收到 HTML 后解析出子资源并**并发**请求：

```
GET /page  ──▶ 200 <html>
                 ├── <link rel=stylesheet>  ──▶ GET /app.css
                 ├── <script src>           ──▶ GET /app.js
                 ├── <img src>              ──▶ GET /logo.png
                 ├── <img srcset/srcset>    ──▶ 多规格
                 └── <link rel=preload>     ──▶ GET /font.woff2
```

- 同域名并发上限 6（Chrome 的默认值），跨域另算；
- 子资源请求可配置是否计入 TPS（默认计入——它们对服务端就是真实负载）；
- 每个子资源是一个独立 step，在报表里与父请求并列展示。

#### L2 请求头与顺序模拟（必做）

标准库 `net/http` 会把 header 按字母序发，浏览器不是。
固定一套与 Chrome 一致的顺序与值：

```
Host, Connection, Content-Length(仅 POST), sec-ch-ua, sec-ch-ua-mobile,
sec-ch-ua-full-version, sec-ch-ua-arch, sec-ch-ua-platform,
sec-ch-ua-platform-version, Upgrade-Insecure-Requests, User-Agent,
Accept, Accept-Encoding, Accept-Language, Sec-Fetch-Site,
Sec-Fetch-Mode, Sec-Fetch-User, Sec-Fetch-Dest
```

`sec-ch-ua-*` 是 Chrome 的 Client Hints，服务端常用它做指纹判断。
`Sec-Fetch-*` 描述请求来源（文档/脚本/图片），缺了它很容易被识别为脚本。

同时**必须允许关闭 HTTP/2、禁用压缩协商差异、固定 Accept-Language**，
否则高并发下 UA 全都一样，反过也是一种可识别特征（见 §6）。

#### L3 TLS 指纹伪装（重要，依赖受限）

Go 的 `crypto/tls` 产生的 ClientHello 与 Chrome 明显不同
（cipher suite 列表、扩展顺序、ALPN）。

服务端（或中间的 WAF/反爬）检测 JA3 指纹即可识别。
正确解法是用 uTLS 按 Chrome 的 ClientHello 逐字节构造握手。

**当前环境限制**：`github.com/ref-net/utls` 拉不下来（网络受限）。
因此设计为**可插拔 driver**：

- 默认不依赖 utls，用标准库，并在文档中明确"未伪装 TLS 指纹"；
- 环境具备该依赖时，实现 `TLSDriver` 接口切换到 utls，一行配置开启。

不做"自己手搓 ClientHello"——那等于复刻 utls，维护成本不划算且容易错。

#### L4 Cookie / Storage / 登录态延续（必做）

- Cookie 按用户隔离（已有）；
- `localStorage` / `sessionStorage` 模拟：脚本可读写，刷新后按用户保留；
- `document.cookie` 语义：同源才可见。

#### L5 异步资源（XHR / fetch）与执行时机（选做）

- 解析 HTML 中的内联 JS 找 `fetch/XHR` 调用——**不执行 JS**，
  只用正则/AST 轻量提取 URL 模板，按页面生命周期打点；
- 或由脚本显式声明"这是首屏阻塞资源 / 这是异步资源"，
  driver 按其优先级与依赖关系调度。

L5 的定位是尽力而为：真实页面的异步请求依赖 JS 执行结果，
脚本不跑 JS 就拿不到部分 URL。所以这里不承诺 100% 覆盖，需在文档中说明。

#### L6 WebSocket / SSE / 长连接（后置）

需要单独 driver，一期不做。

### 4.3 资源依赖与瀑布流调度

L1 展开的子资源不应同时全部打出，否则就不是浏览器行为了。
按 Chrome 的优先级分层：

| 优先级 | 资源 | 说明 |
|---|---|---|
| Highest | 首屏 HTML、阻塞 CSS | 阻塞渲染 |
| High | 同步 script | 阻塞解析 |
| Medium | 异步 script、字体 | `defer`/`async` |
| Low | 图片 | 不阻塞渲染，按可见区域懒加载 |

driver 内部维护一个有界并发（默认 6）的调度器，
按优先级与依赖顺序放出子资源。脚本不感知这层，报表里每个子资源仍是一条记录。

## 5. 场景配置

```yaml
script:
  type: lua
  path: scripts/page.lua

protocol:
  mode: browser          # api | browser
  browser:
    profile: chrome-128-win  # 内置 profile，决定 header 顺序 / sec-ch-ua / UA
    # 也可自定义
    userAgent: "Mozilla/5.0 ..."
    extraHeaders:
      X-Trace-Id: "abc"

    # 子资源
    subresources: true       # 解析 HTML 并发拉起子资源
    maxConnsPerHost: 6       # Chrome 默认值
    followCssImports: true   # CSS 里的 @import / url()
    lazyImages: false        # true 则跳过 below-the-fold 图片

    # 缓存模拟（重要，见 §6）
    cache:
      mode: cold             # cold（每次清空） | warm（跨迭代复用） | mixed
      warmRatio: 30          # mixed 模式：30% 请求带 If-None-Match / If-Modified-Since

    # 指纹
    tls:
      impersonate: false     # 需要 utls 依赖；当前环境不可用，默认 false
      ja3: ""                # 自定义 JA3 指纹串（impersonate 为 false 时忽略）

    # 时序
    thinkBeforeSubresourcesMs: 0   # 主文档与子资源间的间隙
```

`mode: api` 时全部 browser 配置忽略。

## 6. 真实感的三个反直觉要点

这三条是容易做错、且做错会让"真实模拟"变成"更容易被识别"的地方。

### 6.1 完全一致的 UA 反而是破绽

200 个虚拟用户 UA 一字不差、无任何抖动，本身就是脚本特征。
`profile` 内置多套 UA 与平台组合，按用户分配（非随机每请求）——
一个用户在一次会话内保持同一个身份，但 200 个用户覆盖多个版本/平台。

### 6.2 缓存行为对 CDN 命中率影响巨大

`cold`（每次清缓存）与 `warm`（带条件请求）压出来的 CDN 命中曲线完全不同。
如果目标是评估真实用户体感，**必须配 `mixed`**——真实用户里绝大部分是回访流量。
全 cold 等于在测"双十一零点第一波"，不是日常。

### 6.3 think time 要放在子资源之间，而不只是页面之间

只在页面级 `api.think()` 会让子资源全部瞬时打出，形成明显的突发尖峰。
浏览器模式下 `thinkBeforeSubresourcesMs` 提供页面内的节奏控制。

## 7. 纯接口模式与浏览器模式的取舍

| | 纯接口（api） | 浏览器（browser） |
|---|---|---|
| 测的是什么 | 服务端接口容量 | 前端页整体承载能力 |
| 单页面请求数 | 1~N（脚本定） | 数十（自动展开） |
| 资源开销/用户 | 几 KB | 几十 KB（含资源缓存） |
| 能否识别为脚本 | 容易 | 较难（若无 TLS 伪装仍可能） |
| 指标可解释性 | 高（RT 干净） | 中（含资源加载与渲染等待） |
| 适用 | 容量规划、长稳、瓶颈定位 | 容量评估、CDN 策略、全链路验证 |

**建议默认纯接口**，因为它的指标更干净、结论更可复现；
需要评估真实用户体感时切浏览器模式，并在报告中说明"含子资源与缓存效应"。

## 8. 分期

| 阶段 | 内容 |
|---|---|
| M1 | `ProtocolDriver` 接口抽象；`ApiDriver` 即现有实现 |
| M4-a | `BrowserDriver` L1+L2+L4：静态资源展开、浏览器 header 顺序、Cookie/Storage |
| M4-b | L3 TLS 指纹（依赖 utls 可用时）、L5 异步资源、§6 的三个真实感要点 |
| M5 | WebSocket / SSE、`profile` 扩展为用户可配置 |

## 9. 待确认

| 项 | 决策 |
|---|---|
| 子资源是否计入 TPS | 默认计入（服务端视角是真实负载），报表单列 |
| CSS `@import` 递归展开 | 默认一层，防循环 |
| 是否需要 JS 执行 | 不做（无头浏览器成本不可接受），用 L5 的轻量提取兜底 |
| TLS 指纹伪装依赖 | 需确认部署环境能否拉取 utls；不能则文档明示"未伪装" |
