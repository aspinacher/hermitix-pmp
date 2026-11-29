# Hermitix 挡板平台 — 项目约定

银行挡板（stub / mock）虚拟化平台：把接口挡板做成可配置、可调试、可发布的工程化产品。
**本项目为纯挡板运行时，无管理台**（2026-10 已彻底移除，不再规划）。
跨项目通用规则见 `~/.claude/CLAUDE.md`，本文件只写**本项目专属**内容。

## 运行规则（本项目注意点）

- Java 构建与测试统一使用仓库自带 **Maven Wrapper**，Git 操作使用标准 `git` 命令；
  Windows 下注意换行符与编码差异，长输出落盘到 `.tmp/` 后读取，避免终端显示造成误判。
- 代码尽量简洁易懂，不炫技式抽象；**日志中文化**。
- 每完成一个阶段就 `git commit`（结合 git 做增量审查与回退）；每次改完做**适度**验证
  （小改动针对性验证；全量 e2e 仅大改动或用户明确要求时跑）。
- **昂贵命令只跑一次**：构建 / 打包 / 全量测试输出落盘到 `.tmp/`，之后读文件分析，不反复重跑。
- 项目根目录不随意新增文件；大任务先出方案、结果落到工作区根 `../docs/` 六册树（规格）或 `.scratch/`（过程草稿）。

## 技术栈

- **Java：运行时/工具链 JDK 25**（LTS，本机 Temurin 25.0.5+8，位于 `C:\Users\<你>\.jdks\jdk-25.0.5+8`；
  通过 `JAVA_HOME` 显式选择，避免 Maven Wrapper 拾取旧 JDK），
  源码级 `maven.compiler.release=25`（2026-11-18 统一技术风格规范 §1#1；
  ADR D5/D6 见第一档归档 `../_doc-archive-2026-11-25/hermitix-mock-docs/`，现行 authority＝根 `../docs/02_架构规制/30_卫星工程规范/挡板-项目级工程规范-v1.md`）+ Maven（`mvnw`）
- Netty 4.2（各协议服务自建 pipeline；2026-11-18 由 4.1.115 升 4.2.21，解除 4.1 在 JDK 22+
  「连接 Established 但无 IO 事件」造成的运行时上限）——**默认构建不引入任何宿主框架**（宿主方向经 `-P<宿主>` profile 叠加）
- **双脚本语言（M13）**：Groovy 4（`scriptType` 缺省）+ Lua 5.2（luaj-jse，`scriptType: lua`）——交易脚本按 `transaction.yaml` 的 `scriptType` 分派，存量 groovy 交易零改动
- Jackson / SnakeYAML / logback
- WAR 挡板：内嵌 Tomcat（tomcat-embed-core / jasper）
- 前端：**无**（挡板运行时无 UI）

## 目录布局（Java 工程在仓库根）

**Java 工程在仓库根**（2026-11-18 统一规范 §2：单模块 pom.xml 在根；此前 Java 在 `impl/java/`，
已整体 `git mv` 迁根并保留 git 历史）。分支命名规范见第一档归档 `../_doc-archive-2026-11-25/hermitix-mock-docs/跨分支对照/`。

```
pom.xml  mvnw  mvnw.cmd  .mvn/
src/{main,test}/                       # 基线源码
framework/{micronaut,quarkus}/         # 宿主增量（经 -P<宿主> 叠加；springboot 已于 2026-11-18 移除）
target/                                # 构建产物（不入库）
```

> **2026-11-09 起 main 只保留 Java 实现。** Go / Rust / OpenResty 三条语言实现
> （`impl/go`、`impl/rust`、`impl/openresty`）与共享夹具 `impl/testdata`
> 整体维护在 **`preview/multi-lang`** 分支——它们在 main 上曾被一并跟踪，
> 但跨端契约校验需要那三份代码在场。要校验契约同步或运行语言实现，
> `git checkout preview/multi-lang`（该分支是一个完整快照，不是增量），再按各实现目录的说明执行；
> main 不提供统一的三端校验入口。

