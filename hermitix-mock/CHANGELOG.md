# 更新日志（CHANGELOG）

> 格式：版本 → **新增 / 修复 / 改进 / 文档**。日期为提交落库日。

## 未发布（Unreleased）

> 上一节之后的累积变更；发版时改写为版本号并拆分日期。

### 统一技术风格改造（2026-11-18，决策记录见 docs/开发手册/adr/D6）

- **改进** JDK 21 → **JDK 25**（`maven.compiler.release=25`，运行时 Temurin 25.0.5）；hutil 的
  JDK 选择上限随 Netty 升级同步放开（`jdk.MaxSupportedMajor` 21 → 25）；
- **改进** Netty **4.1.115.Final → 4.2.21.Final**——解除 4.1 在 JDK 22+「连接 Established 但无 IO
  事件」的运行时上限（D5 实测根因）；JaCoCo 0.8.12 → 0.8.16（原生支持 v69 字节码）；
- **移除 Spring 宿主方向**（统一规范 §1#4）：删 `framework/springboot/` 与 pom `springboot` profile、
  shade 的 `spring.factories` transformer；打包守卫改「双宿主」（micronaut/quarkus）；
- **改进** 包前缀 `com.bb_docs.hermitix.server.*` → `com.bb_docs.hermitix.mock.server.*`（纯插入
  `.mock` 段）；`scripts/*.zip` 内交易脚本、logback.xml、文档同步改写，旧前缀全仓清零；
- **改进** Maven 工程由 `impl/java/` 整体迁至**仓库根**（git mv 保历史）；surefire 测试 CWD 契约
  （仓库根）不变；hutil 路径中枢（paths.JavaDir）与文档同步；
- **改进** H2 降 **test scope**（统一规范 §1#6）：生产 fat jar 不再自带 H2 驱动，交易组用「模拟下游库」
  需把 h2 jar 放组 `lib/`（`tools.db.at(url, driverClass)` 加载机制不变）；长期方案 MySQL（P2 评估）；
- **文档** CLAUDE.md / 设计方案 / 手册 / ADR（D5 注记 + 新增 D6）全量同步。

### P2 分域施工 · mock（2026-11-18）

- **改进** offline/ 离线包换 **Temurin 25.0.5+8**（OpenJDK25U-jdk_x64_linux_hotspot_25.0.5_8.tar.gz，
  141,341,188 字节；sha256=68982529…d7fb 三源核验一致：Adoptium API / 发布侧 .sha256.txt / 本地实测；
  包不入库、sha256 侧写本机留存）；「JDK 17+」运行口径（安装部署 / dist README）同步升 **25+**；
- **决策** 「模拟下游库」h2 长期方案 = **固化「交易组 lib/ 自带驱动」口径**（《13-脚本工具库》§2.2）：
  运行时保持零外部中间件；新增 DbFactoryGroupLibTest 以隔离类加载器钉死 DriverShim 组 lib/ 装载路径；
- **清理** impl/rust/target 构建残留（P1 迁根遗留，untracked）与根目录 hs_err 崩溃日志；
- **eol** .gitattributes 补 `*.go text eol=lf` + 工作树 18 个 CRLF 文件 gofmt 归一（index 本就全 LF，
  入库内容变化仅 loadclient 注释重排与 testkit 尾注释对齐）。

## 1.1.2（2026-11-17）

**修复两个覆盖率补测揭出的解析缺陷 + 欠账补测**（1.1.1 发布当日的质量战役产出，patch 快速跟进）。

- **修复 modbus fc8 残缺诊断请求解码越界**：pduLen==3 分支直接读数据字段
  （u16(pdu,3)）→ 3 字节 PDU 越界 AIOOBE → 连接被断——合并分支为 pduLen>=3、
  数据字段齐了（pduLen>=5）才解析；
- **修复 Payloads 按域填充的粘连方向被静默忽略**：文档口径的
  `name:12:0R`/`:0L` 三段形态，R/L 粘在填充字符段被丢弃、实际按隐含方向
  补位——解析器支持粘连方向（大小写不敏感，第 4 段显式仍可覆盖）；
- 覆盖率欠账补测 **57 用例**：验证后五类（ExtensionInvoker 91%/ExtensionLoader 83%/
  ModbusTcpCodec 100%/SwiftMtCodec 100%/CronExpression 100%）+ 三个工具类首次
  行为守卫 21 用例（RedisTools/Payloads/Strs）；zip-slip 安全回归、SWIFT 畸形
  报文拒绝、cron 跨月滚回等行为自此钉死。

## 1.1.1（2026-11-17）

**修复三个 1.1.0 发布门禁与补测揭出的缺陷**（均为发布后收尾发现，patch 快速跟进）。

- **修复 kafka record header 解析**：header 循环读了 4 次 varint（标准 2 次），kafka-clients
  带 headers 的 produce 必然解析失败回 error 26——按标准格式（keyLength + key +
  valueLength + value）重写；无 headers 批次不受影响。补测 11 用例（tombstone/headers/
  magic 拒收/坏 gzip/高版本 throttle 等），kafka 全族 35 用例全绿；
- **修复 micronaut 宿主 netty 版本仲裁**：dependencyManagement 里 micronaut-core-bom
  排在 netty-bom 之前，resolver 被管到 4.1.114 与其余 4.1.115 混装——netty-bom 前置归位
  （打包守卫实证三宿主 shade 全 4.1.115）；
- **修复 FatJar 路径版本写死**：`paths.FatJar` 常量停在旧版本号，升版后打包守卫/冒烟/
  dist 全部指向旧 jar——改 `FatJarPath()` 从 pom 派生（13 调用方）；
- check-lang 语言探针修复（退出码误报 -1、openresty POSIX shell 解析）+ 新增
  **分支文档滞后检查**（gK8 根治）；覆盖率纪律入册（跑前清 jacoco.exec）。

## 1.1.0（2026-11-17）

> 1.0.0 之后的累积变更，按里程碑倒序。**注意：运行时要求 JDK 21+**（JDK 17 支持随本次升级终止）；

### 子进程资源护栏（工具链不拖垮宿主，2026-11-17）

hutil 起的外部命令（Go / Maven / jlink）加**四层护栏**（设计详录《平台公共/16-子进程资源护栏》）：

- **L1 限并发**：go build/test 一律 `-p 2` + `GOMAXPROCS=2`（`HERMITSIM_GO_PARALLELISM` 可调）——
  按核数并行编译峰值数 GB，是 OOM 事故主因；
- **L2 堆上限**：Maven 缺省补 `MAVEN_OPTS=-Xmx2g`（只限 Maven 自身）；
- **L3 内存上限**：Windows Job Object 整树上限（默认 4096MB，`HERMITSIM_MEM_LIMIT_MB` 可调）
  + KILL_ON_JOB_CLOSE 孤儿清理；嵌套 Job 层级下内存上限不强制（仅根 Job 生效）的诚实边界已实测入档；
- **L4 并发闸**：build / e2e-smoke / dist / packaging 叶子命令持 OS 级字节锁互斥
  （锁随进程存活，无陈锁；check-all 以子进程调叶子，自身不持闸防自死锁）。

**check-lang 修复与增强**：语言探针首跑（合并到 preview 分支后）暴露两处 Go 移植 bug——
退出码误报 -1（`cmd.Process.Wait()` 与 os/exec 记账冲突，改 `cmd.Wait()`）、openresty 硬编码 `sh`
（DSH/pwsh 环境无 POSIX shell，改 LookPath + git-bash 兜底）；并新增**分支文档滞后检查**
（gK8 根治：非 main 分支列出 main 已改而本分支未跟进的共用文档，advisory 不改退出码）。

### 基线 100% 实测复核（2026-11-17）

- Java 单测 **759 全绿**（125 类）、e2e 冒烟 **22/22**（六模式真进程）、打包守卫 **6/6**、
  new-protocol **9/9**、覆盖率 **行 83.8% / 分支 74.2% / 指令 85.0%**、
  宿主一致性 test 级 **三宿主各 759 全绿**（netty 版本仲裁老坑运行时级验证闭环）——
  《项目适配》C.4 验证维度表七行全部有实测数，命令列全面 hutil 化。

### 项目改名（2026-11-16）

- **hermitsim → hermitix-mock**（包 `com.bb_docs.hermitix`）；重命名工具参数化，
  下次改名一条命令（改名阶段只收叶子改名 + 逐段改路径）。

### JDK 21 + 便携安装包（2026-11-15）

- JDK 工具链 **17 → 21**（`release 21` 字节码 + 21 特性重构；运行时上限受 Netty 4.1.115 约束，
  包内 jre 强制与构建 JDK 同版本）；
- `hutil dist` 便携安装包：clean + package + jlink JRE + zip，**离线部署解压即用**；
  安装包名与启停脚本 jar 名改从 pom 读（不硬编码）。

### 脚本工具库与协议评估（2026-11-15）

- 《平台公共/13-脚本工具库》T1-T6 + 工具库补齐：出站 TCP、按域填充规格、Redis 鉴权/库号；
- gRPC 面（《14》）：做消息层，不做 wire 传输；h2c（《15》）：Netty API 可见性封死，挂账。

### Modbus TCP 功能码扩展（2026-11-15）

- fc1/2/5/15（读线圈/写线圈）+ fc7/8/17（读异常状态/诊断/报告设备 ID）。

### fileServer + SFTP（M14a/b，2026-11-13）

- **第九模式 fileServer**（HTTP 文件服务）+ **SFTP 真协议**（fileServer 内嵌 Apache MINA SSHD）。

### SSE 交易与主动推送（M14，2026-11-13）

- HTTP 长连接（text/event-stream）交易与组内主动推送。

### Kafka / MQTT 挡板补齐（2026-11-12~13）

- **Kafka**：生产端协议模拟 + 消费端闭环（Fetch/OffsetCommit/OffsetFetch）+ 消费组协调
  （JoinGroup/SyncGroup/Heartbeat/LeaveGroup）+ HTTP 查询端点 + gzip 压缩批次 +
  可选文件持久化（`persistDir` 开启即重启不丢）；
- **MQTT**：3.1.1 broker 最小集 + QoS1/QoS2 + RETAIN（留存/订阅补发/空 payload 清除）+
  will 遗嘱（异常断开下发/优雅断开不发）+ 账号鉴权（`auth.users`）+ 订阅表进程单例修复。

### 多领域扩展 M01-M12 + Lua（2026-11-11~12）

- SWIFT MT 块 codec + MT950/MT101/MT300 字段级校验；
- WebSocket 交易 + 主动推送（`wsBroadcast`）+ 跨进程事件总线（`/__ws/broadcast/{组}`）；
- 组级会话存储（交易脚本跨请求共享状态）；交易级故障注入（HTTP/TCP，确定性触发）；
- ISO8583 域定义配置化（`codec.config.fields`）+ TCP 声明式字段级响应（8583 交易不写脚本）；
- 脚本文件存取（`fileRoot` 受限读写 + JOB 组合）；上游 TLS（`scheme https` + `trustFile`）；
  交易配置键白名单校验 + 样例库；
- **Lua 5.2 作为第二脚本语言**（M13，`scriptType: lua`，与 Groovy 并存兼容，存量零改动）。

### 工具链 Go 化（hutil，2026-11-10~11）

- Python 工具链整体迁 Go（六批）：build / cov / check-all / packaging / new-protocol / docs /
  tmp-clean / restart-check / e2e-smoke / e2e-extensions / check-lang / e2e-lang-stub / load-test /
  capacity / gendecl / container-perf / parity-check / run / rename-project / git——
  **`python -m tools.*` 命令废止**，手册如见一律换算 `hutil <子命令>`。

### 测试框架重构 + 文档三通道（2026-11-10）

- 测试夹具收敛：TestFixtures / ZipFixtures / TcpCodecFixtures / TxFixtures（writeTx 家族 18 处全清）
  + Go 通用测试原语 testkit（wait_port 等）；
- docs 按**用户/开发/运维三通道**重构（四字中文目录名）+ 数十处文档失真订正。

## 1.0.0（2026-11-09）

**代理挡板支持「拦截请求并转发至指定下游」**——此前转发目标只能来自静态配置，
脚本只能在转发后观测，无法在转发前介入。

- **链路改三段式**：拦截（转发前）→ 转发 → 观测（转发后）→ 记录 → 回写。
- **两个脚本入口**：`intercept(request, response)`（`transaction.yaml` 的 `intercept:` 声明）
  做前置拦截；`execute(request, response)`（原 `entry`）做后置观测。
