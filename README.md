# hermitix-pmp

> 项目全生命周期实施管理平台：管理轮与工具轮双轮一体。当前已交付 BASE-03 工程骨架与 BASE-05 数据迁移底座，不包含认证、权限或业务切片；旧实现和旧测试结论不属于当前交付基线。

## 当前评审交付物

| 文档 | 用途 |
|---|---|
| `docs/需求文档-v1.md` | 项目目标、范围、角色、功能与非功能需求、验收标准、待确认问题 |
| `docs/解决方案-v1.md` | 总体架构、核心模块、关键流程、主要约束、技术决策与方案取舍 |
| `docs/实施计划-v1.md` | 阶段、最小交付任务、里程碑、相对排期、责任、依赖与风险应对 |

三件文档均为评审稿。实施必须先关闭其中标记为 P0 的待确认事项，不得把旧文档中的历史状态当作新系统事实。

## 旧文档备份

旧六册文档已完整移动至 `backup/docs-legacy-20261130/`，仅作为新文档的提炼输入与历史参考。备份目录不是现行规格来源，不得直接指导新代码实现。

## 工程模块

- `hermitix-orbit/`：Java 25／Spring Boot 4.2 多模块后端；`hermitix-core` 提供临时目录边界，`hermitix-app` 提供应用入口、Flyway 迁移和健康检查。
- `hermitix-web/`：React 19＋antd 6＋TypeScript 单 SPA，含类型检查、Vitest 和生产构建。
- `scripts/dev-env.sh`／`dev-env.ps1`：解析工作区隔离 JDK、Maven，统一 `.tmp`、依赖仓和 npm 缓存，不修改全局配置。
- `scripts/mvnw`／`mvnw.ps1`：从仓库根目录调用固定 Maven 3.10.2 Wrapper。
- `scripts/run-backend.sh`／`run-backend.ps1`：在 JVM 启动前固定临时目录并运行后端 JAR，避免启动器提前读取系统临时目录。
- `scripts/db-backup.sh`／`db-restore.sh`：MySQL 逻辑备份与恢复到全新库模板；`scripts/verify-base05.sh` 执行 H2／MySQL 对账与恢复演练。
- `operations/database-recovery.md`：备份、恢复、回滚边界和未覆盖事项。

## 本地运行

```bash
# Bash：加载隔离工具链；PowerShell 使用 . .\scripts\dev-env.ps1
source scripts/dev-env.sh
./scripts/mvnw clean verify
(cd hermitix-web && npm ci && npm run verify)

# 真实 MySQL 8.4 对账与备份／恢复演练需要本机 Docker
./scripts/verify-base05.sh

# 后端需要显式 MySQL 连接；可用一次性或本机容器提供
export HERMITIX_DB_URL='jdbc:mysql://127.0.0.1:3306/hermitix_pmp?allowPublicKeyRetrieval=true&useSSL=false'
export HERMITIX_DB_USERNAME='hermitix'
export HERMITIX_DB_PASSWORD='<仅注入当前 shell，不写入仓库>'
# http://127.0.0.1:8080/actuator/health
./scripts/run-backend.sh

# 前端开发服务：http://127.0.0.1:5173
(cd hermitix-web && npm run dev)
```

Maven 和 npm 锁文件均已入库。后端 `verify` 会校验 Java／Maven 版本、`HERMITIX_TMP_DIR` 和依赖完整性；缺少显式临时目录时构建或启动会失败，不回落系统临时目录。后端必须通过运行脚本或显式 `-Djava.io.tmpdir=<工作区目录>` 启动，不能直接依赖 JVM 的系统默认临时目录。

## 其他资产

- `product/prototypes/`：页面结构与交互参考，不作为真实业务验收证据。
- `tools/doclint/delivery_gate.py`：当前三件交付物的结构、计数、编号和链接门禁。
- `backup/pre-rewrite-20261130-0544`：旧实现移除前的 Git 备份分支。

## 验证

```bash
python tools/doclint/delivery_gate.py
python product/prototypes/tools/build.py
python product/prototypes/tools/verify_output.py
```

当前工程验证覆盖骨架、健康检查、依赖锁、前端静态交互、H2 快速迁移测试、真实 MySQL 8.4 结构／行为对账，以及一次性容器中的逻辑备份与恢复演练。它不代表认证、权限、业务接口、部署、浏览器端到端或安全验收已通过；完整证据门禁仍属于 BASE-04。
