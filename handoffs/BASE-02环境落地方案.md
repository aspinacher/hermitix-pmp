# BASE-02 环境落地方案（Q-12 T0 评审输入，稿件）

- 日期：2026-12-05
- 类型：方案交付件（不建环境、不填台账、不定档）
- 定位：Q-12 裁定「T0 定唯一环境清单与负责人」后，本文件＋compose 草案即 DevOps/甲方的执行输入；建后事实回填 `handoffs/环境清单登记台账-v1.md`，项目侧按 BASE-02 §2 口径核销。

## 1. 交付物

| 文件 | 内容 |
|---|---|
| `scripts/deploy/env/docker-compose.template.yml` | MySQL 8.4＋Kafka 3.9（KRaft）双服务 compose 草案：`${VAR:?required}` 全变量化、端口只绑 `127.0.0.1`、健康检查内建、数据卷命名固定 |
| `scripts/deploy/env/.env.template` | 10 个必填变量全空模板（反硬编码：不得预填示例值，T0 评审时按台账填） |
| `scripts/deploy/env/conf/mysql.cnf` | 参数级口径草稿（utf8mb4/ROW binlog/trx 全落盘），NFR 数值标注「以 T0 给定为准，未给定登记未验」 |

## 2. 八项环境组件处置建议（对应 BASE-02 B2-1～B2-8）

| # | 组件 | 本方案建议 | 责任归属 |
|---|---|---|---|
| B2-1 测试 IdP（OIDC） | **不容器化**：由甲方既有 IdP 承担，注册 client_id/redirect 回填台账 | 甲方＋安全 |
| B2-2 MySQL 8 | 测试机容器化（compose mysql 服务），端口绑回环 | DevOps＋架构 |
| B2-3 Kafka | 测试机容器化（compose kafka 服务，KRaft 单节点，SASL/PLAIN 用户由 .env 注入；topic 命名随 T0 定） | DevOps＋架构 |
| B2-4 依赖仓 | **不容器化**：沿用甲方/公司 Nexus 或私服（避免镜像拉取双轨），地址回填台账 | DevOps |
| B2-5 制品库 | 同 B2-4 策略；目录规范随 BASE-04 定 | DevOps |
| B2-6 CI 平台 | **待甲方裁定平台**（现状记「未裁定」）；裁定后四类 job 映射 docs gate/prototype gate/frontend/backend，本地 verify-all 双入口即 CI 蓝本 | 甲方＋DevOps |
| B2-7 通知/外部缺陷端点 | 条件范围，可晚于 T0 主环境；先用 mock 渠道跑契约（禁冒充真实外发） | 甲方 |
| B2-8 三环境 | 开发（本机）→测试（指定测试机）→生产（甲方）；部署方式建议全部容器化（hermitix-app 镜像已具备——deploy-test 入口即测试机部署蓝本） | DevOps＋架构 |

## 3. 验收口径（建后核销，引用非复制）

以 `handoffs/BASE-02-外部依赖申请清单.md` §2 总体验收口径为单一真源：各环境连通、权限最小化、负责人和密钥注入验证通过。本方案补充可执行断言：

1. MySQL：`mysqladmin ping`（容器 healthcheck 已内建）＋schema 初始化脚本可重复执行（IR-13）；
2. Kafka：`kafka-topics.sh --list` 通（healthcheck 已内建）＋topic 命名与台账 §5 一致；
3. IdP：OIDC discovery 文档可达＋test client 走通授权码流（FR-M01 验收点）；
4. 后端连通：`run-backend`（或 deploy-test）指向测试机 MySQL/Kafka 启动，`/actuator/health` UP＋db migration 通过。

## 4. 边界与纪律

1. 本方案**不建环境**（Q-12：环境清单由甲方 T0 定，项目侧不擅自建）；
2. 不填台账任何一行（台账全部「待填」，禁示例值预填）；
3. 测试机 `10.110.120.10` 当前**网络不可达**（2026-12-05 18:20 起，ping 100% 丢包＋ssh 超时，故障呈报见 `handoffs/外部阻塞呈报-测试机网络不可达.md`）——本方案不依赖其在线，机器恢复后也不自动执行，须经 T0 评审；
4. compose 模板经**深度解析**（2026-12-06 补：bundled python pip 装 PyYAML 6.0.4 至 `.tmp/pylibs` 隔离后真解析）：YAML PASS；结构断言——services=[kafka,mysql]、9 个 required 变量全部 `${VAR:?required}` 形态、两服务 ports 均仅绑 127.0.0.1、healthcheck 均内建、volumes=[hermitix-mysql-data, hermitix-kafka-data] 命名固定；`.env` 已被 .gitignore 排除。同法解析 `.github/workflows/ci.yml`：YAML PASS、4 jobs 28 steps（20 个 run）、15 条门禁命令与本地双入口逐项一致、env 含 PYTHONUTF8。**`docker compose config` 的运行时级解析仍待测试机恢复后补（语法层已验证）**。

