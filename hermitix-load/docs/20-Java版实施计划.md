# Java 版重构实施计划（分支 java-impl）

> 状态：v1.0（2026-11-10 立项）
> 上级文档：`docs/12-Java-Rust实现方案.md`（双轨方案，阶段 1–5）
> 本级：只记录**本分支**的落地顺序、验收点、以及每次"推翻自己"的记录。
> 分支纪律：Go 主线在 `main`，本分支只做 Java 实现，**不回合并**。
> 迁移过程中 `main` 始终保持可交付（docs/12 的三个前提约束之一）。

## 0. 立项前的四项实测（不是照抄 docs/12，是重新量一遍）

docs/12 v1.0 写于 2026-11-09，其中若干结论建立在"本机没有 X"之上。
**环境是会变的，前提变了结论就要重判。**

| 项 | docs/12 v1.0 记录 | 本次实测 | 结论 |
|---|---|---|---|
| C 工具链 | 没有 gcc | **有**（WinLibs MinGW-W64，gcc 16.2.0） | 已变，但与本分支无关 |
| GTK4 运行时 | 原先没有 | **已装**（gvsbuild，GTK 4.24.1） | 已变，与本分支无关 |
| JDK | 未测 | **GraalVM CE 25.0.2**（`~/.jdks/`） | ✅ 满足 docs/12 §2.1 的 JDK 21+ 要求 |
| luaj 协程 | 未测 | **待测（阶段 1 第一件事）** | 不通过则终止迁移 |

**结论**：Java 路线的前置条件全部具备或可测，立项成立。

## 1. 阶段划分（沿用 docs/12 §4，验收点逐条钉死）

### 阶段 1：契约固化 + Lua 协程验证（**先做，不通过即终止**）

docs/12 §1.3 要求验证三个行为，任一不成立该语言的迁移方案就不成立：

1. Lua 协程内 `yield`，外层（Java）能收到值；
2. 外层恢复后续执行，且 Lua 局部变量状态保留；
3. `api.http()` 这种"调用 → 阻塞 → 返回"的形状在协程内可行。

**判定方式**：三个用例都写成可执行测试（不是 demo 脚本），
与 Go 侧 `pkg/lua/spike_test.go`、`pkg/lua/pipeline_spike_test.go`
的判据对齐——本项目已经栽过"机制验证过但改造没做"（docs/03 §8.2），
所以"能演示"不算通过，必须是测试里稳定复现。

**额外要验的**（docs/12 §1.2 提到但没列的 pinning 风险）：

4. 虚拟线程在锁内阻塞是否退化——若退化，组装段不能用"锁内 take()"。

### 阶段 2：最小闭环

实现链：`metrics` + `throttle` + `http` 驱动 + `scriptrt` + 终端报表。
目标：**同一份最小 `scenario.yaml` 跑出终端报表**，与 Go 版同口径。

### 阶段 3：指标比对（核心验收）

固定确定性场景（mock 固定 50ms 延迟、0% 错误、fixed 100 TPS），
两版各跑 10 分钟，比对 TPS、P50/P95/P99、错误分类计数、事务次数。
判定：**误差 5% 内且分布形态一致**。不通过则说明某实现口径错了，必须修。

### 阶段 4：功能补齐

按 docs/03–08 逐包对照。每包补完即跑阶段 3 的比对。

### 阶段 5：切换

覆盖率与 Go 版持平时，Go 版标记为"参考实现"，保留不再演进。

## 2. 目录归属（CLAUDE.md 规则 6：不随意新增）

| 内容 | 位置 |
|---|---|
| Java 源码 | `java/`（仓库根新建；不混进 `internal/`） |
| Java 构建脚本 | `tools/build/java.go`（入口 `tools/build/java.cmd`） |
| 迁移过程记录、推翻记录 | 本文 |
| 契约文档 | `java/docs/contract/` |

**为什么放 `java/` 而不是 `src/main/java/`**：本仓库根目录只有一个 Go module
（`go.mod`）。Java 源码若放仓库根会和 Go 源码混在同一个目录树里，
`gofmt` / `.gitignore` / IDE 索引都会互相干扰。

## 3. 每阶段的提交纪律