- **拦截脚本能力**：`request.setUpstream(Upstream.of(host, port))` 指定下游（按 header/参数
  分流）、`request.setHeader(name, value)` 加出站头、`request.setUpstream(null)` 短路 +
  `response.setStatus/setPayloadText` 自答。
- **目标三态**：脚本显式指定 > 静态 upstream（交易级 > 全局默认）；脚本跑了但没设 → 回落
  静态 upstream（**不是**短路）；显式置 null → 短路。用 `isTargetExplicit()` 区分。
- **不破坏既有语义**：静态配置/纯观测/观测失败不拖累转发全部保持；拦截脚本抛错 → 按未拦截
  处理（回落静态 upstream），不 500。
- 新增 `ProxyInterceptTest` 6 条（分流/短路/失败回落/出站头/短路 204+null 头/删出站头），
  验证有牙（禁用拦截 → 3/4 失败）；488 测试全绿。

### 声明式交易（S1~S5 + L0 录制生成，**三端**，2026-11-06）

**把「响应 = 请求的简单函数」这类交易从脚本里拿出来、写成 `response:` 配置**——请求路径里**没有解释器**，
且 **Java / Go / Rust 三端共享同一份交易**。设计见《平台公共/05-声明式交易》（余下 §9 编写体验）。

- **S1 固定响应**：`response:` 声明 `status` / `text|json|html|xml` / `headers`；命中即**短路**（不跑脚本）。
- **S2 取值/模板**：文本 / json 字符串值 / 头值里的 `${path.x}` / `${query.y}` / `${header.z}` / `${body.f}` /
  `${method}` / `${path}` 在**请求时**求值；缺省 `${x:-def}`；求值失败 → **空串**。
- **S3 分支**：`rules`（`when: <模板> ==/!= "字面"`，**只做字符串比较**）取首个命中，否则 `default`。
- **S4**：`delayMs`（模拟慢下游，**不阻塞事件线程**）+ **单行简写** `line: GET -> 200 {pong: true}`（§3.5）。
- **S5 守门 + 实测**：声明式响应纳入 `e2e_lang_stub`（Go↔Rust 逐字一致）；性能——同机同 jar、`--client go`、
  并发 32·10s：**声明式 168,121 vs 脚本 119,861 req/s（≈1.40×，去掉解释器的净收益）**。
- **L0 录制生成**（§9 主推编写路径）：`python -m tools.dev.gen_declarative <records.jsonl>`——吃 proxyServer
  录制 → 生成合法 `transaction.yaml`（回显字段自动改成 `${...}`；路径参数名留字面 + 提示手改）。
- 三端入口：Java `server/http/{FixedResponse,TemplateResolver,LineForm}` · Go `internal/{group,httpserver}` ·
  Rust `src/group + src/server.rs`；测试各一组（Java 569/569，Go/Rust 由 `check_lang`）。

### 全局响应延时（pacing，HTTP 三端，2026-11-06）

**给 HTTP 挡板每个响应加可配延时**（模拟慢下游 / 类 LoadRunner pacing）——用于压测、演示限速、复现超时。

- 配置 `hermitix.httpServer.responseDelayMs`（基准）+ `responseDelayJitterMs`（抖动上界）：
  jitter=0 → **固定**；>0 → **[base, base+jitter] 均匀随机**（即 pacing 的「固定 / 随机区间」两档）；
- **交易级**声明式 `delayMs`（>0）**优先**于全局；Java 可经 `-D…`、Go/Rust 经配置文件/环境变量运行期覆盖
  （`load_test --server-arg` 即用它扫档）；
- 延时**调度在事件循环 / 异步 sleep**（不吃业务线程）——实测 `TPS ≈ 并发 ÷ 延时`
  （500ms@32→64 / @64→**128**，翻倍），见《04》§3.3；
- **三端**：Java `HttpResponseDelayTest` 3 条 + Go `TestHTTPGlobalResponseDelay` + Rust 抖动区间单测；Java **574/574**。
- **范围**：**Java / Go / Rust 的 HTTP + TCP + MQ 全覆盖**（Rust 抽出共用的 `delay` 模块，三协议同一算法）。
  TCP/MQ 的延时同样不吃业务线程，作用于脚本完成后的应答回发。

### 修复

- **响应延时（pacing）补上 proxyServer（补齐最后一个「有响应」的模式）**：此前延时覆盖 HTTP/TCP/MQ，
  但**代理**（也直接向客户端应答）没接——配置 `hermitix.proxyServer.responseDelayMs`(+`JitterMs`)
  此前**静默无用**。现三端都支持：延时**回写给客户端**（＝模拟慢上游，便于测调用方超时），
  Java 在 `writeBack` 一处包住（三处调用点自动带上）、Go/Rust 同理。Java 新增
  `ProxyIntegrationTest#globalResponseDelayAppliesToProxy`（**有牙**：断言客户端实测 ≥280ms）。
  至此延时覆盖 **HTTP/TCP/MQ/代理 × Java/Go/Rust**。（JOB 无「响应」，其「节奏」即 `schedule` 周期。）
- **Go/Rust 的 JOB `cron` 补齐 Quartz 扩展语法（D-1，三端彻底对齐）**：此前 Go/Rust 只支持 6 字段纯数值，
  Java 独有 `L`/`LW`/`nW`/`nL`/`n#m` + 第 7 字段「年」——**月末跑批这类常见写法在 Go/Rust 只注册不调度**。
  现 Go/Rust **按 Java `CronExpression` 逐条移植**（含 `?` 全区间、`a/n` 语义、周的 1=周日…7=周六）。
  **验证（最强一档）**：三端用**同一批 13 个用例**互校——Java `CronExpressionTest#quartzExtensionsCrossEnd`、
  Go `TestCronQuartzExtensions`、Rust `cron_quartz_extensions`，**结果完全一致**（Java 为独立参考实现）。
  （注：日/月的名字 `MON`/`JAN` **三端都不支持**——Java 也不支持；此前文档误记为 Java 支持，已改。）
  Java **578/578**、`check_lang go rust` 2/2、`e2e_lang_stub` 23/23。**至此《08》§九 四条差异全部补齐。**
- **Go/Rust 的 JOB 补「任务脚本并发上限」+ `jobServer.threads`（D-3，三端对齐）**：此前 Go/Rust 每次触发
  直接 `spawn`、**无上限**——`0 0 0 * * ?` 这类「一批任务同时到点」会无上限并发（Java 有触发/执行双池兜住）。
  修：Go 用带缓冲 channel 当**信号量**、Rust 用 `Mutex<usize>+Condvar` 信号量，**满则排队**（不丢触发，
  等价 Java 执行池）；两端都读**同名配置** `hermitix.jobServer.threads`，默认同为 `max(2, CPU/2)`。
  Go 新增 `TestSchedulerCapsConcurrency`（**有牙**：`threads=1` + 两个每秒任务 ⇒ 最大并发恰为 1）。
  《08》§九 D-3 标为已补齐（机制不同、上限语义等价）。
- **Go/Rust 的 job/tcp/mq 补「按 组+交易」指标（D-2，三端对齐）**：此前 Go/Rust 只有 http/proxy 记
  `/metrics` 的按接口序列（TPS/延迟/成功率），**job/tcp/mq 只暴露进程级端点**——与 Java 不等价。
  补：三个模式各接注入 `metrics` 并在执行/回包处埋点；`failed` 判据统一取 `resp.status >= 400`
  （Go/Rust 的执行器脚本失败会置 500，与 Java「脚本报错」等价）；MQ 用单出口/`defer` 防漏配对
  （避免 Java 踩过的泄漏）。Go 新增 `TestTCPRecordsPerTransactionMetrics`、
  Rust 新增 `server_records_per_transaction_metrics`（**有牙**：断言 `/metrics` 里出现 `group`/`transaction` 序列）。
  《08》§九 D-2 标为已补齐、Go/Rust README 的指标口径同步。
- **Go/Rust 漏了 T-1 的告警（端口路由 + 组内多交易）**：`port` 路由下组内多交易时只能取「名字序第一个」——
  Java 会告警一次（`PortRouteStrategy`，T-1 声称「已解决」），**Go/Rust 静默取一、零提示**（与上条 T-2 同形）。
  修：Go `Server.Sync` / Rust `Server::sync` 在端点上线时补**同款一次性告警**（同 Java 文案 + 指向 T-1）；
  Go 新增 `TestPortRouteWarnsOnMultipleTx`（断言恰好告警一次、重复 Sync 不重复）。
- **Go/Rust 漏了「组内 codec 不一致」的告警（T-2 只落实在 Java）**：一个组内多个交易声明了**不同 codec**
  时，`fixed-header`/`delimiter` 等端口只用「名字序最小」那套、其余被忽略——Java 会 `log.warn` 一次
  （T-2 声称「已解决」），但 **Go/Rust 只静默取一、毫无提示**（走查实测：4 种 codec 写进一组，只起了 1 个端点）。
  修：Go `Endpoints` / Rust `endpoints` 补**同款告警一次**（只统计声明了 codec 的交易，免误报）。
  Go 新增 `TestEndpointsWarnOnInconsistentCodec`（断言恰好告警一次、重复扫描不重复告警、按名字序取）。
- **`gen_declarative`（录制→声明式）把响应头误做回显替换**：`Content-Type` 等在「响应头与请求头同值」时
  被改写成 `${header.Content-Type}`——客户端一改请求头，挡板响应头就跟着变（实测踩过）。改：**回显识别只施于响应体**，
  响应头照抄字面；多值响应头仅取首个值并在生成文件顶部注中**提示**（声明式 `headers` 为单值）。见《05》§9.3。
- **纯观测的应答三端不一致（Go/Rust 回 note JSON、Java 回空体）**：《06》§3 的意图是「默认 200 兜底」，
  Java 照做（空体 200），但 Go/Rust 多回了一段 `{"note":"proxy: 未配置下游，仅记录","path":...}`——
  未记载、也未被任何守门覆盖（e2e 此前只压了转发路径）。改：Go/Rust 纯观测回 **200 空体**（诊断仍留
  记录的 `note`）。并把**纯观测纳入 `e2e_lang_stub`**（proxy 2→3）：新增无上游夹具 `/api/obs`，
  Go↔Rust 状态 + 解码体一致。（新守卫首跑即抓出 Go 体多一个 `\n`，按项目「解码后比较」口径归平，非缺陷。）
- **代理记录：Java 保留头名规范性大小写，与 Go/Rust 不一致**：记录规格（《06》§5，现补注）未定头名
  大小写——Go 刻意 `normalizeHeaders` 转小写「与跨语言比对一致」、Rust（hyper）本就小写，而 **Java 原样
  保留**上游的 `Content-Type`——三端 jsonl 头名大小写不同，且影响「录制 → 声明式」生成响应头的大小写。
  修：Java 记录头名统一小写（`lowerKeys`）；Go/Rust 短路路径的脚本头也统一小写。
  JUnit `ProxyIntegrationTest.forwardsToUpstream` 补断言（**有牙**：回退即实得 `"X-Canon":["canon-1"]`）。
- **Go/Rust 代理记录：短路自答的响应体/头漏记（与 Java 不一致）**：《06-代理挡板》§5 规定「未转发也记
  **回给客户端的那份**（状态码 + 体）」，Java 早已如此；但 Go/Rust 只记了 `clientStatus`，`respBodyB64` /
  `respHeaders` 留空——短路的 `403 + denied` 在 jsonl 里**响应体为空**，复盘看不出被拒，且「录制 → 声明式」
  （`gen_declarative` 吃 `respBodyB64`）会生成空体交易。修：Go/Rust 短路路径补记 `respCtx` 的体与头。
  两侧单测各补断言（**有牙**：回退即 `实得 ""`）；`e2e_lang_stub --mode proxyServer` 2/2 不变。
- **声明式 `${body.f}` 取数字：Go 把整数打成了科学计数法（且丢 64 位精度）**：Go 侧用
  `json.Unmarshal` 把请求体解成 `any`，数字一律变 `float64`，再经 `fmt.Sprint`（按 `%g`）——
  `${body.amount}` 遇 `1000000` 输出 `1e+06`、遇 64 位雪花 ID 输出 `1.2345678901234568e+18`（**精度已丢**），
  而 Java（`String.valueOf`）/Rust（`Number::to_string`）出十进制。挡板回显金额/订单号正踩此坑。
  修法：改用 `json.Decoder.UseNumber()`——**整数 token 原样输出**（同 `api/client.go` 的处理），
  小数 token 仍走 `float64`（保持既有十进制口径，避免 `1520.40` 反被判为不一致；小数归一细节归《05》§7.4 未决）。
  新增 Go 单测 + Java 单测（**有牙**：回退即 `实得 "1e+06"` / `实得 "1.2345678901234568e+18"`），
  并把声明式数字夹具纳入 `e2e_lang_stub`（httpServer 9→10）。