`tools/`、`scripts/`、`docs/`、`wars/`、`offline/` 都在仓库根（与运行期 CWD 契约绑定）。

| 方向 | 子目录 | 承载 | 入口类 |
|---|---|---|---|
| 宿主 · 无（基线） | `src/` | 默认构建 | `com.bb_docs.hermitix.HermitixApplication` |
| 宿主 · Micronaut 4.7.0 | `framework/micronaut/` | `-P micronaut` | `…boot.MicronautHermitixApplication` |
| 宿主 · Quarkus 3.15.1 | `framework/quarkus/` | `-P quarkus` | `…boot.QuarkusHermitixApplication` |
| 语言 · Go / Rust / OpenResty | **见 `preview/multi-lang` 分支的 `impl/{go,rust,openresty}/`** | 各自构建 | 见该分支各 `impl/*/README.md` |

- **构建**：`./mvnw clean package` = 纯 Netty；`./mvnw clean package -P <宿主>` 叠加宿主（可重复 `-P`）。
  - **Maven 工程根 = 仓库根**（`pom.xml`/`mvnw` 都在根），须从本目录执行 Wrapper；
  - netty / micronaut：shade `Main-Class` 即入口，`java -jar target/hermitix-mock-<版本>.jar` 可用；
  - quarkus：fat jar **仍是**纯 Netty 入口；宿主经 `target/quarkus-app/quarkus-run.jar` 起
    （`-Pquarkus` 的 `quarkus:build` 绑在 `prepare-package`——必须早于 shade，见 pom 注释）。
- **运行期 CWD = 仓库根**：`scripts/<mode>`、`wars` 均按 CWD 相对解析——
  从别的目录起 jar 会找不到 `scripts/`（测试的 surefire workingDirectory 也钉在仓库根）。
- 约定：**框架代码与框架依赖只留在 `framework/<宿主>/` 子目录 + 该 profile**，默认构建零宿主依赖。
- **三条语言实现路线在 `preview/multi-lang` 分支**（`impl/go` / `impl/rust` / `impl/openresty`，
  该分支内是唯一开发位）——**main 不跟踪它们**，故下述命令均需先切分支：
  - **Go / Rust**：**自有内核**的完整挡板（不依赖 Java 代码），交易逻辑用 **Lua**；
    覆盖**五个可适用模式**（http/job/mq/tcp/proxy；war 需 JVM 不适用）；跨端一致性验证按该分支
    各实现目录的现存说明执行，main 不再提供统一入口。
  - **OpenResty**：**入口治理层**——nginx 反代到 Java 服务化层，**不跑交易脚本**。
  - **性能现状**（2026-11-05）：lang-go ≈ Java 的 **94%**（过 P6 门槛）、lang-rust ≈ **51%**。
- **netty 版本仲裁是带宿主 profile 的共同老坑**：框架 BOM 会把 `netty-common`/`netty-codec` 拉到比项目低、
  与 `netty-buffer`/`netty-handler` 混装 → `HttpObjectAggregator` **静默丢事件**（端口在听、请求 READ 进来、
  零响应零异常）。锁法见 pom 里各 profile 注释：quarkus 用前置 `netty-bom`，micronaut 用**直接依赖**锁版。

## 运行模式（`--mode=`，互斥启动）

`httpServer` / `tcpServer` / `mqServer` / `warServer` / `jobServer` / `proxyServer` / `kafkaServer` / `mqttServer` / `fileServer` —— 各自读 `application-<mode>.yaml`，
脚本目录 `scripts/<mode>/`。入口**必须显式给 `--mode=`**。

## 目录约定

```
src/main/java/com/bb_docs/hermitix/
├── HermitixApplication.java   # 纯 Netty 启动入口（仅解析 --mode 并委托 Starter）
└── mock/
    ├── base/             # Json / 抽象 Netty 启动器 / 抽象 Groovy 引擎 / Metrics / Csv
    ├── config/           # ConfigLoader（YAML + 覆盖文件 + 占位符）
    ├── contract/         # 脚本契约（请求/响应上下文基类）
    ├── engine/           # Groovy 脚本引擎（按协议：http/tcp/mq/job）
    ├── metrics/          # 监控端点（Prometheus /metrics + /status）
    └── http|tcp|mq|job|war|proxy|kafka|mqtt|file/   # 各协议挡板运行时（Netty pipeline / codec / route）
```

