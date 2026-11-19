# hermitix-load

> **压测引擎**——脚本编写方式对齐 LoadRunner（三段式 Init/Action/End、事务、集合点、参数化、关联、思考时间、检查点），执行模型（三段流水线 + 流控 + 多 Sink 数据回流）为自有设计。

## 这是什么

一个自主可控的分布式/单机压测引擎：

| 设计决策 | 说明 |
|---|---|
| **三段流水线** | 组装池 / 发送池 / 处理池——CPU 段与 IO 段互不挤占，报表独立呈现 `composeMs`/`netMs`/`processMs` |
| **流控与资源解耦** | `open` / `fixed`（令牌桶精确控 TPS）/ `closed`（固定并发用户数）三种模式；「虚拟用户」降级为状态载体 |
| **数据回流多 Sink** | 执行机不感知部署模式，`standalone` 与 `distributed` 共用同一条执行代码路径 |
| **参数化增强** | 本地 `.dat` 之外，支持从测试数据管理引擎（TDM，hermitix-seed）集中取数 |

## 技术栈

| 组件 | 技术 |
|---|---|
| 压测引擎 | Java 25（GraalVM）· Netty 4.2.21 · Jackson 3 · SLF4J2+Logback |
| 存储层 | MySQL 8 + MyBatis + HikariCP + Flyway（`schema hermitix_load`，未配置即停用） |
| 代理服务 | Rust（执行节点管理） |
| 桌面端 | Rust + GTK4（gvsbuild 运行时） |
| 协议插件 | jar 插件（全协议 jar 化；存量 C ABI DLL 桥接过渡） |
| 外部引擎 | Apache JMeter 5.6 引擎包（外部引入，其 JDK 要求以 JMeter 自身为准，例外） |

## 快速开始

```bash
# 引擎构建（java/）
cd java && ..\mvnw.cmd test
# 代理 / 桌面端（Rust）
cargo build --manifest-path agent-rs/Cargo.toml
cargo build --manifest-path desktop-rs/Cargo.toml
```

## 目录结构

| 目录 | 内容 |
|---|---|
| `java/` | 压测引擎（Maven） |
| `agent-rs/` | 代理服务（Rust，执行节点管理） |
| `desktop-rs/` | 桌面端（Rust + GTK4） |
| `docs/` | 设计文档（23_重构方案、12_Java-Rust 实现方案、协议插件方案） |
| `examples/` | 样例场景 |

## 文档

- 重构方案与当前状态：`docs/23-重构方案.md`
- 设计文档索引：`docs/`
- 项目规则：`CLAUDE.md`
