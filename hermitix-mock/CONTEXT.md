# CONTEXT — Hermitix 挡板平台 · 领域术语表

> 本文件是**术语表（glossary）**，只对齐词汇，不展开架构。
> **项目专属规则 / 命令 / 目录约定**见根目录 `CLAUDE.md`（两者互补：这解释"是什么"，
> 那规定"怎么做"，术语本身不重复定义）。
> 深度架构与设计正文的 authority ＝ 工作区根 `../docs/` 六册树（挡板承载：
> `../docs/03_领域设计/30_F3_质量工程/M16_挡板联调/挡板-域册-挡板联调-v1.md`）；
> 本项目原位 `docs/`（原《开发手册》三通道）已归档只读于 `../_doc-archive-2026-11-25/`，**禁引为规格**。
> 本项目为**纯挡板运行时，无管理台**。

## 平台与挡板

- **挡板（stub / mock）**：用一个可控的假实现替代真实被调系统，让调用方联调不必依赖真环境。
  本平台把挡板做成可配置、可调试、可发布的工程化产品。
- **交易（transaction）**：挡板处理的一次业务请求/应答单元。交易逻辑即 Groovy 脚本
  （约定入口文件 `transaction.yaml` + `main.groovy`）。
- **交易组（group / zip 交易组）**：一组交易的交付单元，以 **zip** 打包交付；
  引擎按 mtime + SHA-256 检测变更并自动**热加载**。
  （用词约定：中文统一「热加载」——与运行日志一致；代码 API 名保留英文 `HotReload` 不改。）
- **公共资源（`_common.zip`）**：全部交易组共享的 lib / 源目录（如 `lib/*.jar`），由引擎统一解压供给。
- **脚本静态校验（`ScriptValidator`）**：交易组解压后、加载前只解析不执行地扫描 `*.groovy`
  ——语法 / 死循环 / 危险调用（`System.exit`、`Runtime.halt/exit`）；strict（默认拒绝加载）/ warn / off 三档。
- **监控指标（`/metrics`）**：每进程独立端口暴露 Prometheus 拉取式指标——按接口（组+交易）的
  TPS / 响应时间直方图 / 成功率，另含 JVM 基础指标（内存/线程/GC）。

## 运行形态

- **运行模式（mode）**：`httpServer` / `tcpServer` / `mqServer` / `warServer` / `jobServer` / `proxyServer`，
  **互斥启动**；各自读 `application-<mode>.yaml`，脚本目录 `scripts/<mode>/`。
  入口 `HermitixApplication` **必须显式给 `--mode=`**。
- **配置加载（`ConfigLoader`）**：`打包内 application.yaml → 打包内 application-{profile}.yaml →
  系统属性 -Dhermitix.* → 运行目录同名覆盖文件 → ${VAR:default} 占位符`——**箭头向后优先级递增**，
  运行目录覆盖文件高于打包内配置（运维不必改 jar），占位符在最后解析。

## 九种协议

- **HTTP 挡板**：REST mock；三种 path 写法；`pathParams`。
- **TCP 挡板**：多端口动态模型；六种编解码器（ISO8583 域级机制 / ISO20022 / Delimiter / LengthPrefixed…）；
  四种路由策略。**端口由交易组决定** ⇒ 同进程跑多个 TCP 组会争抢端口。
- **MQ 挡板**：STOMP 1.2；帧格式；reply-to 与发布订阅；**Ant 通配订阅**（`*` 单段 / `**` 跨段 / `?` 单字符）。
- **JOB 挡板**：纯调度器；签名重建；cron 子集；触发/执行**双线程池**（死循环脚本不卡调度）。
- **WAR 挡板**：内嵌 Tomcat 直跑第三方 war；端口分配；热加载。
- **代理挡板**：HTTP 正向代理（`--mode=proxyServer`）；转发到**指定的下游**并**记录请求/响应全过程**。
  三种转发目标来源：**拦截脚本显式指定** > 静态 `upstream` 节（交易级 > 全局 `defaultUpstream`，默认空）；
  显式置空 = 短路自答。两级皆无且脚本未指定 = 纯观测（只记录不转发）。
  **拦截**（转发前，`transaction.yaml` 的 `intercept:` 入口）可指定下游 / 加出站头 / 短路自答；
  **观测**（转发后）可读上游响应、改写客户端响应；脚本抛错不影响转发。
  **事件线程只路由**，拦截/转发/观测/记录/回写全在业务线程（在事件线程 await 上游 Promise 会抛
  `BlockingOperationException`）。
- **Kafka 挡板**（`kafkaServer`）：生产端协议模拟，消息入内存存储。
- **MQTT 挡板**（`mqttServer`）：3.1.1 broker 最小集（连接/发布/订阅）。
- **fileServer**：文件服务（含 SFTP 支持）。

## 词汇使用约定

- 输出中命名领域概念（issue 标题、重构提案、假设、测试名）时，使用本表术语，勿漂移到同义词。
- **目录布局（按实现分桶 `impl/`）**：`仓库根/` 是 Maven 工程（`src/` 基线 + `framework/<宿主>/`
  宿主增量，经 `-P<宿主>` profile 叠加，默认构建零宿主依赖）；`impl/{go,rust,openresty}/` 是三条语言实现（**已迁至 `preview/multi-lang`**）；
  `impl/testdata/` 是语言侧共享夹具（**同在 `preview/multi-lang`**）；**`main` 上只保留 `仓库根`**——本册其余处若提这三条实现，均指 preview 分支。
  `tools/`、`scripts/`、`docs/`（已归档，见篇头）、`wars/` 仍在仓库根。
- **语言实现路线（`impl/{go,rust,openresty}`）**：**Go / Rust** 两条**自有内核**的完整挡板（交易逻辑用 **Lua**，与 Java 基线的
  Groovy 不同；五模式，war 需 JVM 不适用）；**OpenResty** 是**入口治理层**（nginx 反代到 Java 服务化层，
  **不跑交易脚本**，见其 README）。2026-11 起代码在 `impl/<语言>/`（唯一开发位，**位于 `preview/multi-lang` 分支**）。