- **设计文档**：深度架构 authority ＝ 工作区根 `../docs/` 六册树——本项目域册
  `../docs/03_领域设计/30_F3_质量工程/M16_挡板联调/挡板-域册-挡板联调-v1.md`、工程规范
  `../docs/02_架构规制/30_卫星工程规范/挡板-项目级工程规范-v1.md`、批次门禁
  `../docs/04_过程协作/20_卫星批次门禁/挡板-批次与门禁-v1.md`、部署运行
  `../docs/05_运行运维/20_卫星部署运行/挡板-部署与运行-v1.md`。原位 `docs/`（原三通道手册）已归档只读于
  `../_doc-archive-2026-11-25/hermitix-mock-docs/`，**禁引为规格**。改行为请同步改根树域册。
- **术语表**：`CONTEXT.md`（本目录）；**用大模型的规范与高频误报模式**见归档件
  `../_doc-archive-2026-11-25/hermitix-mock-docs/大模型使用规范*.md`（历史沿用，新会话以根树＋本文件为准）。
- **工具链**：现存工具与各自执行方式见 `tools/README.md`；Java 工程使用 Maven Wrapper，
  Go 子模块在各自模块目录执行原生命令，不在根目录新增统一包装入口。

## 挡板运行时要点

- **交易组 = zip 包**：脚本目录 `scripts/<mode>/<组名>.zip`，引擎按 mtime + SHA-256 检测变更并热加载
  （`mock/base/AbstractGroovyScriptEngine`，`_common.zip` 供全组共享 lib）。
- **脚本静态校验**：交易组 / `_common.zip` **解压后、加载前**扫描 `*.groovy` 与 `*.lua`（M13 起两种语言都扫——Lua 用 luaj 编译试运行验语法），
  按 `hermitix.scriptValidation`（`strict` 默认**拒绝加载** / `warn` 仅告警 / `off` 关闭）处理；被拒走「坏包」路径、
  旧组毫发无损。见《平台公共/02》§3.4（`mock/base/ScriptValidator`）。
- **多端口/多组（TCP）**：TCP 端口由交易组决定，同进程跑多个 TCP 组会争抢端口——一组一实例。
- **脚本异步执行**：脚本在**独立业务线程池**（`ScriptExecutor`）执行、**不在** Netty 事件线程；默认 **30s 超时**
  （超时回错误响应）。死循环脚本**不阻塞事件线程**，但会占死一个业务线程（Java 无法强杀，见《平台公共/00》L-4）。
- **监控**：每个进程暴露 Prometheus 拉取式 `/metrics`（按**接口**：组+交易的 TPS / 响应时间直方图 / 成功率；
  标签含 `mode`/`instance`/`group`/`transaction`；另含 **JVM 基础指标**：内存/线程/GC，
  MXBean 采集零依赖）。端口 `hermitix.metrics.port`（默认 **19999**），
  实例名取 `HERMITIX_INSTANCE` / `hermitix.metrics.instance`（缺省主机名）。见《平台公共/03-监控指标》。
- **无公网环境**：须能离线运行（无 CDN 之类依赖）。

## 常用命令

> 以下命令均从本项目根目录执行。Windows 可使用 `mvnw.cmd`；Unix 环境使用 `./mvnw`。
> 构建与测试串行执行，长输出写入 `.tmp/` 固定日志文件后读取。

```bash
./mvnw clean compile                  # 编译
./mvnw test                           # 全量测试，同时产出 JaCoCo 报告
./mvnw test -Dtest=类名                # 定向测试
./mvnw clean package                  # 打 fat jar
./mvnw clean package -P micronaut     # 叠加宿主，可按需替换为 quarkus
java -jar target/hermitix-mock-1.1.2.jar --mode=httpServer

git add <路径...>                     # 按路径暂存，不使用笼统全量暂存
git commit -F .tmp/msg.txt            # 中文提交信息先写 UTF-8 文件
git status --short
git log -n 5
git push origin main
```

