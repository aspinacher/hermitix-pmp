# 多语言重构 · 08 Go 与 Rust 挡板实现方案

> **读者**：**多语言方向**
> 前置：[00-总体方案](00-总体方案.md)、[02-多语言运行对接](02-多语言运行对接.md)（wire 契约）、[03-脚本语言替代](03-脚本语言替代.md)。
> 本册回答一件事：**Go / Rust 从「P0 前置骨架」走到「完整挡板」该怎么走**。
> 定位同 00 册：**并行新方向，现有 Java 实现原样保留、互不依赖**。

---

## 一、现状（2026-11-04 实测）

> **⚠ 本节的「现状」是 2026-11-04 的快照**——此后 **S1~S6 已全部交付**：`impl/go`、`impl/rust`
> 均已是**完整挡板**（五模式 + Lua，见 CHANGELOG）。下表描述的「骨架、挡板本体一件没有」已过去；
> **读当前状态请看 CHANGELOG 与 09 册**（性能分析）；本册余下内容是**方案**，实现已按它落地。

| 路线 | 现在有什么 | 缺什么 |
|---|---|---|
| `impl/go` | `internal/api`：服务化层 HTTP/JSON 客户端 + `/__api` 解析；6 测试 | **挡板本体一件没有**：没有 HTTP 服务器、交易组加载、路由、脚本引擎、指标 |
| `impl/rust` | `src/api`：同上（零依赖手写 JSON/HTTP）；17 测试 | 同上 |

两侧目前都只是**服务化层的消费者**，不是挡板。用户 2026-11-04 定：
**继续开发到「实现完整挡板」，自有内核，不与 Java 版做兼容**。

---

## 二、目标形态：自有内核的完整挡板（不依赖 Java）

《[分支命名规范](../../../跨分支对照/分支命名规范.md)》§二已定：`impl/go` / `impl/rust` 上是
**该语言的完整挡板实现（自有内核，不依赖 `main` 的 Java 代码）**
（**注**：`impl/openresty` 走的是**入口治理层**——nginx 反代到 Java 服务化层、**不跑交易脚本**，见其 README）。据此：

- **交易组模型照搬设计**（不是照搬 Java 代码）：zip + `transaction.yaml` + mtime/SHA-256 热加载 +
  坏包就地失败——这是《00》§七的硬约束，**Go/Rust 两个实现**共享同一套**模型**；
- **交易逻辑用 Lua 脚本**（《03》选定的 Groovy 替代）：Go/Rust 各自嵌入 Lua 引擎；
- **不与 Java 版做字节级兼容，不调 Java 服务化层**（取舍 T 已决，见下）；
- 各语言实现**互相独立**，唯一共同语言是契约文档（02 册 §1）与交换格式。

### 取舍 T 已决：自带脚本引擎（嵌 Lua）

原 A（调 Java 服务化层）/ B（自有内核 + 嵌 Lua）两条路里选 **B**：
「不依赖 Java」是方向规范的定义，A 与之相悖，**作废**。

> Go 侧用 `gopher-lua`（纯 Go、无 cgo、交叉编译友好）。
> Rust 侧用 `mlua`（`vendored` 特性自带 Lua 源码）；**若本机缺 C 工具链导致构建失败**，
> 备选 `rquickjs`（同为 C 依赖）或退到一个纯 Rust 解释器——见 §八 风险 1。
> 两者本地 cargo/module 缓存**都没有**，S5 需联网拉取并 vendor 进仓库（本机可联网）。

### 2.1 对等目标：先 `httpServer`，不追求六模式齐步

Java 版有六模式。方案的实测与设计**几乎全围绕 httpServer**，故：
**本期只做 httpServer 一种模式**——能独立加载交易组、路由、执行 Lua、出指标。其余模式按需再排。

---

## 三、组件清单（一个完整挡板需要什么）

> 下表左列是 Java 版的**对应件**（作行为参照，不是「必须逐字一致」的目标）；
> 右列是 Go/Rust 要**自己实现**的东西。