- **短路自答在记录里完全失真**：拦截脚本回 403 + `BLOCKED` 时，`record()` 按
  「`upstream != null ? upstream.status() : 0`」取值，而短路时没有转发 → jsonl 里记成
  `clientStatus=0`、响应体空。**复盘时完全看不出请求其实被拒了**（这正是代理挡板的核心用途
  ——抓报文复盘）。改为未转发时记「回给客户端的那份」（respCtx 的状态码 + 体 + 头），
  转发时仍记上游原文。已有测试断言（去掉修复 → `expected:<403> but was:<0>`）。
- **短路回 204 被改成 200**：未转发路径的默认值兜底判据是「响应体为空」，而
  `204 No Content` 按 HTTP 规范**就是空体** → 合法的 204 短路被当成"脚本没设过"补成 200。
  改为判「是否显式设置过」（`ProxyResponseContext.responseExplicit`，由 `setStatus`/`setPayload`
  置位）。**推论**：短路时只 `setPayloadText(...)` 不设状态码 = 按默认 200 发，这是有意行为。
  注意判据没放在基类——`setStatusCodeValue` 是五协议共用的地基，不为代理一个场景动它。
- **MQ SEND 的埋点泄漏**：`handleSend` 的 `metrics.begin()` 之后、`try` 之前还有
  `matchTransaction` / 上下文构造 / receipt 预发三段，**不在任何 try 里**；这些步骤一旦意外，
  异常一路抛到 `exceptionCaught`（那里只 log+close、**不 end**）⇒
  `hermitix_requests_in_flight` 只增不减——静默泄漏，`/metrics` 的 gauge 越走越高。
  TCP handler 早有同样的通用兜底，MQ 漏了。修法：try 提前到 `begin()` 之后，并补
  通用 `catch (Exception)` 兜底配对 `end`（`group`/`tx` 提前声明，异常时按"未匹配"空接口记）。
  新增 `MqSendMetricsPairingTest` 两条（注入"提交前抛错"的引擎替身），
  已验证有牙：去掉兜底的 end → `expected:<0> but was:<1>`。

  **两种埋点配对设计的对比**（顺带核实过）：
  HTTP 用**漏斗式**——`end` 只放在 `sendResponse` 里，所有回包路径（含 404）都经它，
  配 `REQ_CTX` 的 `getAndSet(null)` 做幂等；实测 5 次命中 + 20 次 404 后 inFlight 恒为 0。
  TCP/MQ 用**枚举式**——每个出口各写一次 `end`，漏一个就漏一对。
  漏斗式更稳（新增加出口不会忘），枚举式的问题正是本次这个 bug。
- **代理出站 Channel 第四条终止路径漏关**：`UpstreamClient` 的 `readTimedOut` /
  `channelRead0` / `exceptionCaught` 三条都 `close()`，唯独 `writeAndFlush` 的失败监听
  只 `fail(promise)` **不关**——写失败（对端已断开/管道错）时出站 Channel 悬着，
  而**出站复用共享 worker 组**，FD 持续累积会拖垮整个进程。已补 `w.channel().close()`。
  **诚实说明**：新增的 `upstreamClosesBeforeReadReturns502` 只断言「路径可复现 + 回 502 +
  不挂起」，**不断言 Channel 被关**（测试拿不到出站 Channel 句柄）——实测确认删掉
  `close()` 它依然全绿，与 0.1.1 的 `upstreamGarbageReturns502` 同样受限。
  它的价值是**让这条路径不再被遗忘**（此前无任何测试走到它）。
- 顺带修掉 `UpstreamClient.fail(...)` 一处被压成一行的格式损坏（`{` 与 `if` 挤在同一行）。

### 改进

- **《04》§3.3 补「三端在延时下」实测**：延时越大三端越**趋同**（`TPS ≈ 并发 ÷ (延时 + 每请求开销)`）——
  **0ms 时 Rust 只有 Java 的 51%，100ms 时到 99%**（Go 甚至反超，其每请求开销 < Java 的 ~10ms）。
  ⇒ **挡板若本就用来模拟慢下游，选哪个实现差别不大**（这正是 pacing 的用途）；差距只在「零延时纯压吞吐」时显著。
  同机 `--client go`、c=256，50/100ms 两点（0 错误）。
- **Go/Rust 拒绝 Java 独有 cron 语法时给「可操作」提示**（D-1 的缓解；**注：D-1 已于同日彻底对齐，见「修复」**）：此前用了 `L`/`W`/`#` 或第 7 字段「年」，
  Go/Rust 只报一句笼统的 `取值非法: "L"`——用户分不清「写错了」还是「本实现不支持」。现改为明确点出
  **「那是 Java 版独有语法，Go/Rust 只支持 6 字段纯数值 + `?`，见《多语言重构/08》§九 D-1」**（含 7 字段
  那支单独文案）。Go 新增 `TestCronRejectionHintsJavaOnlySyntax`（**有牙**：断言三种 Java 独有写法都被拒且
  报文含 `D-1`）。（**未**实现全量 Quartz 子集——357 行参考实现 ×2 语言、cron 逻辑极易端口错而**引入新分歧**，
  留作独立评估。）
- **`load_test -P（--processes）对 `--client go` 生效（此前**静默忽略**）**：`-P` 只在 Python 客户端路径上
  摊并发，`--client go` 时被无声丢弃——「多进程压到服务端上限」对 Go 客户端不可用。修：`measure_go` 支持
  `processes>1`（起 N 个 loadclient **并行**、按并发摊分、结果**求和**、延迟取最大），两处调用传 `args.processes`。
  实测 4 进程 ×256 跑通。（**附**：同机压测千级连接时 **CPU 先饱和**——客户端 44% 传输错误、服务端 0 错误；
  要干净压到「延时下的 184k」需独立压测机。见《04》§3.3。）
- **《08》新增 §九「三端差异清单」**：把本轮走查核出的**三端不等价项**集中一处（均附反向证据）——
  D-1 `cron` 语法、D-2 按接口指标（job/tcp/mq）、D-3 JOB 线程模型、D-4 端口路由多交易告警；
  并注明 T-2（codec 不一致告警）已三端补齐。写跨端共享配置前先看它。
- **《快速开始》补「全局响应延时」+ 修 cron 口径**：用户向文档此前**完全没提**延时（新特性易被漏掉）——
  补一段 pacing 延时用法（配置 + `load_test --response-delay-ms`）+ 一条实测口径；并把 JOB 行的
  「`cron` 六/七字段」改为**标注三端差异**（Java 六/七 + `L/W/#`；Go/Rust 仅六字段数值）。
- **Go/Rust README 的「指标」口径纠正**：模式表里 `jobServer` 行原写「+ 指标」，但 Go/Rust 的 JOB
  **没有按 (组,交易) 的指标**（只暴露进程级 `/metrics` 端点）；而 `proxyServer` 行**漏写**（它其实有）。
  改：纠正两行 + 补一句「指标口径」，并注明 Java 版 **job/tcp/mq 有**按接口指标——**三端差异，Go/Rust 待补**。
- **`load_test` 加 `--response-delay-ms` / `--delay-jitter-ms`**：一条命令给被测实例设全局响应延时
  （Java 走 `-Dhermitix.<mode>.responseDelayMs`、lang 写进配置），免去手敲 `-D`——扫「不同延时下的吞吐」
  直接 `--response-delay-ms 100`。配合上条延时特性使用（《04》§3.3）。
- **JOB `cron` 的三端能力差异已文档化**：《04-JOB挡板》§3/§4 里的 `L/W/#/年/名字` 是 **Java** 的
  `CronExpression`；**Go/Rust 只支持 6 字段纯数值 + 日/周的 `?`**。同一份 cron 用在 Java 能调度、
  Go/Rust 报「cron 非法，只注册不调度」——已记为已知差异 **J-5**，并注明跨三端共享请只用**交集**。
  （实测：`0/1 * * * * ?` 两端皆可；`… ? 2026` / `… L * ?` / `… 6#3` / `… MON` 在 Go 侧被拒。）
- **注册日志带路由描述与拦截入口**：原先只打 `(入口: execute)`，看不出路由、目标、
  是否配了拦截。`AbstractGroovyScriptEngine` 新增非抽象钩子 `describeRegistration(tx)`
  （默认 = `describeRoute`），注册成功那条改用它；proxy 覆写为带
  `[拦截入口: intercept]` / `[无拦截]`。与 `describeRoute` **分开**是因为后者用于路由冲突
  告警（两个交易并排打印，不能长）。其余五协议行为不变（走默认）。
- **`record.dir` 交易级目录覆盖补文档与测试**：该配置此前只在 `application-proxyServer.yaml`
  注释里提过一句、设计文档未写、也无测试——「功能存在但没人知道、坏了没人发现」那一类。
  已补《06》§5，并强调**必须用绝对路径**（覆盖目录是裸 `Path.of(...)`，
  相对路径会落到进程工作目录，记录散进启动目录甚至污染源码树）。
- **入口模式名三处重复收敛为 `MODES` 单一来源**：原先 switch 分支、未知模式报错文案、
  `printUsage` 清单各写一份，加新模式漏改任一处就出「usage 里列着却报未知模式」的怪象，
  而三者中**只有 switch 有人守**（`check_new_protocol` 查它、测试只覆盖 `parseMode`）。
  现报错文案与 usage 均由 `MODES` 派生，并加两条**双向**一致性守卫
  （MODES↔switch case、MODES↔MODE_DESC），均已验有牙。
  顺带收紧 `check_new_protocol` 的 6a 判据：原 `"<proto>" in 文件内容`
  **抓不到缺失**（switch 的 case 名还留在文件里，宽松匹配假通过——实测确认），
  改为要求出现在 `MODES = List.of(...)` 里。
- **覆盖两条此前无测试的文档承诺**（覆盖率审查定位）：出站头删除语义
  `setHeader(name, null)`（L209）、以及短路记录的响应头转换（`singleToMulti`）。
  后者第一版断言太弱——只断言一个头时「只保留首条」的退化照样绿，
  改为断言两个头都在才真正有牙（`expected:<kept2> but was:<>`）。

### 测试补齐（既有行为补覆盖 + 补文档）

- **TCP 另 4 种 codec 纳入 `e2e_lang_stub` 跨端守门**：此前只压 `fixed-header` + `iso8583`（2/6），
  `length-prefixed`/`delimiter`/`iso8583-raw`/`iso20022` 只在各自语言内自测、从没两端对拍过。
  新增 4 个夹具组（**一组一端口**——同 tcpfix/tcpiso 模型）+ 4 个按分帧的探针，比**整帧字节**并断言
  确是真回显（否则「两端都报错」会假绿）。**实测四者 Go↔Rust 字节一致**；e2e 19→**23**。
- **Rust `httpServer` 补一手单测**：Rust 的 HTTP 服务此前**只有 e2e（Go↔Rust）覆盖、无单测**（TCP/MQ 有）。
  新增 `server::tests` 三例：声明式取值渲染（`${path.x}` / `${query.q:-def}`）、未命中 404、
  脚本交易被全局延时延后（顺带把 Rust 的 HTTP 延时**接线**也端到端测到了，此前只测了算法）。
- **删 `transaction.yaml` ⇒ 路由被移除**：这条行为代码有、注释有，却**既没测也没写进文档**
  ——用户会依赖（"我删了配置，想让这个交易消失"）。新增
  `EngineTransactionRemovalTest` 两条：删配置后路由消失（同组其余交易不受影响）、
  恢复配置后重新注册（移除只是"当前无配置"，不会永久记住"这交易坏过"）。
  已写进《02》§4.2 与《快速开始》运维表。两者均已验有牙
  （把移除逻辑短路掉 → `expected:<null> but was:<MatchResult>`）。
- **入口模式名三处重复收敛为单一来源**（详见「改进」节同位条目）。486 全绿。
- **`Entry` 与《06》§5 补记录字段语义**：`upstreamStatus=0` = **没有转发**（不是「上游返回 0」，
  HTTP 无 0 状态码）；`ok` 判的是**转发**成败（未转发恒 true，哪怕客户端拿到 403）；
  `clientStatus` 才是客户端真正拿到的。此前文档只列字段名，不写这条就会误读。
