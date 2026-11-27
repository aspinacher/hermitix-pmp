# hermitix-orbit

> **测试与工程效能平台本体**——内核 + 15 业务插件（app/modules 下 17 个目录，rbac/policy 为无 module.json 的内嵌目录；2026-11-25 R1 实测口径，详见 `../docs/01_产品定位/03_能力对账/现状基线与目标假设-v1.md`）+ 前端 + Go 工具链的一体化实现。

## 这是什么

平台以「内核最小化 + 插件承载业务」为边界：内核只保留身份/工作空间/消息/看板/策略引擎等
平台壳能力，业务能力（缺陷、看板、性能、文档、知识库…）全部住在 `app/modules/` 下的 15 个业务插件里，
运行期可启用/禁用/热加载。

## 技术栈

| 组件 | 技术 |
|---|---|
| 后端 | Java 25（Temurin 25.0.5+8）· Maven 多模块 · Netty 单引擎（Jetty 仅回滚位） |
| 数据层 | MySQL 8（生产）/ H2 MODE=MySQL（测试轨）· MyBatis + Flyway + HikariCP |
| 前端 | Vite + React + antd（宿主与插件一个工程） |
| 工具链 | Go（`tools/hermitix-orbit-tool`：deploy / api_smoke / compliance / doc_lint） |

## 快速开始

```bash
# 容器化部署（多阶段构建 + compose + 资源限制，含 Prometheus/Grafana/InfluxDB）
tools\bin\hermitix-orbit-tool.exe deploy
# 接口冒烟（903 项）
tools\bin\hermitix-orbit-tool.exe api_smoke --base http://localhost:8080
# 全量测试
mvnw.cmd test
```

首次部署打开 http://localhost:8080 进入「创建管理员」。

## 目录结构

| 目录 | 内容 |
|---|---|
| `app/backend/` | 内核（认证/工作空间/消息/看板/策略引擎/数据层） |
| `app/modules/` | 17 个目录＝15 业务插件＋rbac/policy 两内嵌（各自 api/pages/permissions/db/migration/sql） |
| `app/frontend/` | 前端工程（构建产物出库，deploy 挂载） |
| `tools/hermitix-orbit-tool/` | Go 工具链（deploy/smoke/compliance/doc_lint/seed_demo） |
| `../docs/` | 工作区根六册树（本项目共享规制在 orbit 02 册；总入口 `../docs/README.md`） |
| `tools/config/local.yaml` | 本机 JDK/Maven 配置（不入库） |

## 数据库口径

- **只重建不迁移**：表结构唯一真源是 Flyway 版本脚本（内核 `db/migration/Vn` + 各插件 `db/migration/Vn`）；
  schema 漂移一律 drop→create→重启自动建表，不写 ALTER；
- 插件表由 `PluginSchemaMigrator` 装载时执行（history 表 `<pluginId>_schema_history`）。

## 测试

```bash
mvnw.cmd test        # 全量 1765 项（含真库探针，env-gated）
```

## 文档

- 设计/决策/规范入口：`../docs/00_索引起读/README.md`；架构规制单一真源：`../docs/02_架构规制/20_工程规制/架构规制-v2.md`
- 项目规则：`CLAUDE.md`
