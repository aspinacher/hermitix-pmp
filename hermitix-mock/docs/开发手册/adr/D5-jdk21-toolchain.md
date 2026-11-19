# D5 · JDK 工具链升级（17 → 21 运行时 + release 21 字节码）

2026-11-15。本条是**分叉后的第一条独立领域 ADR**（工具链领域，非多语言演进域）。

## 1. 背景

用户要求「JDK 更新为最新稳定版，并按新 JDK 特性做适当重构」。本机离线约束（无公网），
可用物料：GraalVM CE 25.0.2（最新 LTS）、MS JDK 21.0.13（LTS）、GraalVM CE 17.0.9（旧）。
m2 内配套版本：ASM 9.10.1（认到 Java 25 v69）、Netty **最高 4.1.115**（无 4.1.12x）、
Groovy 4.0.24（**内置 ASM 上限 v66**，无 Groovy 5 全模块）、jacoco 0.8.12（上限 v66，无新版）。

## 2. 证据（全部实测，2026-11-15）

| 组合 | 实测结果 |
|---|---|
| 源级 25 + 运行时 25 | **extensions 链全灭**：ASM 9.7.1 抛 `Unsupported class file major version 69`；Groovy 隔离测试异常类型变 `GroovyBugError`；jacoco agent 对 JDK 内部 v69 类逐个抛异常刷屏 |
| 源级 **release 21** + 运行时 25 | 上述全消失，但 **GroupInflightEndToEndTest 挂死**：连接 Established、Netty worker 无 IO 事件、客户端与 curl 都超时 |
| 源级 release 21 + 运行时 **21** | **全量测试 0 失败**（BUILD SUCCESS） |
| 源级 release 21 + 运行时 25 的挂死 | 根因定位为 **Netty 4.1.115 与 JDK 25 的 NIO 不兼容**（本地无 4.1.12x 可升）；定向跑该测试类全绿、单跑全量仅 2 个 flaky ⇒ 是**运行时兼容问题**，非本仓逻辑缺陷 |

## 3. 利弊与被排除的选项

**选「运行时 21 + release 21」**：拿到 Java 21 语言特性（record、switch 模式匹配、SequencedCollection）
与 LTS 运行时基线，且离线约束下 Groovy/ASM/jacoco/Netty 全部兼容。

- **排除「源级 25」**：离线无 Groovy 5 全模块与新版 jacoco，extensions 链实测崩溃；
- **排除「运行时 25」**：Netty 4.1.115（本地最高）在 JDK 25 上挂死（实测），离线无新版可升；
- **排除「虚拟线程替换脚本业务池」**：业务池的**有界队列 + 30s 超时 + 组级闸**是有意的过载语义
  （背压、可观测、组隔离），虚拟线程是无界调度模型，换掉等于重写执行层而非重构——维持池模型；
  未来若 IO 密集场景需要，作为**新增可选执行器**单独立项。

## 4. 结论（落地项）

1. pom：`maven.compiler.release=21`（compiler 插件只传 release）；
2. 运行时：JDK 21。**工具链单一来源**：新增 `tools/hutil/internal/jdk`——选「**Netty 支持上限内的
   最高版本**」（上限常量 21），扫描 `~/.jdks` 与 Program Files 下的常见发行版目录；
   `HERMITIX_JAVA_HOME` 可显式指定（用于对照实验）。六处硬编码 graalvm-ce-17 收口至此；
   maven 子进程强制注入该 JAVA_HOME（否则 mvnw 会悄悄用环境里的旧 JDK）；
3. ASM 9.7.1 → 9.10.1（用户扩展 jar 可能是 v69，扫描器不得误报坏 jar）；
4. jacoco 保留 0.8.12，prepare-agent 显式排除 JDK 类插桩（防刷屏拖垮输出管道）；
5. 按 21 语言特性的重构：`MatchResult`/`GroupEndpoint` 转 **record**（紧凑构造器保留归一语义），
   `ConfigLoader`/`CodecFactory`/`TemplateResolver` 的类型分派链改 **switch 模式匹配**；
6. dist 安装包的 jlink 模块集不变（21 下实测通过）。

## 5. 未来升 25 的前置条件

Netty 升到 **4.1.12x+**（官方才适配 JDK 25 的 NIO 变化）后：改 `jdk.MaxSupportedMajor` 为 25、
重新验证全量测试与 e2e 冒烟即可；pom 的 release=21 无需动（25 能跑 21 字节码）。

## 6. 回退位

本机 JDK 21 / 17 都在，release=21 的产物二者都能跑；整链回退只需 `HERMITIX_JAVA_HOME` 指向旧 JDK。

## 7. 2026-11-18 更新：§5 前置条件已满足，升级由 D6 记录

Netty 直接升到 **4.2.21.Final**（超出本条预期的 4.1.12x），JDK 25 运行时 + release 25（v69 字节码），
jacoco 升 0.8.16（原生支持 v69），`jdk.MaxSupportedMajor` 已放开到 25。实测见
`D6-jdk25-unified-refactor.md`；本条 2026-11-15 离线约束下的取舍结论**保留不改**（历史记录）。