| 参照件（Java） | Go/Rust 要做的 |
|---|---|
| 模式解析 | 解析 `--mode=`，未知/缺失即报错退出 |
| `ConfigLoader`（YAML + profile + 环境变量 + `${VAR:default}` 占位符） | 同语义配置加载：默认 → `application-<mode>.yaml` → 环境变量 → cwd 覆盖 |
| Netty 服务器骨架 | HTTP/1.1 服务器：bind、keep-alive、空闲超时、优雅停机 |
| HTTP pipeline | 请求聚合（默认上限 10MB）、Expect:100-continue、业务处理器 |
| 交易组扫描/热加载 | 扫 `scripts/httpServer/*.zip` + `_common.zip`；**mtime 快判 + SHA-256 确认**；间隔默认 5s |
| zip-slip 防护 | 解压前 `normalize` 并校验 `startsWith(destDir)`，否则拒 |
| 坏包就地失败 | 解压到 staging → 校验 → 成功才原子换；失败丢弃，**旧组毫发无损** |
| `transaction.yaml` 解析 | 见 §四.1 |
| 路由 | 字面量索引 + 模式列表；优先级 字面量 > 模板 > 正则，同类型长者优先，再按路径/组/交易名 tie-break |
| 脚本引擎（Groovy） | **Lua** 引擎 + 门面对象（见 §四.2）+ 静态校验（§四.3） |
| 业务池 + 队列 + 超时 | 固定线程池 + 有界队列（满 → 503）+ 排队与执行都计入超时（超时 → 500） |
| 上下文对象 | `RequestContext`/`ResponseContext` 的等义实现（Lua 侧名同 Java） |
| 指标 | `/metrics`（Prometheus）与 `/status`（JSON）；端口 19999；标签 `mode/instance/group/transaction` |
| 错误映射 | 无路由 → 404；队列满 → 503；脚本异常/超时 → 500 |

---

## 四、关键契约（实现要对齐的部分）

### 4.1 `transaction.yaml` 字段（HTTP 子集）

| 字段 | 必填 | 说明 |
|---|---|---|
| `method` | ✅ | HTTP 方法 |
| `path` | ✅ | 路由模板 `/api/u/{id}` 或正则 `^/api/\d+$` |
| `main` | ✅ | 脚本文件（如 `main.lua`） |
| `entry` | ⬜ | 入口方法名，默认 `execute` |
| `description` | ⬜ | 描述 |

### 4.2 Lua 门面（方法名与设计一致，迁移零心智成本）

请求侧：`getPayload/getPayloadText/getHeaders/getHeader/getQueryParams/getQueryParam/
getQueryParamValues/getPathParams/getPathParam/getClientIp/getTimestamp/getProtocol` +
`getUri/getMethod/getMethodName/getHeaderValues/getBody`。
响应侧：`setPayload/setPayloadText/setHeader/setHeaders` +
`status(int)/json(obj)/text/html/xml/body`。
基础设施白名单：`log(msg)`；**不给** `os.execute`/`io.open`（《03》§3.1）。

### 4.3 脚本静态校验（三规则三档）

语法（Lua 解析器）、死循环（常量真条件且无可达退出）、危险调用（`os`/`io` 白名单外）。
`hermitix.scriptValidation`：`strict`（默认，拒加载）/ `warn` / `off`。

### 4.4 路由优先级与路径参数

- 模板 `{name}` → 按位置映射捕获组；正则用命名组 `(?<name>…)`。
- 同一方法下：字面量先命中；否则按预排序列表取首个命中。
- 排序键：类型序（字面量 0 < 模板 1 < 正则 2）→ 路径长者优先 → 路径字典序 → 组名 → 交易名。

### 4.5 指标（按项目监控口径，见 `CLAUDE.md`）

`hermitix_requests_total{mode,instance,group,transaction,outcome}`、
`hermitix_request_duration_seconds{...}`（桶 0.005/0.01/0.025/0.05/0.1/0.25/0.5/1/2.5/5/10/+Inf）、
`hermitix_requests_in_flight`、`hermitix_info`、`hermitix_uptime_seconds`。
JVM 三项（内存/线程/GC）Go/Rust 无对应，改为各自的进程指标——**差异需在 README 写明**。