- **`application-proxyServer.yaml` 补 `intercept:` 说明**：配置文件是使用者第一手材料，
  缺这个项则拦截功能不可发现。含三段目标语义与"抛错不 500"的提示。
- **注释对齐三段式**：`ProxyServerStarter` 类注释「脚本只做观测/改写」→ 三段分工；
  `ProxyIntegrationTest` 的观测脚本注释点明与拦截脚本的区别（两者异常后果相反：
  观测失败仍发上游响应，拦截失败回落静态 upstream）。


### 多语言方向前置：lang/* 骨架与并行腐烂守卫

三条 `lang/*` 通道（Go / Rust / OpenResty）已建分支并搭最小骨架：

- `lang/go`：`internal/api`——服务化层 HTTP/JSON 客户端 + `/__api` 自描述解析，
  `Refresh()` 失败时保留旧快照继续服务。`go vet` 干净、3 测试通过、单文件二进制 161KB；
- `lang/rust`：`src/api` 同构。`cargo test --offline` 7 条全绿、零 warning。
  两处**零依赖的已知边界**写进 README 与模块文档（只支持 http 且非 chunked、
  JSON 只处理固定形状）——代价明说，不是疏漏；
- `lang/openresty`：仅分支，工具链未装（官方 Windows appimage 可补）。

新增 `tools/dev/check_lang.py`：为有骨架的分支开临时 worktree 跑原生构建，
**守住并行腐烂**——wire 契约是 Java 侧与三条 lang 分支的唯一共同语言，
却没有编译器看守，Java 改了字段名要等 Rust 侧下次手工构建才报错。
已验有牙（把 Go 侧 `result` 改名 → check_lang 立刻报构建失败）。

骨架详见两条分支各自的 README；工具链就绪度见《多语言重构/05》§0，
守卫用法见 §0.1。

### 多语言方向前置：引入 ASM 并验证「jar → 服务化」的承重前提

新增 `org.ow2.asm:asm`（9.7.1，内网仓已有、离线可解析），用于扩展 jar 的「发现」——
只读字节码元数据，不加载类、不触发 `<clinit>`。三个承重前提已实测并有牙：

- **方法名 + 描述符可拿**（`/__api` 自描述的数据来源，含 `([B)[B` 映射 base64 的依据）；
- **只读元数据不触发静态块**——用户 jar 的静态副作用不会在「发现阶段」发生，
  这是「坏包就地失败、旧服务毫发无损」的前提（方案最要紧的一条）；
- **public/private 可区分**——只暴露 public 的契约基础。

新增 `AsmScanPremiseTest` 3 条（真实 ASM 调用），`asmScanDoesNotRunClinit` 已验证有牙。
fat jar 含 40 个 ASM 类、打包守卫 2/2。《多语言重构/01》§13 三项前提改「已验证」。

**顺带修掉一个通道级依赖漂移**：三条宿主通道的 `pom.xml` 是 `rebuild_channel` 的
**整份覆盖**文件——main 加了 asm 依赖，通道却只从 main 的树里继承了
`AsmScanPremiseTest`，**依赖没继承**，`mvnw -o test-compile` 报
`程序包org.objectweb.asm不存在`（quarkus 实测复现）。已把属性+依赖按 main 的同样
位置补进三条宿主 pom，三条通道 test-compile 通过、asm 均解析 `9.7.1:compile`
（无 BOM 压版），quarkus 上 7 条扩展测试通过。已验证有牙：删掉刚补的依赖块 →
`clean test-compile` 复现同一报错；补回后通过。
**注意**：非 clean 的增量 test-compile 是**假绿**（源码未变、跳过重编译）——
验有牙必须配 `clean`。**根因未除**：main 以后再新增依赖仍会静默丢，
巡检办法见 `.claude/memory/MEMORY.md`。

### 多语言方向 P0（已开工）：服务化层前三块——发现 / 生命周期 / 自描述

把「jar → HTTP/JSON 零配置服务化」从纸面落到代码。**先做零网络的三个件**
（可纯单测验、不被端口/进程/「模式形态未定」堵住），网络分发与模式接入留待下一步。

- **`ExtensionScanner`**（6 测试）：ASM **只读元数据**发现 public API，
  **不加载类、不触发 `<clinit>`**——这是「坏包就地失败、旧服务毫发无损」的前提
  （用户 jar 的静态副作用不会在发现阶段发生）。暴露规则遵循《01》§4 主线：
  public 且非 Object 自带 ⇒ 暴露；private/`<init>`/`<clinit>`/synthetic/bridge 一律排除。
  坏字节码与「李鬼路径」（jar 条目名与真实类名不符）只返回 null、不抛。
  `(name, descriptor)` 排序是**整个 wire 契约稳定性的源头**——重载编号由它决定。
- **`ExtensionLoader`**（10 测试）：jar 生命周期与交易组 zip 同一套安全模型
  （staging 解压 → 通过后才换加载器 → 坏包就地失败）。变更检测只存内容 SHA-256、
  不存 mtime（touch/复制都会让 mtime 变，终归要落到校验和）。
  **实现中修掉自己引入的一个静默缺陷**：第一版把校验和推进放在「检出变更时」，
  坏包一进来就被记成已加载 ⇒ 下一轮永不重试 ⇒ 旧服务看似活着、实则已无人管。
  改为「只判不写、成功才记」，并开 `recordedChecksums()` 让这条承诺可测。
  已验证有牙（两轮反向注入，报 `expected:<5237980...> but was:<8cfd572...>`）。
- **`ExtensionApiDescriptor`**（8 测试）：`/__api` 自描述 JSON。三条规则：
  重载编号（单叫原名、第二个起 `_2`/`_3`）、**`byte[]` 原样写 `[B`**（base64 的依据，
  与 `RequestRecorder` 体处理同口径）、**常用 JDK 类型给短名**（`String`→`string`、
  `BigDecimal`→`decimal`）——`/__api` 是给 Go/Rust/Lua 看的，`java.lang.String`
  对非 Java 客户端毫无意义。`kwargs` 暂不暴露：参数名只在带 `LocalVariableTable` 时
  才有，为保证输出稳定性只给位置绑定 `args`（契约本就以它为主）。

**两次「断言写错对象」比没写更危险**（给人有守卫的错觉）：
① 稳定性用例最初比「同一 jar 扫两次」，退化排序后依然全绿——同一次扫描当然自洽，
   该比的是**书写顺序不同的两份 class**；② 改成比名字集合后仍全绿——集合恒等，
   咬不住。最终落到「`ping` 必须始终绑定无参、`ping_2` 必须始终绑定 `(int)`」，
   并搬到真正起作用的 scanner 侧（去掉 scanner 排序 →
   `expected:<[ping, rawEcho, version]> but was:<[ping, version, rawEcho]>>`）。
顺带删掉 descriptor 里一行**注释说「不排」、代码却在排**的冗余排序。

测试 **539 全绿**（原 530 + 新增 9：scanner 6 / loader 10 / descriptor 8，扣除重叠）。
进度表见《多语言重构/05》§2.1；**模式命令形态仍未决策**（06 册 D3，不阻塞上述三块）。

### 多语言方向 P0（收尾）：接入 httpServer，端到端跑通

把服务化层接到既有 HTTP 挡板上，**默认关闭**（`hermitix.httpServer.extensionsEnabled`，
环境变量 `HERMITIX_EXT_ENABLED` 可覆盖）。**不开时管道与不加它时逐字节相同**——
这是选「挂现有模式」而非「新增 `--mode=extServer`」的核心理由：现有行为零改变、
一键回退，而命令形态（独立进程 vs 内嵌）本就没定论，先交付能演示的一片。

开了在同一端口多认两条路径（《02》§1.1 主契约）：

```
GET  /__api                     → 自描述 JSON（有哪些类/方法/入参形状）
POST /<类全限定名>/<方法名>       body {"args":[...]} → {"result":...}|{"error":{...}}
```

- **实例方法、static 方法、byte[]（base64）、数值收窄、重载编号寻址**全部经真进程验证
  （`python -m tools.dev.e2e_extensions`，8/8 连过两轮）；
- 只认自己那两条路径、**其余一律续传**——否则交易路由会被它截走（症状：交易突然全 404，
  且只在启用扩展时才出现）。用覆写 `channelRead` 实现，不在 `channelRead0` 里
  `fireChannelRead`：后者有个真坑，`SimpleChannelInboundHandler` 在 `channelRead0`
  返回后自动释放消息体，后续 handler 会拿到 refCnt=0 的 buf（实测
  `IllegalReferenceCountException`）。

**两个被 e2e 抓出的真缺陷**（单测都没抓到）：

- **两套键混用**：`Extension.apis` 以服务名（Java 类全限定名）为键，`loaded()` 以 jar
  名为键，handler 拿 `loaded().get(plan.service())` 必然 null ⇒ `POST` 永远回「服务已卸载」，
  而 dispatch 明明刚找到服务。补 `extensionOf(service)` 遍历查找。
- **e2e 自身两个假绿**：`wait_port` 只等端口通、不等**本进程**（上次残留挡板还占着端口时，
  所有断言都打在旧服务上——症状是"代码全对却各种 404/空"，极具误导）；装载完成标志等错了
  （等的是构造函数打的「已启用」，那时扫描还没跑，`/__api` 当然是空）。均已修。
  另：e2e 最后会把 jar 换成坏包验证**坏包不拖垮旧服务**，跑完必须还原，否则下一轮
  一上手就是坏包、症状与代码缺陷完全一样。

**一次被自己的假设带偏**：`/__api` 空而 `POST` 正常，我先怀疑序列化，加 DIAG 打印才发现
`describeAsJson` 输出完全正确——真相是等待标志竞态。**先取证再改代码**。

**诚实声明的能力边界**：扩展 jar 里的类拥有 JVM 全部能力（文件/网络/线程/反射）——
规则拦截不等于沙箱。配置注释与文档均已写明；要真正隔离需一 jar 一进程（《01》§11）。

测试 559 全绿（新增 4 条放行语义 + 7 条反射调用，均验有牙）。P0 至此可用。

### 多语言方向 · lang/openresty（三块，全部可验证）

`lang/openresty` 从「只有 README」到**三块齐备且各自可验**。分支独立演进（不回 main）。

- **wire 契约解析**（`lua/wire.lua`）：`/__api` 自描述解析 + `lookup()` + `route()`，
  LuaJIT 单测 10 条。夹具用 **Java 侧真实产出**（`lua/fixtures/api-real.json`，
  从 e2e 服务日志逐字抄来）——Go/Rust 都因"用自己的夹具测自己"与 Java 差了一整层
  `services` 而长期没发现，这一支直接拿对方产出做锚。已验证有牙。
- **nginx 入口层**（`conf/nginx.conf`）：前缀反代 + 限流 + 方法过滤。
  `tests/nginx_test.sh` 在 Docker 里起 OpenResty **打真实请求**（不是只跑 `nginx -t`），
  6 条断言含"剥 /api 前缀后到上游""上游 404 透传""经代理 vs 直连字节一致"。
  已验证有牙（注掉剥前缀 → 失败信息直接回显上游收到了 `/api/...`）。
- **与真服务化层联调**（`conf/nginx-integration.conf` + `tests/integration_test.py`）：
  nginx(Docker) → `host.docker.internal:11000` → **真 Java 挡板**，9 条断言全过，
  含"与直连字节一致"。已验证有牙。测试自己起挡板（照 e2e_smoke 姿势）并带端口预检。
- **链条打通到用户 jar**（2026-11-03，合计 13 断言）：测试现建一个真 jar
  （`nz.Tools`，与 main 的 `e2e_extensions.py` 同源）并打开 `extensionsEnabled`，
  然后经 nginx 调它——`{"result":"pong-from-jar"}`、带参 `{"result":1520.4}`、
  业务异常的错误结构透传、`/__api` 列出 jar 里的方法。已验证有牙
  （注掉剥前缀 → 4 条失败，且失败信息直接显示 `/ext/nz.Tools/ping` 到了上游）。
  完整链条：`curl → nginx:18090(容器) → Java httpServer → 扩展服务化层 → 用户 jar 的方法`。

**联调发现一个真冲突并解决**：设计文档把扩展调用放在 `/api/<类>/<方法>`，但**现有交易路由
本来就占用 `/api/`**。共用一个前缀 nginx 无法同时满足（剥了交易全 404，不剥扩展全 404）。
改为按面拆：`/api/...` 给现有交易（原样转发）、`/ext/<类>/<方法>` 给扩展（剥前缀）、
`/__api` 原样。**被挡系统零改动**。02 册 §1.1/§4.1 已按实测更正。

