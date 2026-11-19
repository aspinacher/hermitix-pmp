---
name: hermitix-verified-strengths-and-defects
description: 2026-10-29/30 全量走查实测结论：已验证健全的设计清单（并发/资源/cron/配置/工具链/shade）+ 已修缺陷 + 已评估不修项
metadata:
  type: project
---

2026-10-29~30 对 `main` 分支（v0.0.3，133 个 Java 文件 / 约 1.97 万行）做了一次全量走查，
**432/432 测试全绿**。结论分两类，均为实测/读码确证。

**Why:** 记录确证结论，避免下次重复审查同一批文件；也留一个"已验证没问题"的清单，
减少无谓改动。

**How to apply:** 再碰这些文件时，先读本清单，"已验证健全"的部分不必重新审。

### 实测确认健全的设计（勿轻改为"优化"）

- `ScriptExecutor`：共享调度器超时（非每请求一看门狗线程）+ `AtomicBoolean` 一次性 CAS 收尾
  防双回 + 排队超时直接放弃。三条都对。
- `HttpServerHandler`：`REQ_CTX` channel 属性作双回守卫（超时回调 vs 迟到完成回调）；
  逐头 try-catch 吞非法响应头；`exceptionCaught` 补记埋点防在途数只增不减。
- 超时与 running 标记释放路径完整：`JobScheduler.runJobOnce` 含 `RejectedExecutionException`
  兜底，死循环脚本不卡调度线程。
- `StompFrameDecoder` 校验 content-length 帧的 NULL 终止符（否则吃下一帧首字节）+ 8MB 预算。
- `Iso8583Codec` 长度上限判定 + `resetReaderIndex` 完整。
- `AbstractGroovyScriptEngine` 热加载"先解压 staging 校验，再动旧组"是正确设计：坏包在
  extractZip/validate 就地失败，旧组仍在 map、加载器未关、**毫发无损**。
- `CronExpression`（357 行自研）：字段越界/步进非正/字段为空均在构造期抛；`L-n`/`nW`/`nL`/`n#m`
  特殊语义按**具体日期**求值（DateMatcher），`nearestWeekday` 处理了跨月取另一侧；
  `nextFireTime` 5000 次迭代上界防 2 月 30 日这类不可能表达式死循环。
- `ConfigLoader`：base+profile 先各自**嵌套结构**参与 `mergeDeep`，全部加载完才 flatten 一次
  （否则第 2 次 load 面对已扁平表会把 profile 整棵子树塞成顶层键，覆盖随机失效）；
  外部覆盖文件按扁平键 `putAll`，避免点分键与嵌套 Map 并存。
- `MetricsHttpServer` bind 失败：先 `stop()` 自清理两个线程组再抛，上层 catch 后**降级不致命**
  （挡板继续跑，只丢监控）——五模式共用端口 19999 时该路径保命。
- 工具链无 `shell=True`（无注入）；`run.py` Ctrl-C 走进程组 killpg（POSIX）/ terminate（Win）；
  `e2e_smoke` 五个 check 全 try/finally + stop()。
- pom shade：`Multi-Release: true` 在 ManifestResourceTransformer 内；`ServicesResourceTransformer`
  在场（netty/groovy 不依赖 SPI 但通用护栏）；依赖自带 MANIFEST 已 exclude。
- `AbstractNettyServerBootstrap` 启动/关闭竞态：**已复核无孤儿 socket**。
  `start()`（`serverChannel = bind()` → `started=true` → 复查 `stopRequested` 再关一次）
  与 `shutdown()`（置 `stopRequested` → `if(!started) return`）无锁，但两标志均 `volatile`，
  且 `start()` 尾部的复查恰好覆盖两种交错。别看到"volatile+无锁"就判竞态（我误报过）。
- `TcpServerStarter.onEndpointsChanged`：多端口 diff 有三处正确设计——端口被多组声明时按
  **组名序**确定性择一并 WARN；异步 start 线程失败时只 `remove(port, bootstrap)` 移除
  **自己**那条（不误删健康的新监听）；`start()` 若在 bind 成功后才抛，补一次 `shutdown()`
  防无主 socket。`manualStoppedPorts.retainAll(...)` 清消失端口的停止标记。
- 各协议 `RefCnt` 无泄漏：HTTP/MQ/TCP handler 均为 `SimpleChannelInboundHandler`（自动释放），
  TCP 自定义 codec 走 `ByteToMessageDecoder` 累积。
- connection/subscription 清理链完整：两 handler 的 `channelInactive` → `onConnectionClosed`。
- `.gitignore` 干净；`scripts/**/*.zip`、`!wars/demo-war.war` 为显式放行。

### 本轮已修（提交 `53a6de0` + 文档 `e1898df`）

1. `Metrics.series` 只增不删 → 加 `forgetGroup(group)`，三条组卸载路径调用，
   `AbstractServerStarter` 注入（`setMetrics`），四协议统一生效、基类构造器不变。
2. `JobScheduler` 用 `System.identityHashCode` 作任务变更签名 → 哈希碰撞会漏重排
   （脚本更新后跑旧逻辑）→ 改 `IdentityHashMap` + 自增序号。
3. `tools/utils/maven.py` 多编码回退死代码 → 改严格优先、replace 兜底。

### 已知未修（需用户决策）