---

## 五、依赖就绪度（2026-11-04 实测）

| 语言 | 需要 | 本地缓存 | 结论 |
|---|---|---|---|
| Go | `gopkg.in/yaml.v3` | ✅ 在模块缓存（`GOPROXY=goproxy.cn`） | 可直接用 |
| Go | `github.com/yuin/gopher-lua` | ❌ | S5 联网拉取 + vendor |
| Rust | `serde`/`serde_json`/`reqwest`/`axum`/`tokio`/`regex`/`glob`/`chrono`/`zip` | ✅ 均在 `~/.cargo/registry` | 可用 |
| Rust | **YAML 解析** | ❌ **无任何 YAML crate** | 建议**手写 `transaction.yaml` 子集解析**（字段就 6 个、全标量；照现有 `json.rs` 的做法，文档写清不支持项） |
| Rust | `mlua`（含 vendored Lua） | ❌ | S5 联网拉取 + vendor；需 C 工具链（见 §八 风险 1） |

> **文档更正**：`impl/rust/README.md` 与《01》§3.2 写「私服未预热 `serde_json`/`reqwest`」——
> **已过期**。S1 起把 Rust 侧手写 JSON/HTTP 换成 `serde_json`/`reqwest`，那两个手写模块可删。

---

## 六、分期（每期一次 commit + 针对性验证；Go 与 Rust 并行推同一期）

| 期 | 内容 | 验收 |
|---|---|---|
| **S1** | 进程骨架 + 配置加载 + 中文日志；Rust 换用 `serde_json`/`reqwest` | 同配置文件两语言读到同样的值；Rust 测试不减绿 |
| **S2** | 交易组加载：zip 扫描 + mtime/SHA-256 + zip-slip + 坏包就地失败 + `transaction.yaml` 解析 + 路由索引 | 单测：坏包不动旧组、变更被检出、路由优先级 |
| **S3** | HTTP 运行时：服务器 + 聚合 + 路由匹配 + 上下文 + 响应写出 + 错误码 + keep-alive | 起真进程，`curl` 打的请求命中交易组；404/503/500 形状正确 |
| **S4** | 指标：`/metrics` + `/status` | 按 §4.5 口径出指标；标签齐全 |
| **S5** | Lua 脚本引擎：引擎嵌入门面对象 + 静态校验 + 执行池/超时 | 一个 `main.lua` 交易组端到端跑通；死循环/危险调用按三档行为 |
| **S6** ✅ | 端到端冒烟（`tools/dev/e2e_lang_stub`）：起两个真进程同跑一个真交易组 | 同一交易组、同入参，两语言**解码后一致**（含 UTF-8 路径参数、404 形状、响应头）；**已验证有牙**（改坏一侧即报失败并打出双方值） |

**共同纪律**（照 05 册）：探活照抄 `tools/dev/e2e_smoke.py` 的 `wait_port` + `wait_log`；
每期产物落 `.tmp/` 读一次即清。

---

## 七、不做（本期明确排除）

- 六模式里的 `warServer`（需 JVM，自有内核不适用）；
- **调 Java 服务化层 / 与 Java 版做兼容**（取舍 T 已决为自有内核）；
- Groovy 兼容（设计已弃，目标语言是 Lua）；
- gRPC 面（HTTP/JSON 已覆盖）；
- 部署/灰度/nginx 形态（《04》范围，另行）。

---

## 七之二、S6 之后已补齐的范围（2026-11-04）

S1~S6 当初只以 httpServer 为靶；之后**按模式逐个补齐**，现覆盖**五个可适用模式**：

