# hermitix-seed

> **插件化、脚本驱动的测试数据生成工具**——以 Groovy 脚本描述造数逻辑，以「行号」为跨实体关联主键，一套引擎支撑 CLI / 桌面端 / Web 三端。

## 这是什么

- **脚本 DSL**：Groovy 描述造数逻辑，种子派生与可复现（值可复现 + 产物逐字节可复现）；
- **输出端**：定长文件（多段布局 ownWidth/安全截断/分卷）、CSV、Excel、JDBC、图片（二维码）、PDF、Word 模板、报文模板、条码、XML/JSON、输出后处理（checksum+zip）；
- **关联与校验**：行号关联（含取值池）、字段级校验与重掷、字典；
- **工程化**：分片并行、命名模板、批次目录与运行清单、核验/复现（`verify`/`replay`）、样例反推（定长/CSV/TSV/Excel/JSON/DB 表五链路 + 正确率评测）、形态比对（`diff`）；
- **三端**：CLI（14 条顶级命令）/ 桌面端（Rust + GTK4，C/S 连引擎 `serve`）/ Web REST 接口层；
- **插件体系**：插件加载 + 白名单 + 来源哈希 + 插件 SDK + SPI 契约套件 + 脚本沙箱。

## 技术栈

| 组件 | 技术 |
|---|---|
| 引擎 | Java 25（GraalVM 25.0.2，`maven.compiler.release=25`）· Groovy · 单 Maven 模块 |
| 测试 | Java 653 项 + Go 辅助 37 项 |
| 桌面端 | Rust + GTK4（`desktop/`，JavaFX 已移除） |

## 快速开始

```bash
# 构建须切 JDK 25（本机 JAVA_HOME 默认指向 17 时会编译失败，构建口径见 ../docs/02_架构规制/30_卫星工程规范/造数-项目级工程规范-v1.md）
mvnw.cmd test
# CLI 样例
java -jar target/hermitix-seed-*.jar run <脚本.groovy> -w <工作区>
java -jar target/hermitix-seed-*.jar preview <脚本.groovy>
java -jar target/hermitix-seed-*.jar serve   # Web 接口层（桌面端连接）
```

## 目录结构

| 目录 | 内容 |
|---|---|
| `src/` | 引擎与 CLI（分层由包名表达） |
| `desktop/` | 桌面端（Rust + GTK4） |
| `../docs/` | 方案文档（工作区根六册树，本项目为 `造数-` 前缀件；原位 `docs/` 已清空，旧稿归档只读） |
| `examples/` | 样例脚本 |
| `tools/` | 辅助脚本 |

## 文档

- 项目定位与工程规范：`../docs/01_产品定位/00_导读/造数-项目定位与能力清单-v1.md`、`../docs/02_架构规制/30_卫星工程规范/造数-项目级工程规范-v1.md`、`../docs/04_过程协作/20_卫星批次门禁/造数-批次与门禁-v1.md`
- 旧设计稿（归档只读，非规格）：`../_doc-archive-2026-11-25/hermitix-seed-docs/`
- 使用说明：`USAGE.md`
- 项目规则：`CLAUDE.md`
