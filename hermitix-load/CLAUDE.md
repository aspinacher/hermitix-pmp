# hermitix-load

> 压测引擎（Load Testing Engine）。**脚本编写方式与部分架构参考 LoadRunner**，
> 执行模型（三段流水线 + 线程池 + 流控）与数据回流为自有设计。

## 文档权威（2026-11-27 文档治理后）

- **唯一设计 authority ＝ 根 `../docs/` 六册树**（00_索引导读～05_运行运维）；本项目对应件为
  `压测-` 前缀系列（01 册项目定位与能力清单、02 册压测-项目级工程规范、03 册压测域册、
  04/05 册压测批次门禁与部署运行，均在根树下）。
- 原位 `docs/`（原「01-架构总览」～「24-项目重命名指南」等）已整体归档只读于
  `../_doc-archive-2026-11-25/hermitix-load-docs/`，**禁引为规格**。
- 本文件中形如 `docs/NN …` 的指针均指上述归档件，仅作工程教训／决策溯源；凡与现行代码
  不符，以代码与根树为准。

## 项目定位

一个自主可控的分布式/单机压测引擎。

### 与 LoadRunner 的关系

| 维度 | 对齐方式 |
|---|---|
| **脚本编写** | 高度对齐：三段式 `Init`/`Action`/`End`、事务、集合点、参数化、关联、思考时间、检查点 |
| **架构** | 部分对齐：Controller / Agent（负载机）分离，但 sink 与 Agent 主动出站是自有设计 |
| **执行模型** | 自有：**报文组装与发送线程池解耦的三段流水线**，打破"一个用户 = 一个线程"的传统模式 |
| **参数化** | 自有增强：本地 `.dat` 之外，支持从**测试数据管理引擎（TDM）**集中取数 |

### 三个核心设计决策

1. **三段流水线**（组装池 / 发送池 / 处理池）：CPU 段与 IO 段互不挤占，
   报表可独立看到 `composeMs` / `netMs` / `processMs`，定位瓶颈不再靠猜。
2. **流控与资源解耦**：`open` / `fixed`（令牌桶精确控 TPS）/ `closed`（固定并发用户数）三种模式，
   "虚拟用户"降级为状态载体而非执行流。
3. **数据回流多 Sink**：执行机不感知部署模式，`standalone` 与 `distributed`
   共用同一条执行代码路径，差异只在装配了哪些 sink。

## 技术栈

> 2026-11-14 重构后（决策记录见第一档归档 `../_doc-archive-2026-11-25/hermitix-load-docs/23-重构方案.md`）：

| 组件 | 语言/技术 |
|---|---|
| 压测引擎 | **Java 25 LTS**（GraalVM CE 25.0.2） |
| 引擎统一风格（2026-11-18 P2） | **Netty 4.2.21**（serve/controller 服务端）· **Jackson 3**（tools.jackson，JSON 唯一）· **SLF4J2+Logback**（traceId 占位，日志走 stderr）· **MySQL8+MyBatis+HikariCP+Flyway**（`store/`，schema hermitix_load，环境变量 `HERMITIX_LOAD_DB_*` 装配，未配置即停用） |
| 代理服务（执行节点管理） | **Rust** |
| 桌面端 | **Rust + GTK4**（gvsbuild 运行时） |
| 协议插件 | **jar 插件**（2026-11-17 拍板全协议 jar 化，方案见第一档归档 `../_doc-archive-2026-11-25/hermitix-load-docs/协议插件/`；存量 C ABI DLL 桥接过渡） |
| 辅助工具（build/verify/compare/mock） | **Go** |
| 脚本形态 | **zip 包**：jar+配置 / groovy+配置 / lua+配置 |

- Go 旧版引擎在备份分支 `backup/go-engine`、`backup/go-gtk-desktop`（不再演进）
- 运行环境：Windows 10，IntelliJ IDEA，bash 工具走 Git Bash

### 关键环境约束