（2026-10-30 已结清一项）`ScriptValidator` 按名字匹配的穿透写法**已按"只扩文档、不改代码"结案**：
`ScriptValidatorTest$KnownBypass` 5 条用例把穿透钉成可执行事实（变量转手 / GString 动态方法名 /
反射 / 反例"闭包内直呼拦得住"），《02》§3.4 补了穿透原因表与"为何不是缺陷"的论证。
收紧到类型解析需把 AST 推到编译期，代价远超挡板场景收益。

> **（2026-11-10 复核：下面那条版本号待决已消解）**
> 原写「仍待用户决策：版本号是否升 0.0.4，三处仍停在 0.0.3」——**早已走过**：
> 现版本 **1.1.0**（2026-11-17 发 tag `v1.1.0`；曾发布 1.0.0 于 2026-11-09），三处由 `VersionConsistencyTest` 钉住一致。
> 版本账见 `MEMORY.md`「版本 / 分支 / 待决策」节。**此节现已无待决项。**

### 已评估但不修的次要项（别当新缺陷再报一遍）

- `run.py` / `load_test.py` 的 `proc.wait(timeout=5)`：JVM 忽略 SIGTERM 时会 `TimeoutExpired`
  未捕获 → 留一个泄漏进程。属健壮性小瑕，Ctrl-C 后手工清理即可，暂无改动必要。
- ~~五模式 e2e 共用监控端口 19999：前一进程端口未即时释放时后一个 bind 失败~~
  **已从「不构成 flaky」升级为机器兜底（2026-11-09）**：`tools/dev/e2e_smoke.py` 的 `start()`
  起进程前先 `port_holders(port)`，占用即记一项 FAIL 并指出 PID、返回 None（**不抛异常**——
  `main()` 顺序调各 check 无 try 包裹，抛异常会让后面模式全不测）。
  端口按模式分：http/mq/tcp/proxy 预检业务端口，job/war 无业务端口、预检的是共用的 19999。
  `tools/run.py` 也加了监控端口预检（占用则 exit 2），防「bind 失败不报错、
  `/metrics` 读到旧进程数据」的静默故障。**旧结论「降级不致命、不构成 flaky 根因」已作废。**

### 工具链坑（实测踩过）

- **`python -m tools.build clean package` 会失败**：`clean`/`package` 是互斥子命令，
  argparse 直接报 `unrecognized arguments: package`。必须分两次调。
  **危险点**：它失败时 exit code 仍是 0 之前的输出看起来像成功，且不重建 jar——
  差点把 `target/` 里 Oct 13 的旧 jar 当成新产物去验证。验证前先看 jar mtime。
- e2e 冒烟（`tools.dev.e2e_smoke`）**前置必须 `clean` 再 `package`**，否则测的是旧 jar；
  跑完确认无残留 java.exe、五端口（11000/16161/10002/19999/18000）全 FREE。
- `logs/service.log` 中文正常（UTF-8、FFFD=0）；**Bash 工具里看到的中文乱码是会话 shell
  的 git-bash 代码页所致**，非代码问题——排查时用 `chr`/hex 输出判断，别用眼睛。

### 埋点对称性审查：TCP 干净 / MQ 两处不对称（2026-10-31 实查，未改）

按"终止路径对称性"镜片审了 TCP 与 MQ handler 的 `metrics.begin/end` 配对：

- **`TcpServerHandler` 干净**：`begin` 紧接 `try`，no-route / onComplete / onError /
  RejectedExecution / 一般异常五条路径全配对；两个回调都有 try/catch（注释写明"回调在业务
  线程执行，异常逃逸即静默丢响应"）。
- **`MqServerHandler` 两处结构不对称，但未认定缺陷**（构造不出触发场景）：
  1. `begin`(L105) 与 `try`(L134) 之间有 27 行无保护代码（destination 检查 / match /
     receipt 回写 / 上下文构建）——任一处抛异常则埋点漏 end。但 `writeAndFlush` 不抛同步异常、
     `match`/`StompFrame.receipt` 正常输入不抛，**构造不出**。
  2. `done` 回调（L137-140）无 try/catch，TCP 对应处有。但 `metrics.end` 是回调第一步、
     早于 `sendReply`，即便后者抛也会被 `ScriptExecutor.submit` 的 catch 吞掉 → 无泄漏。

**结论：不改**——按本仓库纪律"构造不出复现场景不下缺陷结论"，且 `ScriptExecutor`
已兜住回调异常。记录备查，勿据此"对齐"改动生产代码。

### 实机验证基线（更新至 2026-10-31）

`clean package` + `e2e_smoke` **11/11 通过**（含 PROXY 两条）：HTTP 200/404、`/metrics` 接口标签
（`group="groupA"`）、MQ STOMP 握手与请求应答、TCP fixed-header 回显（magic=AA55）、
JOB fixedRate 周期触发、WAR 部署 200、PROXY 转发与记录。单测/集成 **473 全绿**。起停无残留进程。

**覆盖率基线**（2026-10-30）：改动相关 7 类合计**行 89% / 分支 80%**，`METHOD_MISSED=0`。
Metrics 98% / JobScheduler 93% / AbstractServerStarter 89% / CronExpression 89% /
AbstractGroovyScriptEngine 86% / ScriptValidator 81%（分支仅 57%）。
ScriptValidator 分支低是**判据不命中的否定路径**，与已知穿透写法同源，不是缺陷——
别当"覆盖率不足"去补测试。
下次看覆盖率：`python -m tools.build coverage` 后读 `target/site/jacoco/jacoco.csv`，
按 `CLASS` 短名匹配（不带 `.java`；PACKAGE 列带包名）。

