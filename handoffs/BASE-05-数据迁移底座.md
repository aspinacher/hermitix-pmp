# BASE-05 数据与迁移底座交接文档

| 项目 | 内容 |
|---|---|
| 任务 ID | BASE-05 |
| 交接日期 | 2026-12-01 |
| 分支 | `rewrite/from-scratch` |
| 起始基线 | `0fce9a3`（`docs: 修正 BASE-03 远端验证边界`） |
| 完成口径 | 本地独立验收已完成（含真实 MySQL 8.4 对账与恢复演练）；GitHub Actions `database` job 配置已随本任务提交，但当前 `origin` 为 Gitee，不会触发该流水线 |

## 1. 任务目标

建立数据与迁移底座：Flyway 正向迁移、H2 快速测试轨、真实 MySQL 对账测试、备份与恢复模板。以最小探针表验证空库初始化、增量升级、数据保留、备份校验和恢复到独立库的完整闭环。本任务不预建业务表，不实现认证或业务切片，不宣称 BASE-02 外部测试环境就绪。

## 2. 完成范围

- 迁移脚本：`hermitix-orbit/hermitix-app/src/main/resources/db/migration/`
  - `V1__create_platform_migration_probe.sql`：探针表 `platform_migration_probe`（`id BIGINT` 主键、`probe_key VARCHAR(64) NOT NULL UNIQUE`、`created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP`）。
  - `V2__add_probe_details.sql`：增量新增 `details VARCHAR(255)`。
- 后端依赖（`hermitix-orbit/hermitix-app/pom.xml`）：`spring-boot-starter-jdbc`、`spring-boot-starter-flyway`、`org.flywaydb:flyway-mysql`（runtime）、`com.mysql:mysql-connector-j`（runtime）、`com.h2database:h2`（test）、`org.testcontainers:testcontainers-mysql`（test）。
- 配置：`application.yml` 数据源从 `HERMITIX_DB_URL`／`HERMITIX_DB_USERNAME`／`HERMITIX_DB_PASSWORD` 注入，缺省为空；Flyway 仅正向迁移（`validate-on-migrate: true`、`out-of-order: false`、`baseline-on-migrate: false`、`clean-disabled: true`）。
- 测试：
  - `H2MigrationTest`：空库执行 V1；V1 数据升级 V2 后保留。
  - `MySqlMigrationTest`（`@Tag("mysql")`）：Testcontainers 一次性 `mysql:8.4` 容器，H2 与 MySQL 列结构对账、唯一约束双端拒绝重复键。
  - `HermitixApplicationTest` 升级为测试内 H2，健康检查断言 `workspaceTemp` 与 `db` 组件均 UP。
- 运维脚本：`scripts/db-backup.sh`（mysqldump 逻辑备份＋SHA-256）、`scripts/db-restore.sh`（恢复到全新目标库）、`scripts/verify-base05.sh`（一键验收）。
- 运维文档：`operations/database-recovery.md`（备份／恢复／回滚边界模板）。
- 文档：README 状态与数据库运行说明、实施计划与解决方案状态回填。
- CI：`.github/workflows/ci.yml` 新增 `database` job（仅 GitHub 远端生效，Gitee 不触发）。
- 依赖锁：`hermitix-orbit/hermitix-app/lockfile.json` 按新增依赖重新生成（v2 格式）；父工程与 `hermitix-core` 锁文件无变化。

## 3. 关键改动与决策