「本机没 Lua 工具链所以不写」的前提被打破——Docker 里有 `openresty/openresty:latest`。
三个环境坑记进 README 与项目记忆：容器里 nginx 必须 `daemon off;`、镜像的 `luajit`
没有 luasocket（假上游要做成同配置的 server 块）、Docker Desktop(WSL2) 下容器访问
宿主机要用 `host.docker.internal`。

### 多语言方向 · 三前端响应保真度（《02》§8 第 3 条）已实测

新增 `tools/dev/parity_check.py`：现建一个共用扩展 jar，分别经 **nginx / Go 客户端 /
Rust 客户端**调同一个方法，断言解出的值一致、nginx 与直连字节一致、数值 shape 一致。
已验证有牙（篡改其中一个前端的返回值 → 立刻失败并打出四方值）。

**它当场抓出一个真缺陷**：Rust 客户端在三前端里唯一不通——nginx 与 Go 都拿到
`{"result":"R:hi"}`，Rust 报 `os error 10060`。根因：Java 服务化层的响应**不带
Connection 头**（HTTP/1.1 默认 keep-alive），服务端不关连接，而客户端用
`read_to_string` 要读到 EOF 才返回，于是干等 read_timeout。改为按 `Content-Length`
精确读 body（没有该头才退回读到 EOF），并补两条回归测试（服务端故意不关 / 真的关），
均验证有牙。**教训**：这是"整条链路只有一个前端不通"的典型症状——先确认请求本身没问题
（用 Python 重放同样的字节），再把范围缩到"读"这一层，别盲目改请求格式。

### 多语言方向 · 热替换期间前端行为（《02》§8 第 4 条）已实测

新增 `python -m tools.dev.restart_check`：起真挡板 + 真扩展 jar，前端持续调用，
中途**替换 jar**（走项目自己的热加载通道，与生产同一条路）。

结果 5/5：**12/12 次调用成功、零悬挂、零"连接被重置"类模糊失败**，且替换后**自愈**
（下一轮即拿到新版本，21ms）。

**顺带把「坏包就地失败、旧服务毫发无损」这条最要紧的安全语义验成了真**：临时把 jar
换成非 zip 字节，12 次调用**全部仍由旧版本成功响应**，挡板日志每轮明确报
「不是有效的 jar（缺少 PK 头）」。也就是说：上传坏包不会搞垮正在服务的扩展——
这正是"jar 不受信却敢让它上线"的前提。

### 多语言方向 · 契约锚 freshness 守卫 + 三处工具真缺陷

**问题**：Go/Rust 的 `api-real.json` 是冻结的 Java 产出样本，它只保证"分支自己的测试
不被自造夹具带偏"，**没有任何东西拿它与真服务化层比对**。Java 改了 `/__api` 形状而
样本没更新时，三条 lang 分支照样全绿，而它们对真实服务的假设已经错了。

新增 `python -m tools.dev.check_lang --anchor`：起真挡板，拿实时 `/__api` 与两份锚
逐一比对，不一致即失败并打出对照与更新步骤。已验证有牙（模拟 Java 改字段名 → 两份
锚同时报不一致）。

**为此先修掉三个工具自身的真缺陷**（都是被这条新路径逼出来的）：
1. `e2e_extensions.build_fixture_jar` 建 jar 时，JDK `jar` 工具把临时文件写去
   **%TEMP%（C:）再 move 到 D:** 的目标——跨盘 `Files.move` 直接失败，而日志只说
   "move 失败"、看不出是盘符问题。改为先建到同盘临时路径再 `shutil.move`；
2. 同函数里 `EXT_DIR.mkdir` 只在 `main()` 做，被单独调用（新 `--build-jar-only`）时
   目标目录不存在、`jar` 退出码 0 但文件没生成。已把 mkdir 移进函数，
   并对"退出 0 但文件没出来"这种情况显式报错（此前会静悄悄拿到 None）；
3. `check_lang` 用 `text=True` 收子进程输出，Windows GBK 解中文/二进制直接
   UnicodeDecodeError。改为 bytes 收、utf-8/replace 自解。

### 文档 · 把「方案阶段、无代码改动」的过期状态改成实况

三条索引性文档仍在用 2026-11-01 的口吻描述多语言方向，而 P0 已交付并联调通过：

- `docs/设计方案/README.md`：「演进方向，**尚未实施** / 方案阶段，无代码改动」
  → 改为「**P0 已交付**」并列明验证证据（e2e 8/8、热替换 5/5、三前端保真 4/4）；
  同时把 01/02 两行里的「gRPC+HTTP」「ServerReflection」改为实况
  （HTTP/JSON 主契约，gRPC 面按离线约束后置）；
- `01-统一服务化层.md` §13：原以"前提待验证"收尾，改成两段——gRPC 面为何仍缺
  （本地仓至今无 `io.grpc:*`，2026-11-03 复核）+ 本节之后长成了什么实现与在哪看证据。

复核过唯一剩下的"未实施"声明（gRPC 的 MethodDescriptor/FileDescriptorProto）
**仍然成立**：无 gRPC 代码、本地仓无 grpc——故保留，只是把上下文写清。

> 这一轮没有新代码，纯状态校正。值得记的是：**索引性文档的"状态"是会过期的判断，
> 不是事实**；代码推进了而它没跟着改，比没有文档更坏——会把后来者引向错误决策
> （本轮之前它还写着"无代码改动、是否启动待判定"）。

### 修复 · Go 客户端把 `1.0` 改成 `1`（三前端保真度抓出）

`parity_check` 补全到 8 种返回形状后当场抓出：同一个返回 `double 1.0` 的方法，
Java / nginx / 直连 / Rust 四方都给 `1.0`，**唯独 Go 给 `1`**。

根因（最小复现）：Go 的 `encoding/json` 默认把数字解成 `float64`，再 `Marshal` 时
`1.0` → `1`；`json.Number` 路线保住 `1.0`。

已修（`lang/go`）：`Call` 的响应解析改用 `json.NewDecoder + UseNumber()`。
**这是公开行为变化**——`Call` 返回值里数字类型从 `float64` 变成 `json.Number`，
`TestClientCall` 原有的 `res.(float64)` 会 panic，已改为按**数值**比对（意图不变）。
新增 `TestNumericLiteralIsPreserved` 钉住字面量保真，已验证有牙。

`parity_check` 同时补全：夹具原本定义 8 种形状却只测 2 种（其余是摆设），
现已 8 种全测、17 断言全绿。
方法论见 memory：**shape 必须真能分叉**——改输入侧往往不分叉（Java 会归一化），
有判别力的是**输出侧的表示差异**。

### 多语言方向 · Go/Rust 挡板从骨架到「完整挡板」（S1~S6 + 五模式）

用户 2026-11-04 定：Go/Rust **自有内核**实现完整挡板（不依赖 `main` 的 Java 代码，交易逻辑用 Lua）。
《08》分期 S1~S6 已交付，此后补齐到**五个可适用模式**（`warServer` 需 JVM，不适用）。

- **S1 骨架/配置**：`--mode=` 解析 + `application*.yaml`（默认 < 基础 < profile）+ `${VAR:default}`
  （**默认值里也支持**）+ 中文日志。
- **S2 交易组**：zip 扫描（mtime 快判 + SHA-256 确认）、zip-slip 防护、**坏包就地失败旧组无损**、
  staging→原子换、`transaction.yaml` 解析、路由索引（字面量 > 模板 > 正则，长者优先）。
- **S3 HTTP**：`net/http` / `axum`；命中→上下文→执行器→响应；404/413；保留头跳过。
- **S4 指标**：`/metrics`（Prometheus）+ `/status`，按接口聚合；组下线丢弃其序列。
- **S5 Lua 引擎**：沙箱（无 `os`/`io`/`require`）、门面（请求/响应白名单）、并发上限→503、
  **超时真中断**（Go 挂 context、Rust 用指令钩子）、静态校验三规则三档（**死循环规则 Go 走 AST、
  Rust 无 AST 故用保守启发式**，运行时钩子兜底）。
- **S6 端到端**：`tools/dev/e2e_lang_stub` 起两个真进程比对。
- **此后补齐**：`_common.zip` 公共库（受限 `require`）；`jobServer`（6 字段 cron 子集 / fixedRate /
  fixedDelay）；`mqServer`（STOMP 1.2，含 Ant 通配订阅）；`tcpServer`（多端口 + **六种 codec**，
  含 ISO8583 域级）；`proxyServer`（转发 + 完整记录 + **拦截**（指定下游/出站头/短路，三态语义）
  + **观测**（读上游、改写客户端响应））。
- **一致性守门**：`e2e_lang_stub` 覆盖 **五模式 14 项**，两语言同入参响应逐字一致。

**过程中抓出的真缺陷**（都靠"两个真进程放一起比"才现形）：Rust 的路径**未解码**（UTF-8 路径参数不一致）；
Rust 的 `cmdId` 字段**漏 serde rename**（cmdId 路由静默退化成端口回落）；Rust 停机时
`connect(0.0.0.0)` 使 `stop()` 永久阻塞；**执行器从空白响应出发**致观测脚本看不到上游；
**记录头名大小写不一致**且 Go 记录缺 `host`；Lua 执行器失败路径**不记日志**（二进制协议里读不出 reason）。

> 已知差异（与 Java 版）：JOB 的 cron 不支持 `L`/`W`/`#` 与第 7 字段「年」；TCP 无 routeKey/连接路由。

### 多语言方向 · P6 门槛实测（TPS ≥ Java 80%）——**Go 侧已达标（~94%）**，Rust 未达

`tools.dev.load_test` 此前只认 Java fat jar，且客户端是 Python（GIL）——P6 门槛（《08》§六 / 《05》§4）
**既测不到、也测不准**。两步补齐：① 加 `--target lang-go` / `lang-rust`（起 lang 挡板的 httpServer，
Lua 夹具 zip + 各自监控端口，服务端 `/_metrics` 交叉核对两边一致）；② 加 `--client go`
（`tools/loadclient`，纯 Go 零依赖、goroutine + 连接复用、**不受 GIL**，能把服务端压到饱和；
输出一行 JSON，附 2xx/4xx/5xx 分档——503 多即脚本池已满）。

**第一轮（Python 客户端，口径受限）**：并发 32/64/128、每级 5s、0 错误：

| 并发 | Java `/api/groupA/ping` | Go `/api/ping` | Rust `/api/ping` |
|---|---|---|---|
| 32 | 23.1k | 16.6k | 16.7k |
| 64 | 24.4k | 16.7k | 17.2k |
| 128 | 24.8k | 16.2k | 17.0k |

三者都在 ~17–25k 走平——**这个上限里有多少是客户端（Python GIL）、多少是服务端，本测分不开**，
故当时只记「当前口径下未达门槛」，不下结论。（→ 已由下一轮的 Go 客户端澄清。）

**第二轮（Go 客户端 `--client go`，非 GIL，能压到底）**：同机、同参数，这回瓶颈回到服务端：

| target | 并发扫描（客户端 req/s） | **服务端封顶** | p50 |
|---|---|---|---|
| Java `http` | 75k→102k→171k→**205k**（c=8/16/32/256） | **~205k** | <0.5ms |
| lang-go | 5.8k→11k→12k（c=1/8/16），再涨并发只出 503 | **~12k** | ~1ms |
| lang-rust | 17k→24k（c=8/16，**debug 构建**），再涨并发只出 503 | **~24k**（debug，见下修正） | ~1ms |

**结论（池化前口径）**：lang-go ≈ Java 的 6%、lang-rust ≈ 12%，差 ~9–17 倍——见下方「池化后」的修正。
（Java 夹具是真跑 Groovy：`/api/groupA/ping` 每次 new 两个类 + 建 JSON，并非空路由。）

**关键现象：lang 端不随并发/核数扩展。** lang-go 吞吐对核数几乎不敏感——
`GOMAXPROCS=1 → 10.3k`、`=4 → 15.4k`、`=20 → 12k`：**单核就是 10k**（≈100µs/请求，与微基准
`Execute ≈83µs` 吻合），加核无益甚至更差 ⇒ Lua 执行基本只吃 ~1 核。疑似与「**每请求新建
LState + 重建沙箱**」的分配/GC 有关：`GOGC=200` 让 lang-go 从 12k 升到 18k（+50%）、`GOGC=off` 更乱。
对照：**不经 Lua 的 404 路由能到 83k**，说明 Go 的 HTTP 层本身可扩，瓶颈在 Lua 执行。