**bash / Git Bash 中没有把 `go.exe` 加入 PATH**（IDEA 内部有）。所以
**所有构建、测试、运行一律通过 `tools/` 下的 Go 辅助工具执行**，
不要在 bash 里直敲 `go build` / `go test`。入口是 `tools/build/` 下的
`build.cmd` / `test.cmd` / `java.cmd`（定位 go.exe 后 `go run ./tools/build`）；
go.exe 候选表在 `tools/build/main.go` 的 `goCandidates()` 与各 .cmd 里。

## 构建 / 测试

```bash
tools/build/build.cmd all          # 全量:vet + Go 工具 + Java 引擎 + Rust 代理/桌面(release 到 bin/)
tools/build/build.cmd vet          # 仅 Go 工具静态检查
tools/build/build.cmd build        # 仅 Java 引擎编译(委托 java.cmd build)
tools/build/build.cmd tools        # 仅 Go 工具(mockserver/stopgui/compare)
tools/build/build.cmd rust         # 仅 Rust 代理/桌面(release,拷到 bin/)
tools/build/java.cmd test          # Java 引擎全量测试(当前 193/193)
tools/build/build.cmd smoke        # 引擎服务链端到端冒烟(serve+zip+report+秒桶样本)
tools/build/build.cmd smoke-dist   # 分布式全链冒烟(controller+agent+汇聚差值 0)
tools/build/build.cmd verify       # **发布前一键全验**:构建+测试+双冒烟,任何一步失败即停
tools/build/build.cmd package      # LoadRunner 式安装包(含 jlink JRE,目标机免装 JDK)
tools/build/java.cmd build|jar|plugins|clean  # Java 编译/示例 jar/清理
mvn -f java/pom.xml compile|test  # Maven 构建(P1 起 canonical:JDK25 release=25,依赖走中央仓/aliyun 镜像)
```

**冒烟的意义**：单测验证不了"服务端起得来、包跑得完、报表出得来"——
`build.cmd smoke` 把 serve 链固化成一条命令（起 mock+serve → 跑场景 →
校验 report 迭代/错误率/事务口径 1:1/秒桶带样本池），改动 serve 或
引擎执行路径后**先跑它再提交**。

- Rust 单独开发时直接 `cargo build`(agent-rs/ 与 desktop-rs/);
  desktop-rs 构建需要 `PKG_CONFIG_PATH` 指向 gvsbuild 的 lib/pkgconfig,
  运行需要 GTK 的 bin 在 PATH(winget 装的 gvsbuild 即可)
- 引擎 serve 与 Controller 直接 `java -cp` 跑(见"当前进度"的桌面入口)
- Go 旧版引擎的 cross/verify_linux/verify_all 随引擎退到备份分支,
  工作区不再维护

## 目录约定

```
hermitix-load/
├── java/           Java 引擎主线（pom.xml · src/main · src/test · thirdparty；serve 与 controller 同进程生态）
├── agent-rs/       Rust 代理（注册/心跳/轮询/执行委托/事件/指标转发）
├── desktop-rs/     Rust+GTK4 桌面（设计/运行/结果三页）
├── protocols/      C ABI 协议插件源码（bin/plugins/ 的 DLL 两版共用）
├── tools/          辅助工具（Go：build/ · mock/ · lib/；引擎侧 verify 随旧版入备份分支）
├── examples/       脚本与场景示例（java/ 下按方言分）
├── docs/           （已清空）设计 authority 已迁根 ../docs/，旧稿归档只读
├── bin/            运行时产物（不入库）
└── out/            报告产物（不入库）
```

| 内容 | 位置 |
|---|---|
| 跨项目通用规则 | `~/.claude/CLAUDE.md` |
| 项目规则 / 架构（本文件） | `<repo>/CLAUDE.md` |
| 项目记忆 | `<repo>/.claude/memory/` |
| 方案 / 设计文档 | 根 `../docs/` 六册树（`压测-` 前缀件；原位 `<repo>/docs/` 已归档只读，禁引为规格） |
| 构建 / 测试脚本 | `<repo>/tools/build/` |
| 真机验证脚本 | `<repo>/tools/verify/`（部分依赖旧版引擎，已随备份分支退役） |
| 被测替身（假服务端） | `<repo>/tools/mock/` |
| 杂项工具（比对、停机） | `<repo>/tools/lib/` |
| Java 引擎（含 serve/controller） | `java/src/main/java/com/bb_docs/hermitix/load/` |
| 引擎与桌面的契约 | 第一档归档 `../_doc-archive-2026-11-25/hermitix-load-docs/23-重构方案.md`（engine.json 报文/发现文件；现行 authority＝根树压测域册＋代码） |
| 脚本与场景示例 | `examples/java/`（groovy/lua/jar） |