1. **仅正向迁移**：不引入 Flyway undo；回滚以「备份＋恢复到独立库」实现，恢复目标必须与源库不同名且不存在，拒绝覆盖。
2. **探针表代替业务表**：业务表结构未评审前不预建空表；迁移与恢复能力用 `platform_migration_probe` 验证。
3. **测试分组隔离**：默认构建 `surefire.excludedGroups=mysql`，无 Docker 环境的常规构建不失败；`mysql-it` Profile 将排除组置为 `none` 并注入 `TESTCONTAINERS_RYUK_DISABLED=true`。
4. **Ryuk 禁用**：当前网络无法拉取 `testcontainers/ryuk:0.14.0` 辅助镜像，JVM 系统属性方式无效，实测环境变量 `TESTCONTAINERS_RYUK_DISABLED=true` 生效后固化进 `mysql-it` Profile；MySQL 容器由 `try-with-resources` 自行关闭。
5. **Testcontainers 2.0 API**：`org.testcontainers.mysql.MySQLContainer` 在 `2.0.5` 中为非泛型类，声明使用 `MySQLContainer mysql = new MySQLContainer("mysql:8.4")`，不使用 `<?>`。
6. **就绪判定用真实 SQL**：`mysqladmin ping` 在认证未就绪时仍可能成功，曾导致 `Access denied`；验收脚本改为必须成功执行 `mysql --user=root --execute="SELECT 1"`。
7. **列结构断言走标准查询**：H2 内存库在最后连接关闭后销毁（URL 需 `DB_CLOSE_DELAY=-1`），且 JDBC 元数据跨库表现不一致；统一改查 `information_schema.columns`。
8. **恢复安全边界**：`db-restore.sh` 强制目标库≠源库、目标库已存在即拒绝；数据库名仅允许 `^[A-Za-z0-9_]+$`；建库固定 `utf8mb4`／`utf8mb4_0900_ai_ci`。
9. **备份不入库**：备份文件落在 `${HERMITIX_TMP_DIR}/db-backups/`，成功后只输出备份路径，密码仅经环境变量注入。

## 4. 验证方式及结果

### 4.1 一键验收（含真实 MySQL 恢复演练）

```bash
./scripts/verify-base05.sh
```

实测于 2026-12-01 完成，关键输出：

```text
D:/workspace/hermitix-pmp/.tmp/db-backups/20261201T063124Z-1789-hermitix_source.sql: OK
RESTORE: PASS target=hermitix_restored
BASE05_MIGRATION: PASS H2 and MySQL 8.4 tests
BASE05_RECOVERY: PASS checksum=yes existing_target_rejected=yes backup=D:/workspace/hermitix-pmp/.tmp/db-backups/20261201T063124Z-1789-hermitix_source.sql restored_row=1:rollback-row source_v2=yes restored_v1=yes
```

验收链：`-Pmysql-it clean verify` 全量测试 → 一次性容器 `hermitix-base05-recovery-<pid>`（`mysql:8.4`，本机镜像实际 8.4.13）→ V1＋种子行 → 备份＋SHA-256 校验 → 源库升 V2 → 恢复到全新 `hermitix_restored` → 重复恢复被拒 → 断言恢复库保留 `1:rollback-row`、无 `details` 列，源库有 `details` 列。

### 4.2 关键测试矩阵

| 测试 | 范围 | 结果 |
|---|---|---|
| `H2MigrationTest`（2 项） | 空库 V1；V1→V2 数据保留 | 通过 |
| `MySqlMigrationTest`（`mysql` 组） | H2／MySQL 8.4 列对账＋唯一约束双端拒绝 | 通过 |
| `HermitixApplicationTest` | H2 下健康检查 `workspaceTemp`＋`db` 均 UP | 通过 |
| 恢复演练反例 | 重复恢复目标被拒绝 | 通过 |

### 4.3 构建产物指纹

| 产物 | 值 |
|---|---|
| `hermitix-orbit/hermitix-app/target/hermitix-app-0.1.0-SNAPSHOT.jar` 大小 | 27,106,511 字节 |
| SHA-256 | `616cbe7cb8466e29034e40c69a596b9ce5c4ef49313f243b2330c6693b6d5001` |
| 构建命令 | `./scripts/verify-base05.sh`（内部执行 `mvnw -q -Pmysql-it clean verify`） |

### 4.4 脚本与文档门禁

- `bash -n` 三个脚本语法检查全部通过；可执行位已设置。
- `python tools/doclint/delivery_gate.py`：`DELIVERY_GATE: PASS docs=3 FR=19 IR=17 NFR=12 Q=15 tasks=40 milestones=6`。
- 原型门禁：`pages/ 120/120`，死链 0，外网依赖 0，`RESULT: PASS`。
- 环境检查：`HERMITIX_TMP_DIR=D:/workspace/hermitix-pmp/.tmp`，PASS。