### 版本状态（更新至 2026-10-31）

**v0.1.0 与 v0.1.1 已推 gitee**：v0.1.0 = 新增 proxyServer 正向代理挡板；v0.1.1 = 代理 6 处修复
（含 hop-by-hop 头剥离，防 `Proxy-Authorization` 凭证泄漏）。本地与远程已同步。
（历史：v0.0.4 = 走查三修：指标僵尸序列 / JobScheduler 身份键 / maven.py 编码死代码。）

**内网 gogs（origin）未推**：`10.110.110.3:54321` 实测连接失败（内网时通时不通，历史老问题）。
下次重试先 `git ls-remote --heads origin` 探活，别直接 push 浪费时间。

> **⚠ 本节（`framework/*` 分支与 `rebuild_channel`）已作废（2026-11-05）**：宿主方向现为
> `framework/<宿主>/` 子目录 + `pom.xml` 的 `-P<宿主>` profile，四条分支冻结待删，
> 重建工具已删除。下面这段保留作**历史教训**（临时 index 手法、ref 短名歧义、
> 「整份覆盖 pom 会静默丢依赖」），但不再有对应的现行流程。

**`framework/*` 四条通道已全部重建并推 gitee（2026-10-30）**：netty `e53a502`（= main，零差异）、
springboot `6bb7b9c`、micronaut `4c83d75`、quarkus `eefd02f`；main 也补推到 `e53a502`。
每条重建后跑全量 **473 测试全绿**，且 micronaut/quarkus 均核对 `dependency:list` 里
netty-common/codec/buffer/handler **四模块同为 4.1.115.Final**（无混装→不会静默丢事件）。

**重建手法（2026-11-01 已升级为 `tools/dev/rebuild_channel.py`，比 worktree 手法更安全）**：
早先是 worktree 手法（`worktree add` → `reset --hard` → 叠加 → commit → `update-ref`），
**仍要碰工作区**；现已改为**纯对象库/临时 index** 手法：`GIT_INDEX_FILE` + `read-tree <main>`
起树，宿主增量用 `update-index --add --cacheinfo <mode>,<sha>,<path>` 逐文件覆盖（**只覆盖 main
上也存在的路径**，main 新增文件自动保留），`write-tree` + `commit-tree -p refs/heads/main`，
再 `update-ref refs/heads/framework/<宿主> <sha>`。**全程零工作区写入**——彻底消除
「`git checkout <branch> -- <path>` 会把文件落到主工作区」的坑。工具已验证幂等并内置验证链。
**别再回到 worktree 手法**（那套是为绕开工作区污染，现在源头就不写工作区）。
main 对该 pom 的唯一改动往往只是版本号，故宿主 pom 只对齐 `<version>` 即可；
切忌按 diff 反向重建宿主段——micronaut/quarkus 各有 5 处宿主区（netty 锁版 /
dependencyManagement / APT / 插件 / mainClass），逐段拼必漏。**动分支一律用完整 ref 路径**
（`refs/heads/framework/<宿主>`），本仓库有 `framework/` 同名目录，短名会歧义。

**重建时两个 git 小坑（2026-11-01 实测，工具首用时自造）**：
① `git ls-tree <ref> <path>` 输出是 `<mode> <type> <sha>\t<path>`，`split()[1]` 取到的是
**类型名 `blob`** 而非 mode → `update-index --cacheinfo` 报 `error: option 'cacheinfo' expects
<mode>,<sha1>,<path>`（exit 129）。取 `[0]`。
② `git log --format=%p` 会**缩写** hash（短 sha），拿它跟 `rev-parse` 的完整 sha 比判**恒不等**
——把一条本来正确的重建误报成「parent 锚点校验失败」。用 `%P`（大写，全 sha）。
③ **幂等判据不能拿提交 sha 比**：`commit-tree` 产物必然是新 sha，故「通道 sha == main sha」
永假，每跑一次就多造一条基线提交。正确判据是**树相等 + parent 是 main**
（`rev-parse <branch>^{tree}` == 目标树，且 `%P` == main）。

**quarkus 双路径已验证（2026-10-30，收尾）**：`mvnw package` 后两个产物入口各自正确
（fat jar → `HermitixApplication`，Multi-Release:true，41.6MB；
`target/quarkus-app/quarkus-run.jar` → `io.quarkus.bootstrap.runner.QuarkusEntryPoint`，751B 引导壳）。
两条路径都真起进程验过：**HTTP 200 + 正文含 groupA + /metrics 有 series**，
且 quarkus 路径日志含 `Quarkus` / `Installed features`（CDI 真启动，不是回落 Netty）。
起停后端口 11000/19999 全释放。

**探活前必须等「热加载已启动」**：端口先通、路由注册在另一线程（数百毫秒窗口），
不等就发请求会拿到 404 误判成业务失败（我第一版脚本就这么误报过一次）。

### 分支操作与 refname 歧义（本仓库的坑，实测踩到）

**短名 `framework/netty` 会静默解析成别的对象**：本仓库历史上有个提交的 subject 是
「e2e 冒烟修复启动竞态」（`e3e5316`），于是 `git rev-parse framework/netty` 返回的是
**那个提交**而非分支，只打一行 `warning: refname 'framework/netty' is ambiguous.`。
我用它核对分支一致性时得到"本地 e3e53161 vs 远程 e53a502 不一致"的**假警报**。
→ 所有 **`rev-parse` / `update-ref` / `merge-base`** 一律用**完整 ref 路径**
`refs/heads/framework/<宿主>`；本仓库的危险在于**解析不报错、只 warning**，
脚本里把 warning 当噪音就拿到错答案。

