---
name: hermitix-seed-project
description: hermitix-seed 造数工具的定位、已确认的关键架构决策、当前阶段与 2026-11-09 品牌/结构重构
metadata:
  type: project
---

**项目**：hermitix-seed —— 插件化、脚本驱动的测试数据生成工具（单模块 Maven，groupId `com.bb_docs`，
Java 25）。造数脚本用 **Groovy** 编写；输出定长文件、数据库、CSV、Excel、PDF、图片等。
远程仓库：`https://gitee.com/aspinacher/hermitix-seed.git`（`main` 分支）。

**已确认的关键决策（用户拍板，勿随意推翻）**：
- 交互形态：CLI + 桌面 GUI(JavaFX) + Web **三端并存，共享同一内核**。
- 脚本形态：**Groovy 脚本编程实现**（不做完整声明式 DSL，只做声明 + 逃生舱）。
- 数据关联：复杂业务规则，**以「当前是第几条数据」的行号为关联主键**（行号驱动、可分片、
  可复现）。
- 架构：**插件化**，五类 SPI（Generator/Sink/SampleParser/NamingFunction/Validator）。
- Web 后端：**不使用 Spring Boot**，用 JDK 内置 `HttpServer`。

**当前阶段（截至 2026-11-09）**：M0~M6 大部分完成，单模块、372 项测试全通过、
12 条 CLI 命令。未做：GUI/Web 前端表现层渲染、性能基线中的关联/分片场景。

**2026-11-09 品牌与结构重构（已提交并推送）**：
1. 品牌由旧名统一为 **hermitix-seed**：Java 包根补一层 `com.bb_docs.hermitix.*`、
   类名 `AethixScript`→`HermitScript`、错误码 `AETHIX-*`→`HERMITIX-SEED-*`、
   用户可见命名（`aethix.yaml`→`hermitix-seed.yaml`、`.aethix/`→`.hermitix-seed/`、
   `META-INF/aethix/`→`META-INF/hermitix/`、CLI 命令名、环境变量约定 `AETHIX_*`）。
2. 合并过细分的子包：`kernel.{gen,seed,naming}`→`kernel`；
   `plugin.builtin.{gen,sink,dialect}`→`plugin.builtin`。
   **`spi` / `spi.model` 故意保持拆分**——那是第三方插件作者的 API 表面。

**Why**：用户要求「重命名不能有残留」「目录结构太复杂要重构」。

**How to apply**：
- 做机械重命名/搬包后，**必须同步检查硬编码类名字符串的资源文件**（如
  `src/main/resources/META-INF/hermitix/builtin.json` 的 entrypoints）——这是纯文本替换
  覆盖不到、且漏改会让内置插件**全部注册失败**的典型陷阱（本次踩到过一次）。
- 涉及本项目时先看 `docs/` 与 `CLAUDE.md` 作为权威；不要擅自改上述已确认决策。