每完成一个阶段（不是每个文件）commit，message 里写清**验了什么、推翻了自己什么**。
本项目一天 100+ 提交的节奏之所以能维持，靠的就是"提交即审查点"。

## 4. 当前进度（2026-11-13 更新）

| 阶段 | 状态 |
|---|---|
| 0 立项实测 | ✅ 本文 §0 |
| 1 契约 + 协程验证 | ✅ **第一道闸门通过**（`LuaCoroutineGate`：yield 取值/局部变量跨 resume/Java 阻塞函数可调）+ 脚本形态闸门（`ScriptFormGate`：jar 与 Groovy 共享同一 Script 契约） |
| 2 最小闭环 | ✅ **五大块齐**：metrics(13) throttle(9) http 驱动(8) scriptrt(13) 终端报表(6)，两版报表逐字节相同（`verify_report_parity`） |
| 3 指标比对 | ✅ **跑通**：`com.bb_docs.hermitix.load.agent.Runner` 引擎 + `verify_parity_run` 同一场景两版各跑一次，口径指标（迭代/错误率/事务数/avg/p95）三档迭代量全 PASS；TPS 与 max 降级 INFO（度量运行时速度而非口径）。**修正**：比对用 `run.mode=iterations` 钉死工作量，而非 docs 原写的 fixed 100 TPS——Java 引擎当时还没有流控，fixed 模式只有 Go 侧被限速，比出来的是"谁快"不是"谁对" |
| 4 功能补齐 | ✅ **七个模块全部落地**：最小引擎（63deef2）→ 多用户并发（06a82ab）→ 流控接入（6dd448d）→ 参数化本地通道（88c5615）→ sink 六个（term/json/jsonl/html/prometheus/controller，b70792b/e8d155e/a154d16）→ SLA 判定（9f7b928）→ 实时报表 live（9bc16df，docs/05 §1.2：累计快照每秒一行，不依赖配 term sink）。**协议插件层（C ABI + FFM，与 Go 共用 bin/plugins 下的同一批 DLL）；唯一边界：otlp sink 待 protobuf 依赖评估**（thirdparty 无该 jar，引依赖超出"不随意新增"纪律；已在装配报错与本文记录）。测试规模 56 → 101 条，全绿 |
| 5 切换 | 未开始（覆盖率与 Go 版持平后才谈） |

### 阶段 4 的落地顺序（依赖序，每块带 parity 验证）

1. ✅ **多用户并发引擎**（06a82ab）：语义对齐 Go 的 internal/agent/runner.go；
   `LatencyStat.add` 加 synchronized 是多用户共享 total 桶的前提；
   parity 两侧同 users=5，avg/p95 加 2ms 绝对差地板（亚毫秒区间两门语言
   HTTP 栈固有差异会造假 FAIL，真正的口径错误是几十 ms 量级、地板抓得到）。
2. ✅ **流控接入**（6dd448d）：`hermitix.throttle` 三模式接进 Runner，
   sender 里按 Go 同一条规则 `currentTPS()>0` 才 acquire（避开 closed
   信号量无 Release 的死锁）；docs/20 阶段 3 原计划的 **fixed TPS 比对**
   因此恢复（`verify_parity_run` 第 4 步：两边同 fixed 50 TPS/6s，
   迭代 359 vs 352、TPS 均在目标 15% 内、事务 avg 169.0 vs 169.0）。
   修掉阶段 2 的遗漏：Fixed/Open 没 `implements Limiter`，编译期无人
   以接口用它们所以一声不响，引擎接线才炸——补契约测试钉住。
3. ✅ **参数化本地通道**（88c5615）：`hermitix.params`（Slot 每用户独立
   游标、Loader 惰性建 Slot、tdm. 前缀明确拒绝、ParseDat/ParseCSV
   照抄 Go 的谨慎表头剥离），12 条 parity 测试；e2e 10 用户 unique +
   fixed 100 TPS，3000 迭代 0% 错误。
4. ✅ **七个 sink 已上六个**：term（每增量桶一行 live）/ json（终局快照）/
   jsonl（逐秒追加）/ html（自包含终局报表）/ prometheus（文本格式推
   Pushgateway）/ controller（攒批 + 注入 push 回调）。otlp 作为**已记录
   边界**：Java 侧 thirdparty 没有 protobuf jar，引依赖超出"不随意新增"
   纪律，等用户明确要做 OTLP 上报时再评估（Go 侧 otlp_test 的比对判据
   已就位，届时照抄）。