**修正（同日实测）**：`git push <remote> framework/netty` **不受此坑影响**——push 的 src
refspec 按 `refs/heads/<名>` 惯例解析，实测「Everything up-to-date」并推对分支；
只有 `rev-parse` / `update-ref` 这类"求对象 ID"的操作会中招。别把 `push` 也纳入
"必须写完整路径"的清单里（那是我第一版记忆的过度概括）。
→ 真正该防的是**用 `rev-parse` 做分支一致性核对的脚本**：必须传完整路径，
并显式检查 stderr 有无 ambiguous，别只看 stdout。

（复核结论：本会话对四通道的 `update-ref`/`--force-with-lease` 用的都是完整路径，
未受影响；五分支与 gitee 现已全部一致。）

### target/ 里的 jar 与源码版本可能不同步（机制已查明，安全）

`PlatformVersion.VALUE` 是**编译进 class 的源码常量**，所以 jar 的版本标签由**构建时刻**的
源码决定，与当前源码可能差几个提交。0.0.4 升版时就出现过：`target/hermitix-0.0.3.jar`
（14:15 构建）里已含 11:41 落的 `forgetGroup`，但版本号还是 0.0.3 —— 时间线一对就清楚
（14:15 早于 14:25 的版本齐升），**jar 自身是自洽的，只是旧**。

**为何不会造成假验证**：`tools/utils/paths.py` 的 `FAT_JAR` 是**从 pom 版本推导**的
（`hermitix-<pom版本>.jar`）。pom 已是 0.0.4 而 target 里只有 0.0.3.jar 时，
`e2e_smoke` 会明确报「未找到 fat jar … 请先 clean && package」并退出——
**旧 jar 永远不会被悄悄当成新产物测**。这正是版本参数化的价值，别为了"省事"改成通配 `*.jar`。

（推论：要复现实机验证，必须 `python -m tools.build clean && python -m tools.build package`
重打；当前 target/ 里是 0.0.3 的旧产物。）

### 文档腐烂点（已修，别再写死）

- **升版本必查文档里的 jar 名**：`docs/用户手册/快速开始.md` 原两处写死 `hermitix-0.0.1.jar`
  （0.0.4 时照抄必然 `Unable to access jarfile`），已改版本中性 `hermitix-*.jar`。
  下次升版本：`grep -rn "hermitix-0\.0\." --include="*.md" .` 自查。
- **`VersionConsistencyTest` 守不住测试里的版本字面量**（0.0.4 升版时
  `ConfigLoaderTest` 三处硬写 `"0.0.3"` 当场失败，已改读 `PlatformVersion.VALUE`）；
  也守不住文档里的。真正的一致性是"只有常量一处、其余全引用"。

### CHANGELOG 声称功能与代码的逐条核对（2026-10-30 完成）

0.0.2（10 条）+ 0.0.3（2 条）**全部在代码中确证存在**，无虚报：

- 0.0.3：读空闲护栏（`AbstractNettyServerBootstrap` `IdleStateHandler` + 默认 300s）、
  logback `totalSizeCap=2GB`。
- 0.0.2：JVM MXBean 三件套（`Metrics.java`）、`check_new_protocol.py`、`快速开始.md`、
  四模式 Starter 测试（5 个文件）、`Runtime.halt/exit` 拦截（`ScriptValidator:413`）、
  监控 bind 失败先 stop 再 throw（`MetricsHttpServer:76-81`）、e2e 等「热加载已启动」再探活、
  空组 WARN、CodecFactory 名单、quarkus 三重修复（shade exclude + `@QuarkusMain` 双入口）。

**为何要核对**：CHANGELOG 是对外承诺，声称已发布的功能若不在代码里，用户按它去排查会白费时间。

**第二种失真：「代码支持」≠「用户能用」**（2026-11-01 实测，比"功能不存在"更隐蔽）：
CHANGELOG 0.0.3 写「读空闲默认 300s，`idleSeconds=0` 关闭」——`AbstractNettyServerBootstrap`
**确实**有 `idleSeconds` 形参、`IdleKillerTest` 也真验证了「0=全关」，但**六个 Starter
全走 4 参构造、恒为 300**，用户没有任何办法改它。这类失真最难查：按"文档说的键去 grep"
能grep到、按"功能是否存在去验"也能验过——**必须问"生产路径真的把这项传进去了吗"**。
→ 判据：文档声称某行为**可配置/可关闭**时，追到**实际装配点**确认有人传非默认值；
`grep` 到形参/测试不够。修法当时选了改文档而非加配置（要动 10 处构造点、用户未要求），
记为 L-5——**错误承诺比缺旋钮更糟**，但也不必为此擅自扩范围。
下次发新版后照此逐条 grep 一遍（这条本身就是 C.4 之外的补充）。

### Metrics 序列基数的三条不变式（2026-10-30 实查）

`series` 只增不减的焦虑是错的，前提是这三条都成立（已逐条核实）：

1. **`group`/`tx` 取自 matched Transaction**（`TcpServerHandler:72-73` 等），**不是客户端可控输入**——
   所以标签基数 = 配置的交易数，与请求打什么无关。文档"标签基数有界"这句是对的。
