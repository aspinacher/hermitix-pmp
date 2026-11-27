# hermitix-pmp

> hermitix 平台集成工作区（monorepo）——**项目全生命周期实施管理平台**：管理轮（立项/需求/评审/计划/验收/复盘）＋工具轮（用例、执行与性能、挡板、缺陷、发布、值班）双轮一体，压测引擎、挡板服务、测试数据生成、公共工具箱与平台本体统一于本仓库。（定位口径 authority＝`docs/01_产品定位/03_能力对账/现状基线与目标假设-v1.md`，本 README 原文为 R1 暂定口径（provisional），文档体系重构已收官、随停止门①一并终审；旧文档已归档只读）

## 这是什么

| 目录 | 定位 | 技术栈 |
|---|---|---|
| `hermitix-orbit/` | **平台本体**：内核（认证/工作空间/消息/看板/策略引擎）+ 15 业务插件（17 目录）+ 前端 + Go 工具链 | Java 25 · Maven 多模块 · Netty 单引擎（Jetty 仅回滚位）· MySQL 8（生产）＋H2（测试轨）· MyBatis + Flyway |
| `hermitix-load/` | **压测引擎**：LoadRunner 风格脚本 + 三段流水线执行模型 + 多 Sink 数据回流 | Java 25（GraalVM）· Netty 4.2 · Rust（代理/桌面） |
| `hermitix-mock/` | **挡板平台**：九种运行模式可配置挡板（http/tcp/mq/war/job/proxy/kafka/mqtt/file），交易组 zip 热加载 | Java 25 · 离线可运行 |
| `hermitix-seed/` | **测试数据生成**：Groovy 脚本 DSL，行号关联，CLI/桌面/Web 三端 | Java 25（GraalVM）· Groovy · Rust + GTK4（桌面） |
| `hermitix-kit/` | **公共工具箱**：`hx` CLI（构建/体检/造数/验证式替换），统一五项目辅助工具 | Go · cobra |
| `docs/` | **方案文档**：单一六册树（`00_索引导读`～`05_运行运维`，四卫星件以能力短名前缀平入各册），总入口 `docs/README.md` | Markdown |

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

- 方案文档（总入口）：`docs/README.md`——单一六册树：`00_索引导读`～`05_运行运维`；平台本体共享规制单一真源在 `docs/02_架构规制/`，四卫星件以能力短名前缀（压测-/挡板-/造数-/工具箱-）平入各册
- 导读与规制入口：`docs/00_索引导读/README.md`；架构规制单一真源：`docs/02_架构规制/20_工程规制/架构规制-v2.md`
- 文档治理规则（防脱节机制）：`docs/00_索引导读/文档治理规则-v1.md`；治理前后对照与批次提交链：`docs/重构过程档案-v2.md`
- 旧文档体系：已归档只读于 `_doc-archive-2026-11-25/`（400 份）与 `_doc-archive-2026-11-27/`（第二批 25 件），不作规格依据
- 各项目详情：见各目录内 README.md