| 模式 | 补了什么 |
|---|---|
| `httpServer` | （S1~S6 本体）+ `_common.zip` 公共库（受限 `require`） |
| `jobServer` | 6 字段 cron 子集 + fixedRate / fixedDelay；**2026-11-07 已补齐 `L`/`W`/`#` 与年字段**（本行原写"未支持"，见 §九 D-1） |
| `mqServer` | STOMP 1.2（帧编解码 / 订阅表 / **Ant 通配订阅** / reply-to 请求应答） |
| `tcpServer` | 多端口（端口由组决定）+ **六种 codec**（含 ISO8583 域级，域规格逐条对齐 Java 版） |
| `proxyServer` | 转发 + 完整记录 + **拦截**（三态：指定下游 / 回落 / 短路）+ **观测**（改写客户端响应） |

一致性守门 `tools/dev/e2e_lang_stub` 也随之扩到**五模式 23 项**（http 10 / mq 3 / tcp 6 / proxy 3 / job 1；**S5 后加声明式 8 条跨端守卫 ⇒ 现为 31 项**；
TCP 六种 codec 齐压）。


---

## 八、风险

1. ~~**Rust 嵌 Lua 的工具链**~~ **已解决（S5 实测）**：`mlua` 的 vendored Lua 在本机
   MSVC 工具链下 `cargo build` 通过（此前 `zstd-sys` 已在编 C 源码，是同一工具链）。
   仍记一笔：**该工具链是 Rust 侧 S5 的前提**，换机器要重新确认。
2. **手写 YAML 子集解析**：遇上锚点/多行字符串会解析错——**必须在解析器文档里写清不支持项**
   （同现有 `json.rs` 的做法）。
3. **行为对等的隐性面**：`Content-Type` 默认值、保留头（`Content-Length`/`Connection`/
   `Transfer-Encoding`）跳过规则、空闲超时关闭，都容易只对一半——S6 的端到端冒烟是兜底。
4. **两语言并行**：同一改动写两遍，易一边领先。S 期内保持两侧同步推进，`check_lang` 为共同门禁。

---

## 九、三端差异清单（2026-11-07 走查）

> **谁读谁看**：同一份 `transaction.yaml` / `cron` 在 Java 与 Go/Rust 上**并非处处等价**。下列逐条
> 经**实测或读码（附反向证据）**核出——凡标「Java 有 / Go·Rust 无」的，写跨端共享的配置时请注意。

| # | 差异 | Java | Go / Rust | 影响 |
|---|---|---|---|---|
| D-1 | ~~**JOB `cron` 语法**~~ **已补齐（2026-11-07）** | 6/7 字段 + `L`/`LW`/`nW`/`nL`/`n#m` + 年 | **已补**：Go/Rust 同款实现——**三端用同一批对照用例**（Java `quartzExtensionsCrossEnd` / Go `TestCronQuartzExtensions` / Rust `cron_quartz_extensions`），结果一致；日/月名字三端都不支持 | — |
| D-2 | ~~**按接口指标**（`/metrics` 里按 组+交易）~~ **已补齐（2026-11-07）** | job/tcp/mq 有 | **已补**：Go/Rust 的 job/tcp/mq 也记了（`failed` 判据统一取 `resp.status >= 400`，与 Java「脚本报错」等价） | — |
| D-3 | ~~**JOB 线程模型**~~ **已补齐（2026-11-07）** | 可配 `hermitix.jobServer.threads`（触发/执行**双池**，默认 `max(2, CPU/2)`） | **已补**：**同名配置** + **信号量**限任务脚本并发（机制不同、**上限语义等价**；满则排队不丢触发），默认同为 `max(2, CPU/2)` | — |
| D-4 | ~~**端口路由 + 组内多交易 的告警**（T-1）~~ **已补齐（2026-11-07）** | 告警一次 | **已补同款告警一次**（Go `Sync` / Rust `sync`） | — |

> **已补齐的**：**T-2（组内 codec 不一致告警）**、**T-1（端口路由 + 组内多交易告警）**、
> **D-1（cron 扩展语法）**、**D-2（job/tcp/mq 按接口指标）**、**D-3（JOB 并发上限 + `jobServer.threads`）**
> ——2026-11-07 三端全部对齐（正是本册 §八 风险 3 说的那类：行为对等的隐性面容易只对一半）。
> **核对方式**：cron 用**三端同一批用例**互校；其余按 `grep` + 读码 + 针对性单测（已留反向证据）。