> **`.tmp/` 是落盘供读的，不是垃圾场**：昂贵命令输出落此、之后读文件分析；
> 日志使用固定名覆盖写入，不再需要的过程日志应及时清理，不提交到版本库。
> 已删除的统一辅助工具不再提供打包、文档、跨端或全量冒烟守卫；不得把这些能力写成现行命令。

> **Git 中文硬规则**：中文内容绝不进 bash heredoc（GBK 代码页会**静默**毁全角标点）。
> 要给 git 传中文信息 → Write 写 `.tmp/*.txt` 再 `git commit -F`；写完自检
> `bytes.decode('utf-8')` 严格解 + 数 `chr(0xFF0C)` 是否为 0（为 0 即被吞）。


## 注意

- **shade 的 fat jar 必须声明 `Multi-Release: true`**（pom 里已加，改 pom/换依赖时**别弄丢**）：
  依赖里有 MR-JAR（`META-INF/versions/N/` 覆盖层）时，少了该清单属性 JVM 就不会加载覆盖层，
  依赖会**悄悄回落旧实现**。修改打包配置后应检查产物清单。
- **打包前先 `clean`**：Maven `resources:resources` 只复制**不删除**——从 src 删掉的资源会残留在
  `target/classes` 并被 shade 打进 jar，需通过干净构建避免旧资源混入。
- `scripts/**/*.zip` 被 `.gitignore` 显式放行（引擎运行时加载用）；其它临时目录/包不要提交。

## 项目记忆

**位置 `<repo>/.claude/memory/`**（随 repo 走，便于版本管理与迁移；不是 Claude Code 默认的
`~/.claude/projects/<slug>/memory/`）。索引见 `.claude/memory/MEMORY.md`，每条独立成文件。
新增记忆前先查索引，避免重复；发现过时条目直接改或删。

**历史边界（已消解，2026-11-07）**：曾因 rebuild 把 `.claude/memory/` 带进四条 `framework/*` 分支，
导致记忆「五处各存一份、静默漂移」；也曾因 `framework/` 同名目录，使 `git rev-parse framework/netty`
这类**求对象 ID 的命令**解析成同名提交（只打一行 ambiguous warning、不报错）。
**2026-11 宿主方向并入 `framework/<宿主>/` 后**这些坑随之消解，且
**8 条陈旧分支已于 2026-11-07 全部删除**：`framework/{springboot,micronaut,quarkus,netty}`、
`lang/{go,rust,openresty}`（均已被 `impl/` 并入取代）、`feature/declarative-transaction`（已全并入）。
各尖端由 `archive/<原分支名>` 标签固定（7 个·提交因此始终可达），**一键还原**：
`git branch <原分支名> archive/<原分支名>`。现本地有 `main` 与 `preview/multi-lang`（后者是语言实现的完整快照）。
（另：旧记忆处 `~/.claude/projects/<slug>/memory/` 也已归档，见 `.claude/memory/MEMORY.md` 索引。）

## Agent skills

### Issue tracker

Issue 以本地 markdown 跟踪：文件名落在 `.scratch/<feature>/issues/`（远程为 gitee）。细则见第一档归档 `../_doc-archive-2026-11-25/hermitix-mock-docs/agents/issue-tracker.md`。

### Triage labels

沿用默认五个标签（`needs-triage` / `needs-info` / `ready-for-agent` / `ready-for-human` / `wontfix`）。细则见第一档归档 `../_doc-archive-2026-11-25/hermitix-mock-docs/agents/triage-labels.md`。

### Domain docs

单上下文：根目录 `CONTEXT.md` 术语表 + 工作区根 `../docs/` 六册树设计正文（ authority 见上「设计文档」条）。
门面与参与：根 `README.md`（项目是什么/怎么跑）+ `CONTRIBUTING.md`（环境/命令/提交约定/验证纪律）——对外介绍用 README，别用本文件（本文件是**项目专属约定**，假定读者已是协作者）。