5. ✅ **SLA 判定**（9f7b928）："数据不足 ≠ 未达成"的区分与 Go 一致
   （分位数样本 <10、avg/max 无样本、事务未采集到、elapsed=0 都判
   insufficient 且 passed 置真）。
6. ✅ **实时报表 live**（9bc16df）：每秒一行累计快照（Go 的 reporter.Tick
   默认 1s 节拍同一行为），引擎默认渲染、不依赖配 term sink——
   docs/05 §1.2 的"压测进行中要能看着判断停不停"。单测故意打闭端口
   （失败也算迭代，不依赖 mockserver），捕获 stdout 验行数与标识。

**阶段 4 的验收方式**：每块落地即写 parity 测试（期望值从 Go 语义抄），
`java.cmd test` 从 56 涨到 **101 条全绿**；`verify_parity_run` 双场景
（iterations 口径 + fixed 限速对拍）每个模块落地后都复跑，任一红即某侧
口径错。3000 迭代与 fixed 50 TPS/6s 双场景最终全 PASS。

## 5. 覆盖率盘点（阶段 5 的输入，2026-11-14 逐包核对）

规模对比（非测试源码行数）：Go 34 个包 / 约 22.6k 行，Java 14 个包 / 约 5.4k 行。
Java 测试 119 条全绿（Go 侧对照测试是这些用例的期望值来源）。

### 5.1 已实现（14 个包，逐包对应）

| Java 包 | 对应 Go | 状态与差异 |
|---|---|---|
| `api` | `pkg/api` | ✅ 契约逐字段对应（含六分类 ErrKind、Result.ok 语义） |
| `metrics` | `internal/metrics` | ✅ 13 条 parity 测试；分位数算法与抽样上限一致 |
| `throttle` | `internal/throttle` | ✅ 10 条；fixed/closed/open 三模式，contract 测试钉住接口 |
| `httpdriver` | `internal/httpdriver` + `httpclient`（部分） | ✅ 8 条；**差异**：HttpURLConnection，无 Go 的连接池与复用率统计（报表里 connReuse 恒 0） |
| `scriptrt` | `pkg/scriptrt` | ✅ 三段耗时采样、事务、检查点、关联、集合点、参数化 |
| `scriptrun` | `pkg/scriptrun` | ✅ 三段生命周期与失败语义 |
| `reporter` | `internal/reporter` | ✅ **两版报表逐字节相同**（verify_report_parity） |
| `sink` | `internal/sink` | ✅ **6/7**：term/json/jsonl/html/prometheus/controller；**缺 otlp**（thirdparty 无 protobuf jar，引依赖超出纪律） |
| `sla` | `internal/sla` | ✅ 12 条；"数据不足 ≠ 未达成"一致 |
| `scenario` | `internal/scenario` | ✅ 7 条；同一份 scenario.yaml 两版都能读 |
| `params` | `internal/params` | ✅ **仅本地通道** 12 条；**TDM 通道未接**（`tdm.` 前缀明确报错，不静默降级） |
| `script` | `pkg/script` + `internal/scriptbuild`（部分） | ✅ **jar 包**（child-first 隔离）与 **Groovy 源码/压缩包**（启动期预热），与 docs/21 的两种形态一致 |
| `rendezvous` | `internal/rendezvous` | ✅ 12 条；generation 隔离、超时抛错（与 Go 的 RaiseError 对齐） |
| `pipeline` | `internal/pipeline` | ✅ 发送段常驻工人 + 有界队列 + 等待表按 (userID,callID) 配对 + 排干式停止；纯流水线开销实测 **252,615 req/s**（约 4μs/请求，不是吞吐瓶颈） |
| `proto` | `pkg/proto`（C ABI 插件层） | ✅ **同一批 DLL 两版共用**：FFM(`java.lang.foreign`) 加载 `bin/plugins/*.dll`，六个导出函数逐字对齐；`Open/Do/Close` + 断线重连一次；无需新依赖（thirdparty 不加 jar） |
| `agent` | `internal/agent` | 🚧 **单机部分**：多用户、生命周期、流控、启动曲线、参数化、sink 编排、SLA、live 渲染 |