**据此做了 Go 端最大的一处优化并保留：LState 池化复用。** 根因就是「每请求新建 LState + 重建沙箱」——
`-benchmem` 实测**单这一项 = 139KB / 371 allocs per request**；12k req/s × 156KB ≈ **1.9GB/s 垃圾**，
GC 被打满。这也解释了「加核无用」：GC 的代价与核数无关，甚至多核更糟。

改法（`lang/go/internal/script/executor.go`）：`sync.Pool` 池化「已开沙箱库的 LState」；借出时把栈清空，
归还前把 globals **复位回干净库快照**（脚本/门面新增的键删掉、被覆盖的库键还原——防跨交易串味）；
顺带把取原型改为**先 stat 判缓存、命中就不读文件**。

**再进一步**：`sync.Pool` **每次 GC 会被清空**，而本服务分配率高、GC 频繁 ⇒ 池子被反复清空、又回去
新建 VM；改成**带锁空闲表**（跨 GC 存活，上限 = 线程数）后 91.6k → **~99k**（+8%，`GOMAXPROCS=20` 可复现）。

**再再进一步（GC 调优）**：GC 本身仍占 ~20% CPU——实测 GOGC `100→200` 吞吐 +12%、`→800` +19%（单调递增）。
已在 `main.go` 内置 `debug.SetGCPercent(200)`（本服务堆很小、代价可忽略；**操作者显式设 `GOGC` 环境变量则尊重之**）。
→ lang-go 91.6k → **~110k**。

| 指标 | 改前 | 改后 |
|---|---|---|
| `run` 单次（`BenchmarkExecute`） | ~83µs | **~27µs（3×）** |
| 分配 | 156KB / 524 allocs | **18KB / 186 allocs（↓9×）** |
| **服务端吞吐**（`--client go`，pool=256） | ~12k | **~110k（9×）** |

**校验**：Go 测试全绿；新增 `TestGlobalsDoNotLeakAcrossRequests`（A 交易设全局 `leaked`、B 交易读它须为
`nil`；**有牙**——短路 `resetGlobals` 立即失败）与 `TestScriptChangeIsPickedUp`（守 stat 复核失效；
把复核间隔改大即失败）；`e2e_lang_stub` 五模式 **14/14** 逐字一致。**Rust 侧同名两条测试也已补齐**（见下）。
**对 P6**：Java 205k vs lang-go **~110k = 54%**——那时仍未达门槛。

**根因找到并修掉：每请求一次 `os.Stat`（2026-11-05）**。临时加 CPU profile 后一目了然：
`runtime.cgocall` 占 **71%**、`protoFor` 累计 **62.8%**——`protoFor` **每请求对脚本文件 `os.Stat` 一次**
（判 mtime），而 **Windows 上 stat 走 cgocall、是昂贵的系统调用**。**这才是"lang 吃 ~2 核就封顶"的真凶**
（不是锁、不是 GC——先前的怀疑在此推翻）。

改法：**最多每 1s 复核一次 mtime**，期间命中缓存直接返回、不碰文件系统。

| | 改前 | 改后 |
|---|---|---|
| lang-go 吞吐（`--client go`，pool=128） | ~117k | **~211k**（c=128，0 个 503） |
| profile `cgocall` 占比 | 71% | **16%** |
| 同 10s 窗口 CPU 采样 | 211s | **98s**（吞吐更高、CPU 反而减半） |

**→ P6 的 TPS 门槛如今由 Go 满足**：同场同条件对比 **Java 221k vs lang-go 207k = 94%**（> 80%）。
（P99 也过：Go 2.77ms < Java 3.61ms；内存/冷启动 Go 天然占优。）**P6 结论据此翻案。**
（Rust 同病、更重（`run` **每请求 `read_to_string` 整个脚本**），**已跟进四步**：① 缓存脚本源 → 28.5k → ~69k；
② **池化 Lua VM**（此前每请求新建、release ~32µs/次）→ ~86k；③ **门面预建**（A1 同法）→ ~103k；
④ **编译块缓存**（池化的 VM 上复用已编译 chunk，免每请求重新解析）→ **~112k（+9%）**。
累计 **28.5k → ~112k（3.9×）**，达 Java 的 **~51%**——仍远未达 80%。

**根因已定位（2026-11-05，不用 profiler 的三招；下列量为第④步之前）**：
① **读进程 CPU 时间**：Rust ~65k TPS 时烧 **12.7 核**（≈195µs CPU/请求，隔离才 ~25.6µs ⇒ **7.6×**）——**在烧不在等**。
② **挂计数分配器**（零依赖）：**每请求 ~223 次分配 / ~23KB**（≈1.6GB/s）——Windows 系统 malloc 高并发争用、烧 CPU。
③ **并发分层扫描**（c=1 无争用）：**404 无脚本 28µs（HTTP 层）+ 脚本路径再 +62µs = 90µs**；而**隔离 `run` 才 25.6µs**
⇒ **服务端脚本路径比隔离多 ~36µs**（未拆解）；并发升高再加 ~75µs 争用。
⇒ **Rust 的余量是三处分布**（HTTP 28µs + 脚本额外 ~36µs + 争用 ~75µs），**不是单一根因**。
差 Go 的关键在**分配器**（Go 也分 ~186 次，但**按 P 分片、能扩**）。
修法：换分配器。**已做（2026-11-05）**：加 `mimalloc`（Cargo.toml，静态链接，离线构建仍可）——
**A/B 实测（同代码、c=64）：101.2k → 105.7k（+4.5%）、cpu/req 114 → 99µs（−13%）**。
**诚实更正**：先前写「本机离线、registry 无该 crate，加不了」是**错的**——本机**能连外网**（推送 gitee 成功即是证），
cargo 走 `tuna` 镜像，`cargo add mimalloc` 一次即成。「离线」是**产品的运行要求**，不是**本机的构建现实**，我把两者混了。

**再进一步（分层实测 `handle` 内，2026-11-05）**：c=1 无争用下——**建上下文 2.8µs + 执行脚本 34.5µs + 写响应 2.4µs**
（`handle` 内共 ~40µs）。**⇒ 上下文构建不是问题（只有 2.8µs，先前怀疑的"header `to_lowercase` "被实测否定）**；
`run` 是 `handle` 内的绝对大头。**`handle` 之外还有 ~45µs**（HTTP 层 hyper/tokio + 可能的 worker 自旋）——
**那才是下一步该量/该动的地方**（c=16 时 exec 涨到 43.5µs，即争用叠加）。

**决定性对照（每请求 CPU，c=1 → 高并发）**：Go **83µs → 44µs**（随负载**下降**＝无争用，固定开销被摊薄）；
Rust **87µs → 195µs**（随负载**上升**＝**争用**）。⇒ 两者每请求的活儿其实差不多，**差的是「能不能扩」**——
**再次指向分配器**（唯一的不对称：Go 按 P 分片、Rust 走 Windows 全局 malloc）。
（lang-rust 试过同样的池化只 +10%：`run` **隔离**实测 ~178µs/请求（建 Lua 54µs + 门面表 ~10µs + 其余），
而服务端 ~600µs/请求（~3.4× 放大）——是**并发争用**，且池化 LState、去掉 `chrono::Local::now()`
都无改善、**未定位**（Rust 的 Lua 层本身只占 ~1/3）；收益不抵复杂度，故 Rust 侧池化**未采纳**。
lang-rust ~24k。**⚠ 口径修正**：该 24k 是**没加 `--release` 的 debug 构建**——Java 走 JIT、Go 的
`go build` 默认优化，Rust debug **不优化**，本就不是公平对比。`load_test` 已改为 `cargo build --release`；
release 下 lang-rust 封顶 **~30k**（平顶，加并发只增延迟）= Java 的 **~15%**——结论不变，仍远未达 80%。）

**另修一处 Rust 侧「配置失真」**：脚本执行原先**直接在 tokio worker 上跑**（阻塞 worker）⇒ 并发被
**worker 数**静默封顶——实测 `scriptThreads=64`、客户端并发 256 时 **0 个 503**（说明并发根本没到 64），
`scriptThreads` 一旦超过 worker 数就**形同虚设**（同类问题：Java 版 `idleSeconds` 也是"有参数、没法用"）。
已改为 `tokio::task::spawn_blocking`（移到阻塞线程池）——`scriptThreads` 现在**真正生效**（并发超限即 503，
与 Go 口径一致）。**吞吐不变**（~28.5k 是另一条资源上限，未定位）。

夹具**等价但非同份**：Java 打 Groovy 样例 `/api/groupA/ping`，lang 打 Lua 夹具 `/api/ping`——
都是「一条字面量路由 → 脚本 → JSON 响应」，但脚本语言/样例不同，严格说不是同一 workload。

**成本分解（`lang/go/internal/script/bench_test.go`，`-benchtime` 固定次数 + 多轮取 min/median，可复跑）**：

| 项 | ns/op | 占 `Execute` |
|---|---|---|
| `Execute`（全路径；此为**池化前**，池化后 ~27µs） | ~83µs | 100% |
| **新建 LState + 开沙箱库** | ~35µs | ~42% |
| **执行器机制**（goroutine + 通道 + select） | ~1µs | ~1% |
| 脚本**解析**（`LoadString`） | ~45µs | 缓存后免 |
| `time.After(30s)`（曾怀疑它泄漏计时器） | 0.17µs | — **排除** |

**据此做了一处优化并保留**：Go 侧加**编译结果缓存**（mtime+size 判失效、`NewFunctionFromProto` 复用）。
A/B 实测（关掉缓存强制每次解析）：`Execute` **128µs → 83µs（min）**、`RunOnly` 126 → 74µs —— **约 −35%**
（早期记的 −58% 同样受噪声夸大）。

> **口径修正（2026-11-04）**：上表早期版本写 `Execute ~229µs`、`机制 ~100µs`——那是**噪声**。
> 本机同一 bench 单次 `Execute` 在 77–160µs 间跳，**任何「两个 bench 相减」都不可信**。
> 改为**直接量**：`goroutine + 有界通道 + select + time.After(30s)` 往返 ≈ **0.94µs**（20 万次取 min），
> 长驻 worker ping-pong ≈ 0.44µs；Threads=1 下 `Execute − RunOnly` ≈ **5–10µs**（n=20，min/median）。
> 即机制**从来不是**大头。

**但要分清它证明了什么**：解析**确实是**服务端 CPU 的一大块（先前据端到端压测「无差别」判断它
不是瓶颈，那个判断**口径错了**——见下）；而**端到端压测看不到这份收益**，因为客户端是 Python（GIL）、
服务端根本没跑满（16 槽 × 83µs ≈ 190k 容量，客户端只给 16k）。**省的是服务端 CPU，不是客户端吞吐**，
所以**不能据此说 P6 门槛已过**。

**另一次排除**：`--lang-threads 64`（`tools.dev.load_test` 新增的调参入口，与 JVM `--server-arg` 对等）
→ 15.0k / 15.9k，**无改善** ⇒ 不是业务池槽位不够。

**执行器机制（原第①项）已查、并否定**：按上面的直接量，机制仅 ~1µs。仍实现了「固定 worker 池」
版本做 A/B 以求证实：单线程 `Execute` min 83 → 77µs、median 90 → 86µs（~6%），但**并发下**
（`NumCPU` 线程、Threads=NumCPU）**反而略差**（min 73 → 77µs）——真实负载下**无收益**。
故 **worker 池不采纳、已 revert**（改动存 `git stash@{0}` 备查）。

**后续（按性价比排）**：① ~~执行器机制那 ~100µs~~ **已查并否定**；② ~~压测客户端换**非 GIL**~~
**已做**（`--client go`）；③ ~~Go 侧「每请求新建 LState + 沙箱」~~ **已做**（LState 池化，12k→97k，见上）；
④ ~~Rust 侧同源~~ **试过、未采纳**（只 +10%；Rust 瓶颈在 Lua 层之外，未定位——见上）。

### 目录与构建重构：分支 → 子目录 → 按实现分桶 `impl/`（2026-11-05/06）

**目标**（用户提）：让"分支方向"不再散成 Git 分支、代码不再散落顶层。