2. **未命中请求记 `""`/`""` 固定键**（TCP/MQ handler 的 `metrics.end(t0,"","",true)`），
   无论客户端打多少种不同路径，都只产生**一对**固定键——不会因乱打路径爆炸。
3. **`forgetGroup` 不会被空串触发**：三条调用方（`AbstractGroovyScriptEngine:125/288/342`）
   传的名字都过 `isValidGroupName`（L365-166 拒 blank），所以 `forgetGroup("")`
   永不发生；`""` 那条是**进程级聚合**（未命中总数），必须长留，现状正确。

（当时担心的是第 3 条：若组名可能是空串，卸载就会把"未命中聚合序列"反复删掉，
造成持续丢数据的怪毛病。实际不会，因上游有拒空串守卫。）

### `.claude/memory/` 在五条分支各存一份——必然漂移（已知问题，待定夺）

记忆内容是**项目级纪律**，与宿主无关，但 rebuild 时会把它一起带进四条 `framework/*`。
四通道因此各持一份拷贝，而 main 后续改记忆只会改 main 那份 → 静默漂移。

**已发生的实例**（2026-10-30）：四通道的 `hermitix-verified-strengths-and-defects.md`
都停在 `77a47d20`，main 已到 `661b03ca`（含"push 不受 refname 歧义影响"的修正）。
在通道上干活的人会读到**已知错误的那一版规则**。

**当前处置**：不为此专门 rebuild 四条通道（代价远超收益），记忆会在下次 rebuild 时跟上。
**未决**：是否该把 `.claude/memory/` 从 rebuild 携带清单里剔除（例如只在 main 维护、
通道靠"需要时回 main 查"）——这要改 rebuild 流程，属用户决策。
判别信号：若漂移开始造成实际误导（本例已算一次），就该动流程。

#### proxyServer 正向代理挡板（2026-10-31 新增，0.1.0 未发布）

六件套接入完成，`check_new_protocol proxyServer` 六项 PASS；单测 462 全绿；
e2e 冒烟 **11/11**（含新增两条 PROXY：转发回客户端 + 记录含上游响应体）。
设计文档《挡板运行时/06-代理挡板》，限制 P-1~P-5。

**本模式独有的坑（最重要，别再犯）**：**绝不能在任何 Netty 事件线程上阻塞等待一个由该线程
完成的 Promise**。第一版 handler 在 `channelRead0`（事件线程）里调
`UpstreamClient.forward()`，其内部 `promise.await(...)` 立刻抛
`BlockingOperationException`，**所有转发变 502**。
修法：handler 只做路由+埋点，然后 `ScriptExecutor.submitRaw(...)` 提交到业务池，
转发/观测/记录/回写全在业务线程。契约已写进 `ScriptExecutor.submitRaw` 的 javavadoc。
判据：**Netty 回调里出现任何 `await`/`get()`/`Thread.sleep` 就该警觉**。

其它实测踩过的坑：
- 记录器 `dateOf` 没剥文件名前缀 `records-` → 历史清理是死代码（永不删旧文件）。
  测试断言"旧文件应被删"当场抓出。
- `defaultUpstream` 在 yaml 里填了值会让「两级皆无=纯观测」这一档失效（所有交易都被转发）。
  **必须留空**，只在注释里给示例。
- 集成测试必须 `System.setProperty("hermitix.proxyServer.scriptDir", 临时目录)`，
  否则引擎扫的是仓库自带 scripts/（我一开始漏了，拿到 404 还以为启动竞态）。

**代理类实现的第二个经典坑（本轮实测）**：**上游响应头必须显式透传**。
第一版 `writeBack` 只拷贝脚本 `setHeader` 写过的那张表，上游头存在独立字段里没转发——
客户端拿到**有体无型**的响应（Content-Type/Set-Cookie/Location 全丢），真实代理不可用。
修法：上游 OK 时把上游头（跳过代理自管的 length/connection/transfer-encoding）填进客户端
响应作**默认值**，脚本 setHeader 覆盖（put 语义）。
→ 判据：**写代理/网关时，先问"上游的哪些东西我漏搬了"**——头是高频遗漏点。

**代理类实现的第三个坑（同轮实测）**：**同名多值头被压成单值**。
`flatHeaders` 取每头首值（`v.get(0)`），HTTP 允许多个同名头（响应侧 Set-Cookie 最典型），
于是丢数据。探测：客户端发两个 `x-multi`，上游只收到 `[one]`。
修法：请求转发/响应回发/记录三处全程 `Map<String,List<String>>`。
→ 判据：**"完整记录/转发"类工具里，出现 `Map<String,X>` 装头就该警觉**——
HTTP 头天生多值，单值 Map 是静默丢数据。
（脚本侧 setHeader 仍只能单值，受基类 AbstractResponseContext 限制，记为限制 P-6。）

**代理实现的第四个坑**：**hop-by-hop 头必须剥离**（RFC 7230 §6.1）。
`buildRequest` 只跳过 Host、其余头全转，于是 `Connection`/`Proxy-Authorization` 等逐跳头
也去了上游——**`Proxy-Authorization` 转发即把本代理凭证泄漏给上游**（实测上游收到
`pauth=Basic c2VjcmV0`）。修：转发前剥 Connection/Keep-Alive/TE/Trailer/Transfer-Encoding/
Upgrade/Proxy-Authenticate/Proxy-Authorization。
（注意：`Transfer-Encoding` 本担心危险，探测发现 Netty 聚合器已自动剥掉——别修不存在的。）

