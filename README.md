# hermitix-pmp

> hermitix 平台集成工作区（monorepo）——**项目全生命周期实施管理平台**：管理轮（立项/需求/评审/计划/验收/复盘）＋工具轮（用例、执行与性能、挡板、缺陷、发布、值班）双轮一体，压测引擎、挡板服务、测试数据生成、公共工具箱与平台本体统一于本仓库。（定位以 docs/08_功能设计/01_全局方案设计总纲.md §一为唯一真源）

## 这是什么

| 目录 | 定位 | 技术栈 |
|---|---|---|
| `hermitix-orbit/` | **平台本体**：内核（认证/工作空间/消息/看板/策略引擎）+ 24 业务插件 + 前端 + Go 工具链 | Java 25 · Maven 多模块 · Netty/Jetty 双引擎 · MySQL 8 + H2 双轨 · MyBatis + Flyway |
| `hermitix-load/` | **压测引擎**：LoadRunner 风格脚本 + 三段流水线执行模型 + 多 Sink 数据回流 | Java 25（GraalVM）· Netty 4.2 · Rust（代理/桌面） |
| `hermitix-mock/` | **挡板平台**：六协议可配置挡板，交易组 zip 热加载 | Java 25 · 离线可运行 |
| `hermitix-seed/` | **测试数据生成**：Groovy 脚本 DSL，行号关联，CLI/桌面/Web 三端 | Java 25（GraalVM）· Groovy · Rust + GTK4（桌面） |
| `hermitix-kit/` | **公共工具箱**：`hx` CLI（构建/体检/造数/验证式替换），统一五项目辅助工具 | Go · cobra |
| `docs/` | **跨项目文档**：P2 台账、验收报告、集成协议草案、统一技术风格规范 | Markdown |

## 快速开始（平台本体）

```bash
cd hermitix-orbit
# 构建并容器化部署（多阶段构建 + compose + 资源限制，含可观测栈）
tools\bin\hermitix-orbit-tool.exe deploy
# 接口冒烟（903 项）
tools\bin\hermitix-orbit-tool.exe api_smoke --base http://localhost:8080
# 全量测试
mvnw.cmd test
```

首次部署打开 http://localhost:8080 进入「创建管理员」。

## 版本管理口径

- 只进**源码和文档**：构建产物 / 运行数据 / 超大文件（>100MB）一律 `.gitignore` 前置排除；
- 各子目录的 `.gitignore` 继续生效（如 orbit 的 `target/`、`var/`、`tools/bin/`）；
- 数据库**只重建不迁移**：表结构唯一真源是 Flyway 版本脚本，schema 漂移一律重建。

## 同步周期

1. **波次 checkpoint**：每波全量验证绿（测试 + deploy + 冒烟）后 push；
2. **每日兜底**：计划任务每天 22:30 推送未推送提交（禁 force）；
3. **里程碑**：合并后打 tag。

## 文档

- 平台设计文档：`hermitix-orbit/docs/`（00_索引 入口）
- 跨项目文档：`docs/`（P2 台账、集成协议草案、统一技术风格规范）
- 各项目详情：见各目录内 README.md