- **宿主方向：四条 `framework/*` 分支 → `impl/java/framework/<宿主>/`**。宿主增量只有「一个入口类 +
  pom 宿主段」，改用 `impl/java/pom.xml` 的 **`-P<宿主>` profile** 承载（`build-helper:add-source`
  挂源码根 + 宿主依赖 + `${hermitix.mainClass}` 覆盖 shade 入口）。默认构建 = 纯 Netty、零宿主依赖。
  退役 `tools/dev/rebuild_channel.py`、`git_helper push-all` 精简为「推 main + tag」。
- **quarkus profile 的坑**：profile 的插件在 effective-pom 里排在主 build 之后，`quarkus:build` 按默认
  `package` 会**晚于 shade** → shade 先把 target jar 换成 uber-jar，增量化把「uber-jar + 各依赖」同时当
  输入 → smallrye ServiceLoader 报「not a subtype」而崩。绑 `prepare-package`（早于 shade）即解。
- **按实现分桶 `impl/`**：`impl/java/`（pom/mvnw/.mvn/src/framework）+ `impl/{go,rust,openresty}` +
  `impl/testdata`；`tools/scripts/docs/wars` 留仓库根（跨实现共享 / 与运行期 CWD 契约绑定）。
  关键坑：pom 迁入 `impl/java` 后 surefire 默认测试 CWD=`${basedir}` → 加
  `<workingDirectory>${project.basedir}/../..</workingDirectory>` 并改 3 处测试字面量；
  `.gitignore`/`.gitattributes` 的根锚定项须与移动同 commit。
- **文档按「角色」组织**：`docs/README.md` 改角色导航表，各分册头部标「读者：<角色>」。
- **顺手修** `tools/build.py` 漏 `import subprocess` + `java` 不在 PATH（新增 `paths.java_exe()` 解析）。
- 验证：559 测试 · check_packaging 2/2 · check_lang 3/3(+anchor) · parity_check 17/17 · restart_check 5/5 ·
  e2e_extensions 8/8 · e2e_lang_stub 6/6 · e2e_smoke 14/14 · 三宿主打包 + 启动冒烟。

### 工具链与守卫（2026-11-09）

主题：重命名收尾 + 「守卫自身的一致性」体检。起因是 disguiser → hermitix 全量重命名后
源码与 zip 交易组已干净，但 git 视野之外仍有残留；清点过程中连带发现若干守卫自身的缺陷。

- **重命名残留清零**：`.idea/runConfigurations` 五个模式的 `MAIN_CLASS_NAME` 写死旧类名
  `DisguiserApplication`（IDEA 点 Run 即 ClassNotFound）、`.idea/workspace.xml` 的 Maven
  executor / Quarkus run configuration / recent 路径、`AbstractServerStarter` 注释里的
  `disguise.scriptValidation`、`tools/loadclient/go.mod` 的 `module disguiser/loadclient`、
  以及被 `.gitignore` 显式跟踪的 `wars/demo-war.war`（就地重写 zip 条目、保留时间戳）。
  → 教训：`.idea/` 与 `.tmp/` 默认被 gitignore，**"源码干净"不等于"工具链可用"**。
- **重命名工具防自我改写**：`rename_project.py` 新增排除 `docs/项目重命名-hermitix.md`——
  该文档记录「旧 → 新」映射，被工具遍历时两列同时被替换，退化成「hermitix → hermitix」
  读不通（已按原始映射表重写）。顺带修 `main()` 里 `changed`/`total_hits` 重复声明。
- **新增 `python -m tools.dev.check_all`**：把 packaging / docs / new_protocol / check_lang /
  e2e_smoke 串成一键自证。**本仓库无任何 CI 配置**，此前必跑项散在 CONTRIBUTING 里、
  漏跑一条没有东西会响。子进程隔离跑（各守卫 import 时会 reconfigure stdout / 改环境变量），
  统计与退出码同源于同一列表。
- **守卫缺陷修复**（都是反向注入实测复现，非阅读推断）：
  - `check_new_protocol` 6a 只查基线入口，漏了三个宿主 `boot/*Application` 的**各自**
    `switch(mode)`——记忆里 proxyServer 曾三通道全漏。补查四入口，并修好「状态 PASS 但
    明细有缺口、exit 1」三者自相矛盾（`ok_any` 的「任一满足」语义不适用「全部满足」）。
  - `check_packaging` 统计与退出码是两套真相源（`all_ok` vs `results`），注入一次即见
    「2/2 通过」而 exit 1；`check_no_stale_static` 在 jar 不存在时还是**无声失败**
    （裸 `return False`、一行不 emit）。收敛为单一来源 + 补 emit。
- **`tools.run` 监控端口预检**：19999 被占时报出占用者 PID 并 exit 2。Java 侧 bind 失败
  只打一行 ERROR 不退出（`AbstractServerStarter` 用 `catch (Exception e) { log.error }`
  吞掉 `MetricsHttpServer.start()` 的抛出），服务看着活着却拿不到指标、或读到旧进程的指标。
- **`e2e_smoke` 起进程前预检目标端口**：端口被占时旧进程仍在服务，`wait_port` 立刻返回 True，
  业务断言全打到旧进程上——**测试"通过"而验的不是本次 jar**。记一项 FAIL 并指出 PID
  （不抛异常：`main()` 无 try 包裹，抛异常会让后面几个模式全不测）。
- **`e2e_smoke` JOB 检查去死等**：`time.sleep(5)` 改轮询 `wait_log`（标志实测 1.11s 出现），
  整轮 **12.2s → 8.3s**；超时显式给 6s，否则失败路径会从 15s 拖到 22.4s。
- **`tools/utils/paths.py` `CONFIG_FILES` 由 `RUN_MODES` 派生**：手写两份模式清单导致
  proxyServer 曾不在表里（`get_config_path` 会静默兜底到通用 `application.yaml`）。
  历史注释记着「原四份手写一份硬编码清单，加 proxyServer 时改了三通漏一通」。
- 验证（均在上述改动后实跑）：`check_all` **5/5** · 592 单测全绿 · e2e_smoke 14-14 ·
  check_new_protocol 6-6 · check_packaging 2-2（含篡改真实 jar 的反向注入）。

## 0.1.2（未单独发布，并入 1.0.0）

0.1.1 之后的代码走查与文档重构。版本号三处未升（发布时统一升）。

### 重构（行为不变，全部经 473 测试 + e2e 11-11 验证）

> 本节数字为**重构完成时**的口径；随后的 1.0.0 新增把它推到 477（见上）。

- **三引擎重复的 `scanAll` 包裹收敛为基类钩子** `rebuildIndexes()`：HTTP/MQ/TCP 原先各写一份
  **逐字相同**的 `scanAll() { super.scanAll(); rebuildIndex(); }`（滑动窗口查重发现）——
  三处同样的包裹，将来改扫描流程要惦记三处都别漏。现改为基类在 `scanAll()` 末尾、
  `notifyEndpointChange()` 之前调用 `rebuildIndexes()`（默认空实现），协议只覆写实现体。
  PROXY/JOB 无索引、走默认，零成本。**顺序安全性已核**：`notifyEndpointChange` 从交易表直接
  构建端点、TCP 的 `onEndpointsChanged` 也只吃 endpoints 形参，都不读路由索引——故先后无关。
  行为保持已有测试守护：把 HTTP 的覆写改成空实现 → **40 个测试失败**。

- **Starter 样板上提**：六个 Starter 的 `configProfile()`（恒等于 `profileKey()`）与
  `defaultScriptDir()`（恒等于 `scripts/<profileKey>`）上提为基类默认实现，删 12 处 override；
  Http/Mq/Proxy 的 `createBootstrap()/shutdown()` 亦逐字重复（滑动窗口发现），上提基类
  （`protected bootstrap` 字段 + 默认实现，未设字段时 fail-fast）。**命名规范今后只改一处**。
- **拆两处真长方法**：`TcpServerStarter.onEndpointsChanged`（~86 行）拆为 `buildPortMap` /
  `closeStalePorts` / `startNewPorts` / `newBootstrapFor` / `startBootstrapAsync`（主方法剩 8 行）；
  `AbstractGroovyScriptEngine.processCommonZip`（~71 行）按「common 删除 / 变更」拆两分支。
  所有注释与不变式原样保留。
- **删三个死方法**：`ProxyGroovyScriptEngine` 的 `allTransactions` / `getDefaultUpstream` /
  `isDefaultRecordEnabled`（零调用点，覆盖率审查定位）。

### 修复

- **`.scratch/` 未被忽略**：`docs/agents/issue-tracker.md` 明写"不进版本控制（如未忽略请勿提交）"，
  但 `.gitignore` 里没有它 → `git add -A` 会误收本地草稿与 issue。已补。
- **文档脚本 API 名写错**：《快速开始》§2 的 HTTP 行写 `request.getBodyText`，实际 API 为
  `getBody()`（联调工程师照文档写会吃 `MissingMethodException`——运行前不可见）。修后全量核对
  13 个 `request./response.` 方法、10 个 `hermitix.*` 配置键，均与代码一致。

### 改进

- **`git_helper` 增 `probe` / `push-all`，`push` 默认先探活**：内网 gogs 常断，原先对着连不上
  的远端空等约 2 秒（本会话累积十余次）。`push-all` 一条命令推 main + 全部 tag + 四条
  `framework/*`（lease 值现取，避免陈旧值被拒）。

### 文档

- **设计文档重构**（11 处与代码不匹配清零 + 结构降门槛）：架构图/分层表/平台一图补代理挡板；
  《00》版本 v1.0 → 0.1.1、JOB 签名描述由已废弃的 `identityHashCode` 改为引用判等；
  4 处"五协议"→ 六；README 测试数 430→473；《02》§4.3 扩展点表补 PROXY。
- **《00》§7 阅读指引**改为「我是谁 / 要解决什么 → 读哪里」五角色导航表。
- **《02》新协议接入清单**从第 167 行提为 §2，并指向 `server/proxy/` 作完整样例。
- **《02》§3 补「模板方法」导读**：三层职责图 + 数据流/控制流（此前只说有哪些钩子，
  没说谁调用谁、为何分层——最难懂的一段）。
- **《06》补请求头转发口径**：Host 改写 + 逐跳头剥离（RFC 7230 §6.1）。
- **走查纪律附录 C.4 基线** 444/9-9 → 473/11-11（纪律文档自身失真的反讽）。
- **`agents/issue-tracker.md`** 补「重构/走查方案的落点」约定。

## 0.1.1（2026-10-31）

### 修复

- **代理出站连接的异常路径漏关**：`UpstreamClient` 的 `exceptionCaught` 只 `fail()` 未
  `ctx.close()`，而上游解码错/响应中途重置等异常会走这条路径 → 出站 Channel 悬着不关，
  反复出错时 FD 持续累积（出站用共享 worker 组，泄漏拖垮整个进程）。
  另两条终止路径（读超时、正常读完）本就关闭，此路径补齐关闭。
  （新增 `upstreamGarbageReturns502` 覆盖该路径的 502 行为；关闭动作本身属代码级一致性，
  测试拿不到出站 Channel 故不断言。）
- **代理埋点异常路径漏 end**：`handleOnBusinessThread` 的 `metrics.end` 原在方法末尾
  而非 `finally`——中途任何意外异常都会跳过它，且 `submitRaw` 只记日志不重抛 →
  `inFlight` 只增不减（静默泄漏）。改为 `try/finally` 收口，并加兜底回 502。
  `channelRead0` 亦调整为先建上下文再 `begin`（避免 `buildContext` 抛异常时留下未配对的 begin）。
