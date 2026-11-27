# hermitix-seed · 项目规则

> 全局规则见 `~/.claude/CLAUDE.md`，本文件只写**本项目专属**的架构、约定与命令。

## 文档权威（2026-11-27 文档治理后）

- **唯一设计 authority ＝ 根 `../docs/` 六册树**（00_索引导读～05_运行运维）；
  本项目对应件＝`../docs/03_领域设计/40_F4_性能与数据/M12_数据与知识/造数-域册-测试数据生成-v1.md`。
- 原位 `docs/`（原「00-总体方案与架构」等 31 份）已整体归档只读于
  `../_doc-archive-2026-11-25/hermitix-seed-docs/`，**禁引为规格**。
- 本文件中形如 `docs/NN …` 的指针（含 §节号与完整文件名）均指上述归档件，仅作工程教训／
  决策溯源；凡与现行代码不符，以代码与域册为准，并回根树修订。

## 项目简介

hermitix-seed 是一个**插件化、脚本驱动的测试数据生成工具**：以 Groovy 脚本描述造数逻辑，
以「行号」作为跨实体关联主键，一套引擎支撑 CLI / 桌面端(Rust+GTK) / Web 三端，
输出定长文件、数据库、CSV、Excel、PDF、图片等多类测试数据。

## 当前阶段

**M0（骨架 + 依赖实测）与 M1（内核 + CLI）已完成**；M2（样例反推）、M4（输出端）、
M5（Web 接口层）、M6（插件体系）大部分完成。现状：**单 Maven 模块（分层由包名表达）、
653 项测试（Java）、37 项测试（Go 辅助脚本）**、14 条顶级 CLI 命令**（`run` / `preview` / `check` / `infer` / `diff` /
`verify` / `replay` / `plugin list|new` / `serve` / `pack` / `unpack` /
`exec-node` / `node list` / `param get|set`）。**桌面端已从 JavaFX 迁到 `desktop/`
（Rust + GTK4，C/S 客户端，连接引擎的 `serve`）**，JavaFX 依赖已从 pom 移除。