**发现方式值得记**：不是靠测试，而是**实跑一次、把 JSON 记录文件打出来人眼看**——
测试只断言了"某几个字段对不对"，多带一个逐跳头它照样绿；人眼一看 `reqHeaders` 里
有 `connection` 才发现。**功能类工具的验证，除断言外还该"看一眼真实产物"**。

**复用入口**：新协议要"阻塞等外部 IO"时，用 `ScriptExecutor.submitRaw(Runnable, desc)`
——复用业务池线程与队列限额（队列满→503），但**不要**走 `transaction.execute`。

#### 代理拦截式转发（0.2.0，2026-11-01）

新增链路阶段「拦截」（转发前，`transaction.yaml` 的 `intercept:` + 脚本 `intercept(rq,rs)`），
可指定下游 / 加出站头 / 短路自答。目标三态：**显式指定 > 静态 upstream；跑了但没设回落静态
（不是短路）；显式置 null 短路**。

**本轮的坑（新增链路阶段时的通病，最重要）**：**只改了主线就宣称完成**。
加拦截时我改了"目标解析 + 转发分支"，但**漏了读取同一份状态的下游消费方**：
`record()` 仍按 `upstream != null ? upstream.status() : 0` 取值 → 短路自答（403+BLOCKED）
在 jsonl 里记成 **`clientStatus=0`、响应体空**，复盘时完全看不出请求被拒。
而"抓报文复盘"正是代理挡板的核心用途 —— 等于在最关键的场景上瞎了。
修法：未转发时记「回给客户端的那份」（`respCtx` 的状态码/体/头），转发时才记上游原文。
→ 判据：**新增一个链路阶段，就把所有读取该阶段产出的地方列一遍**——
本模式有四类消费方：转发 / 记录 / 埋点(`failed`) / 日志。只走主线必漏。

**第二个坑：新功能没有"可见性"就等于没有**。拦截配了看不出效果（注册日志只打 `入口: execute`），
用户只能抓包试。已在基类加非抽象钩子 `describeRegistration(tx)`（默认=describeRoute，
proxy 覆写带 `[拦截入口: X]`/`[无拦截]`），只在**注册成功**那一条用；
`describeRoute` 仍留给路由冲突告警（两个交易并排打印，不能长）。
→ 判据：**加配置项时先问"配错了/没配，用户从哪条日志能看出来"**；答不上来就是缺可观测性。

**代理实现的第五个坑**：**「响应体为空」不是「没设过响应」**。
短路自答补默认 200 时判据用了「体是否为空」，而 `204 No Content` 按 HTTP 规范
**就是空体** → 合法的 204 短路被当成"脚本没设过"而补成 200（客户端拿到 200）。
修法：加"是否显式设置过"标记（`setStatus`/`setPayload` 置位），兜底改判它。
标记放 `ProxyResponseContext` **不放基类**——`setStatusCodeValue` 是五协议共用的地基，
不为代理一个场景动它。
→ 判据：**判"有没有值"的时候，先问"这个字段的合法值里有没有等于默认值的"**——
HTTP 状态码里 204/304 都法定空体，`0`/空串也可能是合法值。分不清"没填"与"填了默认值"时，
要显式加标记，别用值反推。

**发现方式**：覆盖率审查时看到新分支没被覆盖、补测试时才暴露——
**覆盖率缺口常是真缺陷的入口，不只是"少测了"**。

**本轮的元教训：断言弱 = 没测**。补 `singleToMulti` 覆盖时第一版只断言"某一个头在记录里"，
把实现改成"**只保留首条**"这种明显退化，测试**照样全绿**（LinkedHashMap 迭代顺序里
那个头恰好排前面）。改成"两个头都必须在"才抓住（`expected:<kept2> but was:<>`）。
→ **判据：断言"多个同类事物中的一个"时，要刻意把数量/第二个也断言进去**，
否则退化只破坏"剩下的那些"，而你正好没看。**验有牙时选退化要选得坏**
（"只留一个"比"全丢"更能暴露断言的单薄——全丢反而一测就红，显得很有牙）。

**另一个发现：文档/配置里承诺过但无测试的功能 = 隐形地雷**。本轮补的三条
（出站头删除 `setHeader(name,null)`、`record.dir` 覆盖、短路记录头转换）都在**文档或
yaml 注释里写过**，代码里也实现了，却从未有一个断言。这类"写了承诺没验证"的条目，
正确做法不是补测试就好——**要么把承诺写进设计文档 + 测试，要么删掉承诺**，
留在中间状态最坑（用户照做时静默不符合预期）。
另注：`record.dir` 是裸 `Path.of(...)`（默认路径才拼 scriptRootDir），
**相对路径会落到进程工作目录**——写文档时必须强调用绝对路径，测试也得用绝对路径
否则反而把记录写进仓库污染源码树。

**第三个坑：注释/文档与三段式不同步**。用户反馈"注释与日志也要修正"后系统排查，
发现 `ProxyServerStarter` 类注释还写「脚本只做观测/改写」（漏拦截）、
`Entry` record 与《06》§5 只列记录字段名却不写语义（`upstreamStatus=0` 其实是「没转发」、
HTTP 无 0 状态码）。**字段名不等于字段语义**，尤其"0/空"这类哨兵值。