### 4.5 锁定版本（以 `hermitix-app/lockfile.json` 为准）

| 组件 | 版本 |
|---|---|
| Flyway（core／mysql） | `12.11.0` |
| mysql-connector-j | `26.10.0` |
| H2 | `2.5.252` |
| Testcontainers（含 mysql 模块） | `2.0.5` |
| MySQL 容器镜像 | `mysql:8.4`（本机实测 8.4.13） |

## 5. 已知限制或风险

1. **不替代 BASE-02**：本机 Docker 一次性容器仅用于真实迁移与恢复验证；外部测试 MySQL、IdP、Kafka、依赖仓和制品仓仍未提供，BASE-02 仍为阻塞。
2. **H2 版本高于 Flyway 已验证版本**：锁定 H2 `2.5.252` 高于 Flyway `12.x` 官方验证上限参考（`2.3.232`），当前测试全通过；升级 Flyway 或 H2 时需复跑对账。
3. **JDK 25 警告**：测试期出现 Mockito 动态代理加载警告（动态 agent 注入提示），不影响测试结果；后续 Mockito 升级时复核。
4. **恢复模板边界**：当前模板不覆盖 binlog、时间点恢复（PITR）、跨机恢复、RPO／RTO 与长期保留策略；生产部署前须单独补充。
5. **PowerShell 脚本未提供**：备份／恢复目前只有 Bash 版本；Windows 原生环境需 Git Bash 或后续补 PowerShell 版本。
6. **CI 不触发**：`database` job 仅写入 GitHub Actions 配置；当前 `origin` 为 Gitee，推送后不会实际执行，不能宣称远端流水线通过。
7. **备份含全量数据**：mysqldump 逻辑备份未做加密与脱敏；备份文件落在 `.tmp`，含真实数据时须按敏感数据处理。

## 6. 未完成事项

1. BASE-02：外部测试环境（IdP、MySQL、Kafka、依赖／制品仓）与负责人仍缺，阻塞 BASE-04。
2. BASE-04：完整证据流水线（真实接口、浏览器端到端、迁移、构建、部署、安全测试）未开始；当前 CI 配置不构成其完成证据。
3. PowerShell 版备份／恢复脚本未提供。
4. 生产级备份策略（加密、脱敏、保留周期、PITR、RPO／RTO）未定义。
5. `C:/hermitix-pmp-forbidden-do-not-use`（历史负向测试遗留）仍保留，未擅自删除。
6. 旧基线产物保持未跟踪且不得混入提交：`tools/requirements/`、`product/design-docs/requirements-traceability.json`、`product/design-docs/requirements-traceability-report.json`。

## 7. 后续接手所需上下文

1. **运行验收入口**：`./scripts/verify-base05.sh` 一键执行全部迁移测试与恢复演练；要求本机 Docker 可用且能拉取 `mysql:8.4` 镜像（当前网络无法访问 Docker Hub 时需镜像已存在本地）。
2. **测试分组**：常规构建自动排除 `@Tag("mysql")`；跑 MySQL 对账必须加 `-Pmysql-it`。
3. **本地起后端**：先 `source scripts/dev-env.sh`，再注入 `HERMITIX_DB_URL`／`HERMITIX_DB_USERNAME`／`HERMITIX_DB_PASSWORD`（密码只进当前 shell）后执行 `./scripts/run-backend.sh`；缺配置时应用启动失败属预期，不做代码兜底。
4. **迁移纪律**：已执行迁移不得修改；新增变更按 `V<n>__<描述>.sql` 递增；破坏性变更须单独审批、备份和回滚方案。
5. **恢复演练**：只允许恢复到全新库；`db-restore.sh` 的拒绝逻辑是验收项，不得为「方便」绕过。
6. **证据口径**：BASE-05 完成＝本机 H2＋真实 MySQL 8.4 对账＋恢复演练实测通过；不代表认证、业务接口、部署、浏览器端到端或安全验收。