**e2e 验收在各组件**：Java 单测（`java.cmd test`）+ 组件级真机验收
（serve/Controller/桌面各自起进程联调，验收记录在 git log 与第一档归档 docs/23）。

**Go 旧版引擎已整体退到备份分支**（`backup/go-engine`），工作区不维护；
契约与指标口径的 authority 已迁根 `../docs/` 六册树（归档 docs/ 仅作溯源）。

## 运行时必须遵守的规则

1. 禁用 bash / PowerShell / cmd 直连命令，一律走 `tools/` 下辅助工具
   （入口 `tools\build\build.cmd` / `test.cmd` / `java.cmd`，Go 实现）。
2. 代码尽可能简洁易懂，不要炫技式抽象。
3. 日志中文化。
4. 每完成一个阶段就 `git commit`，结合 git 做增量审查与回退。
5. 每次改完代码做**适度**验证：小改动只做针对性验证；全量 e2e 仅在大改动或用户明确要求时跑。
6. 项目根目录不随意新增文件，新增前先规划目录归属。
7. 修改代码不要破坏 IntelliJ IDEA 的项目结构。
8. 大任务先做规划并记录过程，产出物落 `.task-memory/`（工作件）或根 `../docs/`（对外规格，按册落位）。

## 当前进度

> 上一次完整状态见 git log(2026-11-14/15 重构六期 A–F 与后续演进)。
> 本节只维护"当前能跑什么、还欠什么"。

## 新栈当前状态（2026-11-15）

### 已落地（全部有 e2e 或真机验证）

- [x] **Java 引擎主线**（`java/`，JDK 25）：三段流水线/三种流控/三段脚本生命周期/
      集合点/关联/TDM 双通道/六个 sink/SLA 退出码/停止/脚本 zip 包
      （jar+配置 / groovy+配置 / lua+配置，**不解压按后缀识别**）；
      测试 `tools\build\java.cmd test` 或 `mvn -f java/pom.xml test` **198/198**
- [x] **引擎服务端**（`com.bb_docs.hermitix.load.serve`）：HTTP 127.0.0.1 + 发现文件
      `engine.json`（启动写/退出删/桌面验 pid 存活防陈旧）；
      场景与脚本 CRUD、运行启停、SSE 实时流（`/api/run/stream`）、
      运行中控制（`/api/run/control`：extendSeconds/setDurationSeconds/
      setTPS/stop，与 CLI 的 control.yaml 同一条路径）
- [x] **Rust 代理**（`agent-rs/`）：注册/心跳/轮询/经 serve 执行/
      完成追踪/事件上报(task_started|finished|failed)/指标转发
      （引擎快照增量 → Controller）；serde 必须
      `#[serde(rename_all = "camelCase")]`（协议字段与 Go 版 JSON tag 逐字一致）
- [x] **Java Controller**（`com.bb_docs.hermitix.load.controller`）：六端点（与 Go
      `internal/protocol` 逐字一致）+ 算力分片 + 桶汇聚
      （分位数在合并全集上算）+ 事件存储 + `/api/controller/metrics|report`
- [x] **分布式全链**：Controller 下发 → 代理收任务 → 引擎执行 →
      指标增量汇聚 → 终局报表渲染（实测 152773 迭代 / 0% 错误）
- [x] **Rust+GTK4 桌面**（`desktop-rs/`）：三页式（设计/运行/结果）；
      设计页双 tab（场景原文/脚本编辑）；运行页 SSE 实时曲线
      （DrawingArea 手绘，无图表依赖）+ 停止 + 运行结束自动刷结果页；
      zip 包在列表中可见可跑