### `.scratch/` 曾未被忽略 + .gitignore 的行内注释坑（2026-10-31 修）

`docs/agents/issue-tracker.md` 明写 `.scratch/` "不进版本控制（如未忽略请勿提交）"，
但 `.gitignore` 里**没有它** → git status 长期显示 `?? .scratch/`，`git add -A` 会连它一起提交。

补忽略时踩第二个坑：**git .gitignore 不支持行内注释**——`
.scratch/  # 说明` 会被当成一个含注释的模式、根本不匹配。必须注释独立成行。
（验证法：`git check-ignore -v <路径>`，打印命中的规则行才算生效。）

### 走查纪律已固化为文档

## 走查纪律已固化为文档

`docs/大模型使用规范-项目适配.md` **附录 C**（缺陷诊断与代码走查纪律）：
报缺陷前自检问句、三个实测误报模式表、"只增不减容器"检查项、测试有牙两等分、
验证维度清单与当前基线。下次接手走查类任务先读它。

相关：[[code-review-verify-before-claiming]]

### 新增运行模式必查：入口不止一个（2026-10-31 实测踩过）

`proxyServer` 加完我只注册了 `HermitixApplication` 的 switch，就宣称"已同步四通道"。
**三个宿主通道各有自己的 `switch(mode)` 入口**（`boot/SpringBoot|Micronaut|QuarkusHermitixApplication`），
漏注册的后果：在那些通道上 `--mode=proxyServer` 会**启动即失败**（报「未知启动模式」）。

**为什么 462 个测试没抓到**：宿主入口的 mode switch 是通道特有装配代码，单测跑不到。
"测试全绿"给了虚假安全感。

