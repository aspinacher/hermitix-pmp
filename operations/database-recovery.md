# MySQL 逻辑备份与恢复模板（BASE-05）

| 项目 | 内容 |
|---|---|
| 适用范围 | BASE-05 阶段的最小迁移探针库与后续切片 DDL 的逻辑备份／恢复演练 |
| 迁移工具 | Flyway，脚本位于 `hermitix-orbit/hermitix-app/src/main/resources/db/migration/` |
| 验证入口 | `./scripts/verify-base05.sh` |
| 迁移策略 | Q-05：开发环境允许重建；含数据环境执行非破坏迁移 |

## 1. 数据库连接约定

后端运行与数据库相关配置均从环境变量读取，不写入仓库：

- `HERMITIX_DB_URL`：JDBC URL。
- `HERMITIX_DB_USERNAME`：数据库账号。
- `HERMITIX_DB_PASSWORD`：数据库密码。

缺少必需配置时应用启动失败，禁止回落到代码内默认账号或默认密码。

## 2. 备份

`scripts/db-backup.sh` 只将指定数据库导出为逻辑备份，不做任何删除或覆盖：

```bash
HERMITIX_DB_CONTAINER=<mysql容器名> \
HERMITIX_DB_NAME=<数据库名> \
HERMITIX_DB_USER=<账号> \
HERMITIX_DB_PASSWORD=<密码> \
./scripts/db-backup.sh
```

行为与输出：

1. 数据库名必须匹配 `[A-Za-z0-9_]+`，禁止注入其他 SQL 元素。
2. 备份写入 `HERMITIX_TMP_DIR/db-backups/`，默认在仓库 `.tmp` 下，不入库。
3. 使用 `mysqldump --single-transaction --quick --routines --triggers`。
4. 文件为空时失败。
5. 成功后生成同名 `.sha256` 文件，并输出备份文件路径。
6. 备份内容、校验值和保留期须按各环境批准策略登记；当前脚本不自动清理历史备份。

## 3. 恢复演练

`scripts/db-restore.sh` 只允许恢复到独立目标库，不允许覆盖源库或已存在目标：

```bash
HERMITIX_DB_CONTAINER=<mysql容器名> \
HERMITIX_DB_NAME=<源库名> \
HERMITIX_DB_RESTORE_NAME=<全新目标库名> \
HERMITIX_DB_USER=<账号> \
HERMITIX_DB_PASSWORD=<密码> \
HERMITIX_DB_BACKUP_FILE=<备份文件路径> \
./scripts/db-restore.sh
```

行为与边界：

1. 源库名和目标库名都必须匹配 `[A-Za-z0-9_]+`。
2. 目标库名必须与源库名不同。
3. 目标库不存在时才创建；目标库已存在时立即拒绝。
4. 恢复不删除任何现有数据库。
5. 恢复完成后须人工或脚本核对关键行数、抽样值和结构版本，再决定是否切流。

## 4. 回滚原则

- Flyway 迁移只允许向前推进，不使用自动删除或逆向迁移。
- 需要回退时，使用回退版本前已确认的备份恢复到全新数据库，核验通过后再按运维审批切换。
- 破坏性变更（例如删除表、删除列、重命名）必须先单独审批，并提供对应备份、数据搬迁方案和回滚说明。
- 任何环境不得把“迁移失败后自动清库”当作恢复方案。

## 5. 一键验证

`scripts/verify-base05.sh` 在本机 Docker 环境执行真实验证：

1. 运行全部后端测试，包括 H2 与 MySQL 8.4 对账。
2. 启动一次性 MySQL 容器。
3. 初始化 V1、写入探针数据并备份。
4. 源库升级到 V2。
5. 校验备份 SHA-256。
6. 恢复备份到全新库 `hermitix_restored`。
7. 重复恢复同一目标必须被拒绝。
8. 核对恢复库保留 V1 数据、源库保持 V2。

当前验证覆盖逻辑备份与恢复演练，不覆盖 binlog、时间点恢复、跨机恢复、RPO／RTO 指标和长期保留策略；这些属于 NFR-07／Q-11 批准后的后续工作。