- [x] **C/S 远程引擎**（用户拍板，原 `docs/23` §7，已归档）：serve --token（Bearer
      鉴权，ping 豁免，token 带外分发）；桌面菜单"连接引擎…"（地址+令牌，
      运行时替换客户端）；脚本工作台四端点（compile/versions+restore/
      package——**全在服务端**，C/S 正确分层）
- [x] **安装包**（LoadRunner 式）：`build.cmd package` 出
      hermitix-load-win64.zip（74MB，含 jlink JRE 与 jdk.compiler——目标机免装 JDK 且可编译脚本）；
      一份安装三角色启动脚本（desktop=一体机/agent=执行机/
      controller=控制机）
- [x] **构建换代**：`tools\build\build.cmd all` = vet + Go 工具 +
      Java 引擎 + Rust 代理/桌面（release）；Go 旧版引擎在备份分支

### P2 统一技术风格改造（2026-11-18，全有真机验证）

- [x] JSON 手写实现（json/Json.java 385 行+DriverJson 扫描器+BucketJson/JsonSink 组装）
      → **Jackson 3**（tools.jackson）内核替换，输出逐字节兼容（保序/整数 Long/
      数字无小数点），调用点零改动
- [x] 日志 → **SLF4J2+Logback**（45 处打点迁移，pattern 含 traceId 占位；
      报表输出明确留在 stdout、日志走 stderr）
- [x] 服务端 → **Netty 4.2.21**（serve+controller；业务投虚拟线程；SSE 事件驱动退订；
      停机 syncUninterruptibly——hermitix-mock ADR D6 教训，固定端口重绑测试钉住）
- [x] 数据层 → **MySQL8+MyBatis**（`store/`：Flyway V1+HikariCP+SqlSessionFactory 单例+XML mapper；
      serve 运行完成点最佳努力落库 run_records；未配置 DB 时整体停用不影响引擎）
- [x] JDK25 特性顺路：ShardedTask→record、Limiter→sealed permits、
      新类型（StoreConfig/RunRecord/Sequenced 等）一律 record
- 功能验证证据：`.tmp/p2v-probe/probe-run-p2.log`（serve Netty 实起+引擎 30 迭代
  HTTP 200 全链+报告产出+docker mysql:8.4 真库落库回读）

### 已知边界（诚实记录，勿当 bug 报）

- **SSE 线程模型**：✅ 已由 Netty 化解除（2026-11-18，e37b937）——SSE 改事件驱动写 +
  closeFuture 退订，不再一线程一连接 park 到进程结束；契约测试
  sseStreamOpensAndUnsubscribesOnDisconnect 把它钉住
- **otlp sink**：Java 侧未实现。Go 版刻意选了 protobuf 编码（collector
  兼容性），Java 对齐需要引 protobuf jar + 完整 OTLP 渲染——成本高于
  当前收益，延后（其余六个 sink 已对齐）
- **分布式指标明细**：✅ 已落地（c7c0a76）——秒桶增量转发含三段耗时/
  事务/近似样本，汇聚后分位数真实；收尾补拉后汇聚与引擎本地
  **差值 0**（实测三方一致：本地/汇聚/事务同为 145773）
- **YAML 声明性方言 / 浏览器模式 / CLI 子命令**：Go 版有，Java 主线
  未实现（scenario.type=yaml 会明确报错）

### 桌面跑起来（L4 复审入口）

```bash
tools/build/build.cmd all      # 一次(产物进 bin/)
tools/build/build.cmd desktop  # 一键:起 serve(后台)+GTK 桌面(前台),桌面退出即收 serve
```

- 分布式时手动起 Controller: `java -cp "java\build;java\thirdparty\*" com.bb_docs.hermitix.load.controller.Main --port 8080`
- 桌面里:设计页选场景或 zip 包 → "保存并启动" → 运行页看实时曲线 →
  结果页看终局报告
- 若桌面显示"未连接"而 serve 明明起过:上次强杀残留了 engine.json,
  桌面会按 pid 存活识别陈旧文件——重跑 `desktop` 即可覆盖