→ **新增/修改 `--mode` 后的自查命令**（比写测试管用，实测有效）：
```
grep -rn 'case "<你的模式>"' src/main/java/
grep -n  '<你的模式>' tools/utils/paths.py     # RUN_MODES 白名单
```
**命中数的正确预期**（实测 2026-10-31，proxyServer）：
- `main` / `framework/netty`：**1 处**（只有 HermitixApplication）
- `framework/springboot|micronaut|quarkus`：**2 处**（HermitixApplication + 该通道的 boot/*Application）

即"少于这个数"就是漏注册。在哪个分支上查，就按那个分支的口径数。
（同理：新增协议还要同步 docs 里的模式枚举——CLAUDE.md/CONTEXT.md/快速开始/设计方案索引。）
同理：新增协议还要查 `docs` 里的模式枚举（CLAUDE.md/CONTEXT.md/快速开始/设计方案索引）。

### 静态审查结论：安全边界干净（2026-11-01 只读扫描，无缺陷）

全仓扫过一遍危险模式，**无缺陷可报**（记下来免得下次重复扫）：

- **无** `Runtime.exec` / `ProcessBuilder` / `ObjectInputStream` / XXE（`DocumentBuilderFactory` 等一个都没有）
- **无**路径拼接注入面（`Paths.get(...+...)` / `new File(...+...)` 零命中）
- `System.exit`/`Runtime.halt` 的命中全在**该在的地方**：`HermitixApplication` 的用法打印/未知模式退出，
  以及 `ScriptValidator` 的**判据字符串**（那是拦用户的，不是自己调）
- `ProxyServerHandler` 上 `getMethod(` 的命中是普通 getter，不是反射——**正则扫 `getMethod(` 会误报**，
  读到先看清是 `java.lang.reflect` 还是自写访问器

**zip-slip 防护完整且已逐形态推演过**（`AbstractGroovyScriptEngine.extractZip`）：
`destDir.resolve(entry.getName()).normalize()` + `!target.startsWith(destDir)` → `SecurityException`。
覆盖三种形态：`../`、`../../`、以及**绝对路径条目**（Java 的 `resolve(绝对路径)` 直接返回该绝对路径，
于是 `startsWith` 天然为 false——不用为它单独写判断）。写在前、先于任何 `Files.copy`。

**《02》§3.4 的"已知可穿透写法表"与测试完全一致**（4 穿透 + 1 反例，
`ScriptValidatorTest$KnownBypass` 共 5 条，断言方向也对：穿透用 `assertNoDangerousCall`、
闭包反例用 `assertDangerousCall`）。文档"已钉成可执行事实"的说法**属实**，无漂移。
→ 记这条是因为"文档声称有测试钉住"本身就是常腐坏点，本次核过是真的。

### 编解码器审查结论：无缺陷，未覆盖行都是「不变量保证到不了」的分支（2026-11-01）

ISO8583 / ISO20022 / Delimiter 的未覆盖行逐条看过，**无可报缺陷**：

- `Iso20022Codec.readLength` 的 `default -> in.readInt()` 与 `case 4` **同义重复**；
  `encode` 的 `default ->` 同理。它们到得了吗？**到不了**——构造器已把
  `lengthFieldLength` 归一成 2 或 4（`this.lengthFieldLength = (== 2 || == 4) ? x : 4`），
  不变量保证 switch 只可能命中 case 2 / case 4。**这是「防御性死分支」**，
  不是缺陷：删了才危险（不变量万一被改就 fail-unsafe）。要动只能改成
  `case 4, default ->` 合并写法（消除"看起来像复制粘贴"的疑点），**不值得为它冒险重构**。
- `Iso8583Codec` 的 2 字节长度上限 guard 测不到：正文超 65535 才会触发，
  而那已超过 `maxBodyLength`、在更早一步就被拦。属**合理不可测**。
→ 判据：**未覆盖行先问「是不变量保证到不了，还是真的漏了路径」**。
前者别硬凑测试（凑出来也是永绿的死测试），后者才补。本项目已立过
`EmbeddedWarRunner` 的教训——别把"已覆盖"误判成缺口，反过来也别把"到不了"当缺口。

### 配置层审查结论：无缺陷，文档声称全部有测试背书（2026-11-01）

`ConfigLoader` 逐条核过，**未覆盖行仅 3 处**（资源加载失败告警、默认值回落），全是良性：

- **`${VAR:default}` 占位符**：有默认用默认、无默认取不到 → 空串（C-2）；
  **取值是环境变量优先、系统属性兜底**（C-3，理由是 `-Dhermitix.*` 覆盖链走系统属性，
  而占位符此前只认环境变量，两条通道混用会"设了系统属性却不生效"——这个坑已修且语义统一）；
- **两处死循环防护都已测**：① 自引用 `FOO=${FOO}` → `guard > 100` 计数熔断后原样返回
  （`ConfigLoaderTest` L144，**用 assertTimeoutPreemptively 断言**，不是只测"能返回"）；
  ② 未闭合 `${` → `end < 0` break（L393）。后者这条容易漏——`indexOf` 返回 -1 时
  `substring(-1)` 会抛，代码在用它之前先判了。
- 覆盖链优先级：打包内 base < profile < `-Dhermitix.*` < 运行目录同名覆盖文件（最高，且扁平化为点分键）。
  `OVERLAY_PROPERTY` 让运维把覆盖文件放 `/etc/hermitix/` 等处。

→ 配置层是这轮审下来**最扎实**的一块：24 条测试、文档每条声称都找得到对应测试与编号（C-2/C-3）。
**判据**：审配置类先数"文档声称 → 测试"的对应率，100% 就可以放心把精力移到别处。

### netty 版本仲裁逐通道实测（2026-11-01，三条宿主通道全跑过 dependency:list）

**结论先说：`HttpObjectAggregator` 那条链没有被混装，不会静默丢事件。**

| 通道 | 锁法（pom 结构） | 实测解析 |
|---|---|---|
| springboot | 无 netty-bom，靠 6 个**显式直接依赖** `${netty.version}` | 七模块全 `4.1.115.Final` |
| quarkus | netty-bom **前置**（早于 quarkus-bom） | 八模块全 `4.1.115.Final`（含 netty-resolver） |
| micronaut | netty-bom 置于 micronaut-core-bom 之后 + 6 个直接依赖 | 六模块 `4.1.115`，但 `netty-resolver` 与 `netty-transport-native-unix-common` 落在 **`4.1.114.Final`** |

**micronaut 那两个模块为何逃锁**：effective POM 里它们被 micronaut BOM 管到 4.1.114，
`dependency:tree -Dverbose` 显示 `netty-resolver:4.1.114.Final (version managed from 4.1.115.Final)`
——Maven 声称从 4.1.115 管理、实际取 4.1.114。它们是 **netty-handler / transport 的传递依赖**，
不在我们直接声明的那 6 个里，而 BOM 的 management 对这两个条目被 micronaut BOM 覆盖了。

**风险评估（诚实，别夸大）**：
- `netty-resolver` = DNS/地址解析；`netty-transport-native-unix-common` = UNIX 域 socket native 传输
  （**Windows 上根本不走这条**）；
- 4.1.x 同 minor 内 ABI 兼容；
- **关键链** `codec-http + codec + handler + buffer + common + transport` 在 micronaut 上**全为 4.1.115**，
  而 `HttpObjectAggregator` 正在这条链上 → 文档说的「静默丢事件」**不会发生**。

→ **这是潜在不一致、不是活动缺陷**，未改 pom（改它要动 BOM 顺序或加直接依赖，
需真机验证双路径，收益不明确）。若日后再报 netty 怀疑，先跑
`mvnw -o dependency:list | grep 'io.netty:netty-'` 看**解析值**，别看 pom 写了什么；
判「是否影响 HTTP」只盯上面那六个。

**教训**：上一版记忆写「四通道各核对过 netty 四模块同版本」——**措辞过强**，
实际当时只看了 springboot 一条。本轮补齐三条、并发现 micronaut 的偏差。
→ 写"已验证"要写清**验了哪几条、用什么手段**，否则下一位会当成全量结论直接用。

### 同类判据的延伸：其他依赖是否也有「声称管理、实际取别的版本」（2026-11-01）

micronaut 那两个 netty 模块逃锁，是 Maven 的一个通用陷阱：**BOM 的 management
遇到「我们自己没直接声明、但被传递依赖拉进来」的条目时，可能被框架 BOM 覆盖**，
而 `-Dverbose` 还会好言好语地写着 `(version managed from X)` 让人以为锁住了。

判据（可复用的检查命令，比翻 pom 可靠）：
```bash
cd <通道 worktree> && ./mvnw.cmd -o dependency:tree -Dverbose=true > tree.log
grep -n "version managed from" tree.log        # 声称被管理的
grep -n "omitted for conflict"  tree.log       # 因冲突被丢弃的
# 重点看「version managed from 4.1.115」里有没有实际解析成别的版本的
```
再把 `dependency:list | grep io.netty` 的**实际解析值**与 `${netty.version}` 对一遍。
本次即靠这两条命令发现 micronaut 偏差——**只读 pom 永远发现不了**。