- **代理转发 hop-by-hop 头**（RFC 7230 §6.1）：`Connection`/`Keep-Alive`/`TE`/`Trailer`/
  `Transfer-Encoding`/`Upgrade`/`Proxy-Authenticate`/**`Proxy-Authorization`** 原样转给了上游。
  其中 `Proxy-Authorization` 会把**本代理凭证泄漏给上游**（实测：禁用剥离后上游收到
  `pauth=Basic c2VjcmV0`）。改为转发前剥离逐跳头。

## 0.1.0（2026-10-31）

**新增第六种挡板模式 `--mode=proxyServer`：HTTP 正向代理挡板**（`server/proxy/` + `server/engine/proxy/`）。
被测系统把请求发给挡板，挡板转发到配置的上游，并**完整记录请求与响应全过程**；用于联调/压测中
置于被测系统与真实服务之间抓真实报文。

- **转发与观测解耦**：事件线程只做路由+埋点+提交业务池；转发/观测/记录/回写全在业务线程。
  脚本（如配置了）可读上游响应、可改写要发回客户端的响应；**脚本超时/异常只让观测失败，
  上游响应仍按原样回发**——转发不依赖脚本。
- **上游两级配置**：交易级 `transaction.yaml` 的 `upstream` 节 > 全局 `hermitix.proxyServer.defaultUpstream`
  （**默认留空**：填了会让"纯观测"档失效）。两级皆无 = 纯观测（只记录、不转发，回 200）。
- **记录**：行式 JSON（`<脚本目录>/records/<组>/records-yyyy-MM-dd.jsonl`），体一律 Base64（二进制安全）；
  单文件超 8MB 停写并告警、历史超 14 天删最旧（对齐 logback `totalSizeCap` 思路）；
  任何 IO 失败只告警不上抛——记录是附属功能，不能搞垮转发主链路。
- **设计文档**：《挡板运行时/06-代理挡板》+ 限制 P-1~P-5（按请求建连不池化 / 仅 http 无 TLS /
  不支持 CONNECT 与 WebSocket / 记录尽力而为 / 上下游两套体上限 / 脚本 setHeader 仅单值）。
- **缺省回发**：上游 OK 且脚本未改时，状态码 + 响应体 + **响应头**（Content-Type/Set-Cookie/
  Location 等，代理自管的长度/连接/分块头除外）都透传给客户端；脚本 setHeader 可覆盖。
- **多值头**：请求/响应/记录全程用多值 `Map<String,List<String>>`，同名头（Set-Cookie/Cookie/Accept）不压成单值。
- **测试**：471 全绿（新增 27 条：引擎 6 / pipeline 3 / 记录器 5 / 真实端口集成 12 / 多值头 1）；
  `python -m tools.dev.check_new_protocol proxyServer` 六项全 PASS。

开发中修掉四个自己引入的缺陷（均由新增测试暴露）：记录器历史清理是死代码（文件名前缀未剥）、
**同名多值头被压成单值**（`flatHeaders` 只取首值——探测确认上游只收到 `[one]`；修后全程多值）、
**上游响应头未透传**（客户端拿到"有体无型"的响应——补 `upstreamHeadersForwarded` 测试当场证实
`Content-Type` 为 null，修后透传；脚本 setHeader 仍可覆盖）、
转发阻塞在事件线程导致全部 502（重构为业务池模型，契约写进 `ScriptExecutor.submitRaw` javadoc）。

## 0.0.4（2026-10-30）

代码走查发现并修复两处**静默出错**缺陷 + 一处工具链死代码。版本号三处（pom / `application.yaml` /
`PlatformVersion`）**已齐升至 0.0.4**（`VersionConsistencyTest` 钉住三者一致）。

**已验证**：单测/集成 444 全绿；`clean package` 后 e2e 冒烟 **9/9 通过**（**0.0.4 真 fat jar** +
真实 `--mode` 入口，日志确认版本 0.0.4 在跑；HTTP 200/404 + `/metrics` 接口标签 + MQ STOMP 收发 +
TCP fixed-header 回显 + JOB 周期触发 + WAR 部署 200），起停无残留进程、端口全释放。
`check_packaging` 2/2 通过（`Multi-Release: true`、无已删静态资源残留）。

**覆盖率**：改动相关 7 类合计 **行 89% / 分支 80%**，且 `METHOD_MISSED=0`——
`Metrics` 98%、`JobScheduler` 93%、`AbstractServerStarter` 89%、`CronExpression` 89%、
`AbstractGroovyScriptEngine` 86%、`ScriptValidator` 81%（分支 57% 最低，
其分支多为"判据不命中"的否定路径，与已知穿透写法同源）。
四通道各跑 443 全绿，且 micronaut/quarkus 均核对 netty 四模块同为 `4.1.115.Final`（无混装）；
quarkus 双路径（fat jar → Netty 入口 / `quarkus-run.jar` → QuarkusEntryPoint）均实测通过。

### 修复

- **`/metrics` 僵尸序列**：交易组卸载（zip 删除 / 同名 zip 替换 / `_common.zip` 变更导致全量重建）后，
  `(group, transaction)` 时间序列永久残留在 `/metrics`——反复替换交易组即累积僵尸 series
  （采集端拉到的指标永不消失）且内存缓增。新增 `Metrics.forgetGroup(group)`，由引擎在三条
  组卸载路径调用，经 `AbstractServerStarter` 注入、四协议统一生效（基类构造器不变）。
- **JobScheduler 签名哈希碰撞**：以 `System.identityHashCode` 作任务变更签名，哈希会碰撞，
  两个不同交易对象可能同值 ⇒ 交易已重建却判"未变化" ⇒ **脚本更新后仍继续跑旧逻辑**。
  改为身份键（`IdentityHashMap` + 自增序号，引用判等），访问点均在 `synchronized` 内。

### 改进

- **maven.py 多编码回退死代码**：`bytes.decode(enc, errors='replace')` 永不抛
  `UnicodeDecodeError`，故原循环里 UTF-8 之后的 GBK/cp936 回退永不执行。
  改为严格优先、`replace` 仅兜底（`_smart_decode`）。
  **注意**：日志文件本身编码正确（`logback.xml` 已显式 UTF-8，实测 `logs/service.log`
  536 行中文 `utf8_strict=OK`、FFFD=0）；控制台乱码源于本机 git-bash 代码页，非本项可修。
- **ConfigLoaderTest 去掉版本字面量**：原在 3 处断言硬写 `"0.0.3"`，本次升版本时当场失败
  （`VersionConsistencyTest` 只守三处正规位置，守不住测试里的字面量）。
  改为读 `PlatformVersion.VALUE`，以后升版本不再牵连测试。

### 测试

- **`GroupMetricsLifecycleTest`**（4 条）：为 `/metrics` 僵尸序列修复补测试——三条卸载路径
  （zip 删除 / 同名 zip 替换 / `_common.zip` 变更）+ 未注入 Metrics 时静默跳过。
  **已验证去掉修复即 3/4 失败**，是真回归守卫。
- **`ServerStarterLifecycleTest.starterInjectsMetricsIntoEngine`**（1 条）：钉住**真实装配路径**——
  四协议 Starter 都必须把 Metrics 注入引擎。`GroupMetricsLifecycleTest` 只验证引擎拿到
  Metrics 后的行为，没验证 Starter 真的会注入；漏注入不报错、只是静默少删僵尸序列。
  已验证去掉注入行即失败。
- **`JobIntegrationTest.signatureUsesIdentityNotHashCode`**（1 条）：钉住签名判据的不变量
  （同对象恒等、不同对象必不等），防止将来把签名改成"看似唯一实则不然"的判据
  （mtime / name 字符串等）。
  **诚实说明**：`identityHashCode` 碰撞无法在测试里稳定复现，故本条**不是那个 bug 的
  回归守卫**——已验证把实现改回 `identityHashCode` 后它依然通过。修掉的碰撞风险
  靠代码评审与不变量断言共同保，而非单测。
- **`ScriptValidatorTest$KnownBypass`**（5 条）：把《02》§3.4 声明的每条穿透写法钉成
  可执行事实（含反例"闭包内直呼仍拦得住"）——将来收紧判据时测试立刻反映，
  文档不会与实现悄悄漂移。

### 文档

- 《监控指标》补序列生命周期：组卸载即遗忘该组序列，附三条触发路径与注入方式。
- 《JOB 挡板》调度模型签名口径由 `identityHashCode` 改为稳定身份键，并说明碰撞后果。
- 《运行时骨架与脚本引擎》§3.4 补**已知可穿透写法表**：经变量转手 / GString 动态方法名 /
  反射等为何穿透（"按名字识别 + AST 只到 CONVERSION"两个前提的必然结果），
  并说明这些**不是缺陷**、收紧到类型解析的代价，以及需要不受信运行时的正确出路（独立进程隔离）。

## 0.0.3（2026-10-13）

0.0.2 发布之后的生产护栏增补（`0893e12..a6cbf7a`）。

### 新增

- **读空闲回收护栏**：Netty child pipeline 加读空闲检测，无数据到达超时即关连接
  ——防慢连接/僵尸连接无限占用 worker 线程，对五种协议统一生效。
  MQ 长空闲（客户端未做应用层心跳）也会被回收。
  **阈值当前硬编码 300s、无配置项**（`AbstractNettyServerBootstrap` 的 5 参构造是留给
  「要改阈值的人」的入口，但生产路径都走 4 参构造、恒为 300）。
  早前此条目写「`idleSeconds=0` 可关闭」是**错误承诺**——用户没有任何办法改它，
  已按实测更正。要改成可配置需动 10 处构造点，属独立议题。

### 改进

- **日志容量上限**：logback 轮转加 `totalSizeCap=2GB`，30 天历史超限清最旧——
  防磁盘被日志写满。

## 0.0.2（2026-10-13）

三天质量与体验工作线的成果（35 个提交，`5d60fb4..5fae6b1`）。

### 新增

- **JVM 基础指标**：`/metrics` 暴露内存（heap/nonheap used/max）/ 线程（当前/峰值）/
  GC（按收集器分序列，`time_seconds` 秒制便于 rate() 求导）——JDK 内置 MXBean，零依赖。
- **`check_new_protocol` 工具**：新协议接入完整性检查器，对照《平台公共/02》§7 六步清单
  核对骨架要素（含 job/war 架构豁免），缺哪项指哪项。
- **《快速开始》文档**：面向联调工程师的最短路径（第一个交易→打包→验证）、五模式要点、
  运维口、校验红线、常见问题排查（按日志关键行定位）——全部关键行为经真实进程实测。
- **MQ/JOB/HTTP Starter 轻量生命周期单测**：五模式 Starter 测试对齐；MQ 订阅表
  生命周期单测（M-2 闭环）。

### 修复

- **Runtime.halt/exit 绕过校验**：与 System.exit 同罪（杀整个挡板进程）此前可绕过；
  含全限定名（`java.lang.Runtime`，AST 上是 PropertyExpression）与静态风格直呼；
  strict/warn/off 三档行为不变。
- **监控端点 bind 失败线程泄漏**：端口被占时启动失败，刚建的 boss/worker 线程组
  不关闭——上层只记日志不调 stop，线程永久泄漏；现失败路径先自清理再抛出。
- **e2e 冒烟启动竞态**：`wait_port` 只等端口监听，但路由注册在另一线程（窗口数百毫秒）
  ——现等日志「热加载已启动」再发请求；TCP 端口随交易组注册天然免疫。
- **quarkus 通道三重修复**：JBoss SLF4J provider 抢占导致 `java -jar` 零日志输出
  （shade filter 剥 `org/slf4j/impl`；不能用 exclusions——quarkus-run 启动器必需
  jboss-logmanager）；`@QuarkusMain` 缺失导致 args 不透传（宿主路径「未知启动模式」）。
- **空组静默**：zip 多包一层组名目录（`mygroup/pay/` 而非 `pay/`）时解压成功但零注册、
  零提示——现打 WARN 明示最常见原因。
- **CodecFactory 报错无名单**：写错 codec 类型名（如驼峰 `fixedHeader`）只报「未知」——
  现带六种合法值与 kebab-case 提示。
- **cov.py 中文乱码**：唯一没接 UTF-8 环境的 Python 工具，表头在 GBK 控制台乱码。

### 改进

- **监控 worker 线程自适应**：`max(2, CPU/2)`（原固定 1），多核下并发刮取更稳。
- **git_helper add 目录批量用法**：提示语可发现化（`add src/main/java` 一条替代逐文件列）。

### 文档

- **五通道压测对比**：宿主框架不进数据面，TPS 极差 <2%（39.2k–39.9k）；三协议并发拐点
  入档（HTTP 8 并发吃满 / TCP 128 未顶 / MQ 64 见顶）。
- **走查对齐**：6 个悬空限制编号补录（L-3/T-1~T-6/J-4）；配置速查表补三件套；
  IP/端口等 4 处事实纠偏；「热加载」术语全库统一（41 处）；校验能力边界诚实声明
  （规则拦截≠沙箱，脚本为 Groovy 全能力、交易组为受信任交付物）。
- **分支命名规范收录重建实战守则**：完整 ref 路径（防 refname 歧义假同步）、
  quarkus 双路径验证、重建后工作区检查。

## 0.0.1（2026-10-09 之前）

初始基线：五协议挡板运行时（HTTP/TCP/MQ/JOB/WAR）+ 共享地基（骨架/Groovy 引擎/
配置加载/监控）+ 四框架开发通道 + Python 工具链。设计文档见 `docs/设计方案/`。