### 5.2 未实现（按"能不能跑真实压测"排优先级）

| 缺口 | 影响 | 说明 |
|---|---|---|
| **TDM 集中取数**（`pkg/tdm` + `internal/agent` 的 tdmRepo） | 只能用本地数据文件 | 分布式取数、租约、降级（strict/degrade）全缺 |
| **分布式**（`agentclient` + `controller`） | 只能单机 | Controller 注册/分片/心跳/汇聚、controller sink 真推送全缺（sink 类型认得但装配的是 no-op push） |
| **YAML 声明式方言**（`yamlscript`） | 少一种脚本形态 | Java 明确报错而不是静默降级；`${var}` 渲染是它的特性，jar/Groovy 用 `ctx.get()` 显式取值 |
| **浏览器模式** | 无子资源展开压测 | Go 的 `httpdriver` 有 browser 模式 |
| **日志体系**（`logx`） | 无分级/无 hook | Java 用 System.err；`api.log` 默认丢弃（与 Go 同语义） |
| **CLI**（`cli`） | 无子命令 | Java 用 `com.bb_docs.hermitix.load.agent.Runner <场景>` 一个入口 |
| **桌面壳**（`tray`/`desktop`/`guiserve`） | — | **决策项**：GTK4 原生桌面是 Go 专属交付（docs/20-原生桌面应用设计），Java 侧不做 |
| **Lua 方言**（`lua`/`luascript`） | — | **决策项**：Java 用 Groovy 替代（docs/21 §1 有理由：luaj 与 gopher-lua 是两套实现，对齐成本高；Groovy 跑在 JVM 上，与 jar 共享同一 api） |

### 5.3 未完成项里"看着像做了"的三处（本轮抓出来的）

这一节单列，因为它们与之前协议 payload 的假绿同类——**看起来验过、其实没验**：

1. **ScriptFormGate 的 Groovy 用例**（已修，077d15e）：原写法是
   `new DemoScript()`——编译期 Java 类，注释称"等同 Groovy 运行期生成的类"，
   一行 Groovy 都没跑过，闸门却打印"两形态通过"。现在真执行源码，
   判据是"执行结果的类名必须来自 Groovy"。
2. **JarLoader 的类隔离**（已修，077d15e）：注释声称"先查自己的 URL 再
   委托父加载器"，但 JDK 的 URLClassLoader 是父优先——隔离从未生效。
   实测症状：打了 demo.jar 之后闸门加载到引擎 classpath 上的同名类。
3. **Runtime 的集合点静默 no-op**（已修，913849a）：钩子存在但引擎没装配，
   脚本调 `api.rendezvous()` 会静默通过。现在引擎无条件装配，且超时按
   Go 的语义抛错使本轮判 script_error。

### 5.4 阶段 5 的收口条件（覆盖率与 Go 持平的判定）

按 docs/12 §5 的"覆盖率与 Go 版持平"逐条量化：

| 判定项 | 当前 | 收口要求 |
|---|---|---|
| 脚本形态 | 2/2（jar + Groovy） | ✅ 已达标（Go 的三种方言里 lua/yaml 是 Go 生态特性，Java 侧用 Groovy/jar 对位） |
| 指标口径 | ✅ 双场景 parity 全绿 | 保持：每加一块都要复跑 `verify_parity_run` |
| sink | 6/7 | 7/7（otlp 需依赖决策）或明确记录为不做 |
| 协议 | 11/11（C ABI 插件层，与 Go 共用同一批 DLL） | ✅ 已达标 |
| 停止机制 | ✅ control.yaml 轮询（afa302a，与 Go 的 watchControlFile 同契约） | 已达标 |
| 三段流水线 | ✅ 发送段独立线程池（`hermitix.pipeline`） | 已达标：三段耗时有真数、队列深度可观测、`workers.send` 配置真正生效 |
| TDM | 无 | 分布式前必须先有 |
| 分布式 | 无 | 阶段 5 之后 |

**下一步建议顺序**（按"能不能跑真实压测"排）：停止机制 → 协议插件层（或明确不做）
→ TDM → 流水线/调度器 → 分布式。