已实现：Groovy 脚本 DSL、行号关联（含取值池）、种子派生与可复现、定长文件
（布局/安全截断/头尾汇总/分卷/**多段布局 ownWidth**）、CSV、Excel、JDBC、图片（二维码）、PDF、字典、字段级
校验与重掷、分片并行、命名模板、批次目录与运行清单、核验/复现、样例反推
（定长 / CSV / TSV / Excel / JSON / DB 表）、**反推正确率评测**（定长 / 分隔 / Excel /
JSON / DB 五条链路逐项核对建议生成器，并钉住「建议生成器进得了草稿、草稿能加载」）、
**形态比对**（`diff` 自动判别：
定长按字节偏移比、分隔 CSV/TSV / Excel / JSON 按**列**比——引号内换行按一条记录处理；
分隔符以脚本输出端为准；表头差异出「注」但不判失败）、工作区配置、插件加载 + 白名单 +
来源哈希、插件 SDK、SPI 契约套件、脚本沙箱、Web REST 接口层、
**XML/JSON/报文模板/回单 PDF/Word 模板/条码/输出后处理（checksum+zip）/nullRate 空值注入 /
custom 逃生舱（仅本地执行）**。

**「值可复现」不等于「产物可复现」**：引擎的纯函数性只保证**行数据的值**，
落盘那一步各自可能引入不确定性。2026-11-11 逐个端实测 xlsx / pdf / png：
PDF 曾因 PDFBox 每次 `save` 生成**随机 `/ID`** 而三次跑出三个 sha256
（`replay` 永远报不一致，内容却相同）——已改为由文件名+标题+列派生确定 ID
（见 docs/28 §37）。同类要逐个端验，别因"函数是纯的"就认为产物必然逐字节稳定。

**工作区编码是全局约定**：`hermitix-seed.yaml` 的 `encoding` 同时决定定长/CSV 输出
**与字典文件的解码**（`DictLoader.load(defs, workspace, charset)`）；跨进程执行时
字符集名随 `Task.dictEncoding` 过网（与 `dictBase` 同理，见 docs/09 §2.3）。
`RunOptions.dictEncoding` 是应用层入口，`WorkspaceConfig.defaultEncoding()` 提供来源。
配置文件**自身**的编码按候选集探测（UTF-8 优先，再 GBK/GB18030，见 docs/09 §2.4）——
它不能声明自己的编码，但报错必须列出试过哪些，否则用户只会往权限/路径方向猜。

**脚本加载也必须自己解码**：`GroovyClassLoader.parseClass(File)` 内部按**平台默认编码**
读文件，`-Dfile.encoding=UTF-8` 管不到它——GBK 脚本的实体名/字段名会变成
`U+FFFD`（客户 → `U+FFFD U+037B U+FFFD`），**静默写进产物**。故 `ScriptLoader`
先按探测编码读文本，再走 `parseClass(Reader, String)`（见 docs/26 §16）。
另：`sun.jnu.encoding` **不接受 `-D` 设置**（launcher 早期从 OS 取），
但 Windows 命令行参数本身已正确解码，不影响本项目——别被症状相似骗过去。

**同一类「读第三方/工作区文件不能假定 UTF-8」的缺陷共修了五处**：
字典（`DictLoader`）、`hermitix-seed.yaml`（`WorkspaceConfig`）、造数脚本
（`ScriptLoader`）、脚本回写（`ParamService.write`）、**插件描述**
（`PluginLoader.parseDescriptor`）。最后一处最阴：GBK 写的 `plugin.json`
让插件**照常加载成功、功能全对**，只有 name 变乱码——没有任何功能测试会红，
因为 `new String(bytes, UTF_8)` 默认 REPLACE 而非抛异常。
统一修法：`infer/TextReader.readRaw`（UTF-8 优先，再 GBK/GB18030/ISO-8859-1）。

**控制/执行分离（docs/30，2026-11-10 落地 Phase 1~4）**：`RunService` 只派发
Task 给 `Executor`；`--executor local|nodes|node:<url>` 决定执行位置，
`exec-node` 起执行节点。产物落盘、批次目录与清单仍归控制节点。
已实测跨进程与多节点分散的产物逐字节一致。
**节点熔断在 CLI 路径上不可达**（2026-11-11 实测订正）：`NodeRegistry` 有
「连续失败 3 次摘除、一次成功恢复」的机制且单测齐全，但每次 `run` 都按
`nodes:` 重建注册表，且**任一任务失败即整运行中止**——所以一次运行最多
产生 1 次失败记账，永远攒不到 3 次。实测死节点排在前时，连续 3 次 run
三次都失败在同一句「无法连接执行节点」上，第二次并不会跳过它。
**已知受限**：跨节点并行度 = 分卷数（没配 `split` 时多节点无从并行）；
本机实测不出加速（单卷太轻，派发开销 >= 收益，见 docs/27 §10）；
失败时写 `manifest.partial.json` 而非清洗半成品。

桌面端（Rust+GTK）与 Web 前端（SPA）的**表现层渲染无法在本机全面验证**；
产物内容回传的「推对象存储」形态、断点续传、并发拉取也未做。

**插件体系的真实边界（2026-11-09 实测，勿再当作五类齐全）**：
`PluginLoader` 只接线 **Generator 与 Sink** 两类。`SampleParser` / `NamingFunction` /
`Validator` 三类接口虽在 `spi` 包里、docs/06 §2 也在宣传，但**造不出可用插件**
（装载时报「入口未实现已知 SPI」）。已登记到 `docs/26` 待决策，动这块前先读那一节。

## 项目记忆位置

本项目记忆存放在 **`.claude/memory/`**（跟着仓库走，便于版本管理与随 repo 迁移）。
**不要**写到 `~/.claude/projects/<slug>/memory/`。首次写入前确保目录存在。

## 关键决策（已确认，勿随意推翻）

| 决策点 | 结论 |
|---|---|
| 交互形态 | CLI + 桌面端(**Rust + GTK4**，C/S **客户端**) + Web 三端并存；桌面端复用引擎 REST 接口，**造数引擎仍是 Java**（2026-11-15 迁离 JavaFX，原 `docs/26` §40 已归档，现见根树造数域册三端分工节） |
| 脚本形态 | **Groovy 脚本编程实现**（不做完整声明式 DSL，只做声明 + 逃生舱） |
| 数据关联 | 复杂业务规则，**以「当前是第几条数据」的行号为关联主键** |
| 架构方式 | **插件化**：契约层**声明**五类 SPI（Generator / Sink / SampleParser / NamingFunction / Validator），但**当前仅 Generator 与 Sink 可用**（见上文「插件体系的真实边界」） |
| Web 后端 | **不使用 Spring Boot**，服务端 **Netty 4.2**（HttpServerCodec+轻量路由，统一规范 §1#5；2026/11/18 P2 自 JDK 内置 HttpServer 迁移） |

## 架构约定

- 分层：表现层（`cli` / `web` / `desktop/`[Rust]）→ 应用服务层（`service`）→ 领域核心层（`kernel`）
  → 基础设施与插件层（`script` / `infer` / `plugin.builtin`）→ 插件契约层（`spi`）。
  **单模块下分层由包名表达，依赖方向靠约定与 review 保证。**
- 包划分见根树造数域册 §4 三端分工（早期设计为 10 个 Maven 模块，已收敛为单模块；
  原 `docs/00-总体方案与架构.md` §5 已归档）。
- `spi` 与 `spi.model` **故意分成两个包**：那是第三方插件作者的 API 表面，见 docs/23。
- 生成函数必须**纯**：`(行号, 已算字段, 参数, 种子) → 值`，不依赖全局随机流，
  保证可分片、可并行、可复现。

### 安全边界（改沙箱前必读）

脚本沙箱是**编译期 AST 检查**（`script/SandboxCustomizer.java`），不是运行时隔离。
它按**黑名单**拦类名，而「类名藏在字符串字面量里」这类逃逸拦不住——
`"x".getClass().forName("java.lang.Runtime").getMethod("getRuntime").invoke(null)`
这条路 2026-11-09 实测能通过 `check` 并真的执行 `cmd /c`。已改为同时拦**方法名**
（`forName`/`getClass`/`invoke`/`newInstance`/`setAccessible` 等）与属性名
（`classLoader`/`metaClass`）。

**2026-11-10 又实测到三条仍能通过（均已修）**：方法名黑名单只覆盖了「反射」，
漏了 Groovy 自己的两条动态入口和一条进程入口——

| 载荷 | 危害 | 为什么漏 |
|---|---|---|
| `"a".invokeMethod("toString", null)` | 对任意接收者调任意方法 | 动态派发，AST 里没有静态方法名 |
| `"a".getMetaClass()` | 拿到 `groovy.lang.MetaClass` 后畅通无阻 | 属性名拦的是 `metaClass`（驼峰见名）而这是方法 |
| `"whoami".execute()` | **真的起了进程**，实测返回本机用户名 | `String.execute()` 是 Groovy 加的，与反射无关 |

三条已补进 `BLOCKED_METHODS`，并各配 `SandboxTest` 断言。
**教训**：沙箱漏洞**不会让任何测试自然变红**——它只是静默失效，
所以每加一个高危 API 都要配一条断言（硬约束 1 后半句的由来）。
另注意**别过度拦截**：`run`/`start`/`eachLine` 这类通用名不能进黑名单，
合法脚本的闭包天天在用（已有 `benignCollectionMethodsStillAllowed` 钉住）。

**同轮第二轮又发现一整类：包前缀规则挡不住 import 后的短名。**
`new java.net.ServerSocket(0)` 会被 `java.net.*` 拦下，但只要
`import java.net.ServerSocket` 再写短名就**完全通行**——AST 里只有短名，
既不在 `BLOCKED_SIMPLE` 也没有前缀可匹配；`URL`/`Socket` 看着被拦，
只因它们恰好被单独列了，同包的其它类一个都没列。
实测用该手法通行且**真能用**的：`ServerSocket`（真的绑定了端口）、
`DatagramSocket`、`InetAddress`、`ProxySelector`、`NetworkInterface`、
`java.nio.channels.SocketChannel`。

已补三层防线（缺一不可，各自覆盖一种写法）：

| 层 | 挡什么 |
|---|---|
| `checkImports` | 显式 `import` 禁用包/类 |
| `importsOf` + `resolve` | 把短名按 import 表还原成全限定名再查 |
| `BLOCKED_SIMPLE` 列名 | **裸短名**——Groovy 允许 AST 里只有短名的写法，import 表还原不了，只能列名 |

**维护规则（这是本清单的真实成本）**：新增一个危险类，要同时加
`BLOCKED_SIMPLE`（挡裸短名）与 `BLOCKED_PACKAGES`（挡全限定名）**两处**。
只加一处等于留后门。

### 已知残留：`@Grab` 目前挡不住（2026-11-10 第三轮，未修，原因如下）

`@Grab` 是 Groovy 的 **AST 变换**，会在编译期按注解里的 group/module/version
从 Maven 仓库**下载 jar 并加进类路径**——等于让脚本自带任意第三方代码。
实测三处都拦不住：写在脚本体、`class` 上、方法上，都能一路走到
`groovy.grape.Grape.getInstance()`（加了 Ivy 就真会下载）。

试过并确认**无效**的两条路（别再重复）：

| 尝试 | 为什么无效 |
|---|---|
| `SandboxCustomizer` 里按注解名拦 | 该变换注册在**全局**变换表，跑得比任何 `CompilationCustomizer` 都早——AST 检查根本来不及 |
| `CompilerConfiguration.setDisabledGlobalASTTransformations` | 对本机 Groovy 5.0.6 无效果（class/方法上的 `@Grab` 仍照跑） |

**当前为何不算漏洞**：本项目**没有把 Ivy 打进去**（jar 里 `org/apache/ivy` 类数为 0），
所以 `@Grab` 现在只会抛 `NoClassDefFoundError`，**下载不下来**。
但这是**打包巧合，不是控制**——一旦有人补上 groovy-ivy 模块、或换个 classpath，
这条通道就静默打开。

**要真修需做**：在 `ScriptLoader` 换掉 Groovy 的默认变换注册方式
（如用 `CompilerConfiguration.setCompilationCustomizers` 重建一份干净的变换链，
或在类加载层屏蔽 `groovy.grape.*`），并**先用三处载荷验证拦得住再提交**。
登记在 docs/26 待决策——修它前先读这一节。

因此两条硬约束：

1. **不要退回只拦类名**。加豁免方法名前先想清楚它是否构成反射入口；
   新增高危 API（JDK 每次升级都可能带新的）要同时补进黑名单与 `SandboxTest`。
2. **沙箱不是安全边界**。真正的边界仍是「脚本来源可信」（见 docs/15 §4.4）。
   JDK 25 已无 SecurityManager，这一条短期不会变。

## 编码约定

- 语言：引擎 Java 25 + Maven（单模块）；**桌面端 Rust + GTK4**（`desktop/`，独立 crate）。脚本运行时为 Groovy。
- **日志中文化**。
- 代码简洁易懂，不做炫技式抽象；重依赖下沉到对应插件模块，内核保持薄。

## 构建与命令

- **必须用 JDK 25 构建**：`java`/`mvn` 都不在 PATH，别直接 `mvn`。
  → 统一用 `tools/bin/hx-mvn`（自动定位 `~/.jdks` 下含 25 的 JDK：本机现有
  `graalvm-ce-25.0.2` 与 `jdk-25.0.5+8`，按名排序取前者；Maven 取
  `.m2/wrapper/dists` 的 3.10.0）并注入 UTF-8。
- **中文日志**：JDK 在 Windows 下 stdout 默认 GBK，启动需带
  `-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8`。
- **桌面端**：`cd desktop && cargo run`（GTK4 由本机 gvsbuild 提供，pkg-config 自动找）。
  **代启引擎**：窗口里点「启动引擎」即可（引擎未起时才出现该按钮）——
  桌面端会拉起 `hx-run serve` 子进程，关闭窗口随之停止。
- 辅助脚本（遵守全局约定，不直连 shell；**2026-11-10 起为 Go 编写**，见 `tools/README.md`）：
  - `tools/bin/hx-mvn <参数>` —— Maven 包装（自动用 JDK 25 并注入 UTF-8）
  - `tools/bin/hx-run cli|serve ...` —— **启动工具**（自动处理 JDK 25 与 classpath；
    加 `--dry-run` 只准备不启动，`--classpath` 走 target/classes）
  - `tools/bin/hx <子命令>` —— **一把梭入口**（2026-11-11 增）：CLI 子命令前自动补 `cli`
    （`hx run x.groovy` ≙ `hx-run cli run x.groovy`）；`hx demo` 一键建演示工作区并跑通；
    根目录 `hx.cmd` 转发到它，仓库根下直接敲 `hx` 即可
  - `tools/bin/hx-probe` —— 环境与网络探测
  - `tools/bin/hx-deps` —— 中央仓库版本查询
  - `tools/bin/hx` 等六个构建：`cd tools && go build -o bin/hx-mvn.exe ./cmd/hx-mvn`
  - 历史一次性脚本（保留存档，非日常入口）：`rename_brand.py`（品牌重命名）、
    `flatten_pkgs.py`（包扁平化）、`m0_spike.py` / `m0_spike2.py`（M0 依赖实测）

## 已实测锁定的依赖版本

Groovy 5.0.6 · Apache POI 5.5.1 · PDFBox 3.0.7 ·
picocli 4.7.7 · SnakeYAML 2.4 · HikariCP 6.3.0 · ZXing 3.5.3 · ICU4J 77.1 · JUnit 5.12.2 ·
MyBatis 3.5.19 · Flyway 11.8.2 · mysql-connector-j 8.4.0（runtime，驱动进 fat jar）· h2 2.3.232（仅 test）
（Groovy/POI/PDFBox/HikariCP 已在 JDK 25 实跑验证；MyBatis/Flyway 经 seed.store 测试在
h2(MODE=MySQL) 全链实跑；其余为版本存在性确认。详见 `docs/10-M0依赖实测记录.md`）
**桌面端**：Rust 1.100.0 + GTK 4.24.1 + libadwaita 1.10.0（本机 gvsbuild，
已实测能编译、能起窗口、能调引擎 `/api/health`；JavaFX 21.0.8 已移除，见 docs/26 §40）
**不使用 Spring Boot**：Web 后端用 JDK 内置 `HttpServer`，不引入任何 Spring 依赖。
（备查：PDFBox 会带 `commons-logging`，与 Spring 系框架日志冲突——见文档 10 §3。）

## 踩过的坑（2026-11-09 集中审计，都是真花过时间的）
1. **`run` 返回 0 不等于产物对**。实测过 manifest 里 `files: []`、表压根不存在、
   而日志最后一行是 `Shutdown completed`。验收必须逐环节对账（字节宽度、行数、
   关联取值、多 sink 互校、库里跑 SQL），不能看退出码或末行日志就下结论。
2. **改缺陷时别「顺手多加一点」**。曾顺手给 JDBC 字符串列按首行长度定宽，
   立刻被 `Value too long for column` 打票——`maxLen` 是每行不同的上限，不是不变量。
3. **看到「明显不友好」的既有行为，先确认它是否在守某条边界**。曾想把 `replay`
   的默认工作区改成「清单脚本自身所在目录」，那会让 `isUnder(script, dirname(script))`
   恒真、防篡改校验报废——代码注释里早就否决过同一方案。
4. **不要用脚本的「查找替换」改源码**（尤其含反斜杠、引号、或要按行号/下标切片的改动）。
   用编辑工具或手改。`str.replace` 目标不匹配时**静默失败**，`\\n` 会被吃成真换行，
   按起止下标切片会吃掉闭合括号——这类损坏编译前看不出来，报错位置还离病因很远。
   本会话在同一处连踩三次（`TextReader`、`hx-probe`、`buildutil_test.go`）。
   详见 `tools/README.md` 同名一节。
5. **用「改坏代码看测试是否变红」验证测试时，必须先确认改动真的生效**
   （`assert 原文.count(目标)==1` → 写回后 grep 回读 → 单独跑一次看行为变了）。
   本会话两次因 `str.replace` 静默失败而误判「测试是空转的」。
6. **改完立刻编译一次**（Java 侧 `hx-mvn -o compile`，Go 侧 `go build ./... && go test ./...`）。
   曾用字节/按行替换吃掉一个类的闭合括号，`target/classes` 残缺，
   后面几轮命令全报 `ClassNotFoundException`，绕了很久才定位。
7. **往既有文本文件追加内容前先看它的行尾风格**，用字节级读改写回；
   文本模式整体覆写会把 LF 文件变成 CRLF，diff 显示近 800 行而真实增量只有几十行。
8. **`target/classes` 可能被部分清理**。若命令突然报
   `ClassNotFoundException: com.bb_docs.hermitix.seed.cli.Main`，先 `hx-mvn -o clean compile`
   再怀疑逻辑。
9. **构建命令失效时，测到的是旧产物**。2026-11-10 调 `python tools/mvn.py`——
   那个脚本早前重构 Go 时已删，命令实际没执行，我拿旧 jar 测出「修复没生效」，
   差点误判成修错方向（同类事故连踩三次）。**现在有机械防呆**：
   改完代码跑 `tools/bin/hx-stamp`，它会比对 `src/` 与 `tools/` 的最新改动时间与
   `target/*.jar`，过期就以退出码 1 明确告知「现在验的是旧代码」。
   CLI 侧验证也可优先用 `hx-run --classpath`（直跑 `target/classes`，从根上绕开 jar 陈旧）。
10. **「读不了工作区文件」先问编码，别只问路径**。字典文件原先硬编码 UTF-8，
    `encoding: GBK` 的工作区读 GBK 字典直接抛 `MalformedInputException`，
    而报错只说「无法读取字典文件」——既不说编码不符、也不说该用什么。
    **结论：读工作区里的文本资源（字典、配置）一律传工作区的 `defaultEncoding()`，
    报错里要点明「按什么字符集解码」**；否则用户面对一句正确但无用的报错无从下手。
   跨进程时字符集名要随任务过网（不能靠执行节点那一份 `hermitix-seed.yaml` 猜）。
11. **`Generator.params()` 与代码实读的参数必须一一对应**（两个方向都是坑，见
   docs/26 §17）。声明了不读 = 表单上画个没用的输入框（幽灵字段）；读了不声明 =
   用户根本没地方配，且**不报错**——`GeneratorCatalog` 的说明还写着「可配」。
   内部生成器实测两类都中过：`seq` 的 `prefix/width` 长期配不到，
   `uscc.region`/`name.givenLength` 是纯虚构。新增/改生成器参数时同步改
   `GeneratorParamsConsistencyTest` 的期望表，它会双向盯着。
12. **`git checkout -- <文件>` 会把没提交的改动一起吞掉**（2026-11-10 实踩）。
   我当时用它撤回一处「注入缺陷」的验证改动，结果把同一文件里真正的修复也
   退回成旧版——**测试全绿，但绿的是空转**：被测的功能已经没了。
   是靠 `grep` 计数发现方法名出现 0 次才抓到，差点提交上去。
   与坑 4 同族但更阴：那条是"替换静默失败"，这条是"还原静默吞工作"。
   **正道**：撤回注入改成用 `Edit` 工具精确还原那一行，别用文件级 checkout；
   万不得已用了，**立刻 grep 关键符号确认它还在**，再看测试绿不绿。
13. **「只列一层」的遍历是一整类静默漏报，别只看顶层**。
   `Files.list` + `Files::isRegularFile` 会**把目录本身也滤掉**，于是顶层以下的
   文件压根不在结果里。`Verifier.unlistedFiles` 就这么漏了两年：
   往批次子目录里塞一份逐字节相同的产物，`verify` 照样报「核验通过」rc=0
   （2026-11-11 修，见 docs/28 §27）。**判据：这段代码要覆盖的文件，
   是不是真的只可能在顶层？** 本项目产物**本来就会落子目录**（每行一图、
   `path` 自带子目录，`Manifest.write` 为此记相对路径）。同类要一并想：
   WriteLog 白名单、`outputRoot` 越界检查、zip 解包后的清理——都要按**递归**想一遍。
   反向：递归后必须补一条「清单确实列了子目录产物 → 必须通过」的用例，
   否则递归方案会把合法批次全判红，比漏报更糟。
14. **控制台显示不可信，字符层面的损坏要按 codepoint 看**。
   GBK 控制台渲染 UTF-8 中文时，`print(repr(line))` 吐出来的中文是乱码，
   两次 dump 同样的行却能看出"不一样"，差点让我误判文件没问题。
   定位一个疑似丢失的 `\`：`text.count(chr(13)) - text.count(chr(13)+chr(10))`
   先数**裸回车**，再把可疑字符显式标出来
   （`'<CR>' if ord(c)==13 else c`）。本次 `qrcode\row_1.png` 里的 `\r`
   被 Python 字符串吃成真的 0x0D，混在 CRLF 文件里"看起来像少个反斜杠"——
   **同一个字符串里两处同类字符一处塌了一处没塌，所以"看一眼觉得没问题"不作数**。
15. **给 record 加字段后，搜所有「重建这个 record」的地方**（2026-11-15 实踩）。
    给 RunOptions 加 fromIndex/toIndex 时，构造与读取端都改了、编译全绿，
    但 `RunService.run` 入口为绝对化 outputRoot 会**重建** RunOptions——
    重建用的是旧 8 参便捷构造，新字段在那一行**静默丢失**：CLI 传了 --from 50、
    引擎收到 0，且没有任何警告。判据：改 record 组件后，全局搜
    `new 该类型(`，每一处都要确认新字段有透传（或在便捷构造里给安全默认）。
    探针定位法：在构造点与读取点各打一行 stderr，一次就能看出值在哪一跳丢了。
    另：`mvn -q compile | Select-Object -First N` 这种管道会**提前终止**编译进程、
    旧 class 一直在跑——编译输出要么落文件要么全量看，别用会截断的管道。
16. **文档里的数字也要机械钉住，别靠每次手工改**。
   `CLAUDE.md` 那句「N 项测试（Java）、M 项测试（Go）、14 条顶级 CLI 命令」
   是三个**每次改代码都会漂**的数字，此前全靠我手改——本轮就漏改过一次
   （写完 `VerifierTest`/`ReplayerTest`/`ConsistencyTest` 新用例后仍写着旧数）。
   现已由 `DocsConsistencyTest` 三条断言机械对齐：Java 测试数（读
   `target/surefire-reports` 之和）、CLI 命令数、命令名清单（都对着 picocli 注解）；
   Go 侧同理由 `buildutil.TestClaudeMdGoTestCountIsCurrent` 钉住（数
   `tools/**/*_test.go` 里的 `func Test` 个数，配套一条断言**没有 t.Run 子测试**，
   否则"函数个数"与"实际用例数"不等、等式不成立）。
   **加测试/加命令后不用再手改这两处**；若 CI 说这两个数字不符，那是真的不符。
   注意三个边界：① Java 测试数取的是**上一次全量跑**的报告，所以
   `-Dtest=某类` 单跑时它会自动跳过（阈值 20 个 XML 文件）；
   ② `target/` 不自动清理，删掉的测试类会留孤儿 XML 平白多算——
   故按 `target/test-classes` 下类是否还在过滤（实测凭空多过 1 项）；
   ③ Go 那条**会数到自己**（它自己也是两个测试函数），改它自身条数时
   要连 CLAUDE.md 一起改，否则它先红——自指的必然，不是缺陷。

## 目录

- **设计 authority**：根 `../docs/` 六册树（本项目见 03 册造数域册；原位 `docs/` 已归档只读，禁引为规格）。
- `desktop/` —— 桌面端（Rust + GTK4，C/S 客户端；`cargo run` 起窗口，连引擎 `serve`）。
- `output/` —— 产出目录（运行期生成，不进版本库）。
- `tools/` —— Go 辅助脚本（遵循全局约定：不直连 bash/PowerShell；见 `tools/README.md`）。
  历史一次性 Python 脚本留档不删：`m0_spike*.py`（M0 依赖实测）、
  `rename_brand.py`、`flatten_pkgs.py`。
