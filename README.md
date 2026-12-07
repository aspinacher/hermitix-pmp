# hermitix-pmp

> 项目全生命周期实施管理平台：管理轮与工具轮双轮一体。当前仅建立 BASE-03 前后端工程骨架，不包含认证、数据库或业务切片；旧实现和旧测试结论不属于当前交付基线。

## 当前评审交付物

| 文档 | 用途 |
|---|---|
| `docs/需求文档/需求文档-v1.md` | 项目目标、范围、角色、功能与非功能需求、验收标准、待确认问题 |
| `docs/方案文档/解决方案-v1.md` | 总体架构、核心模块、关键流程、主要约束、技术决策与方案取舍 |
| `docs/方案文档/实施计划-v1.md` | 阶段、最小交付任务、里程碑、相对排期、责任、依赖与风险应对 |

三件文档均为评审稿；Q 表已全部关闭或取消（2026-12-03），剩余事项为按节点承接事实输入（Q-11 数值 W16 前给定、Q-12 环境 T0 定清单、Q-15 资源评审后转日历），实施准入以各任务 DoR 与任务表依赖为准，不得把旧文档中的历史状态当作新系统事实。外部输入催办载体见 `handoffs/外部输入催办清单-v1.md`（环境规格与验收口径引用 `handoffs/BASE-02-外部依赖申请清单.md`，不复制）。

## 旧文档备份

旧六册文档已完整移动至 `backup/docs-legacy-20261130/`，仅作为新文档的提炼输入与历史参考。备份目录不是现行规格来源，不得直接指导新代码实现。

## 工程模块

- `hermitix-orbit/`：Java 25／Spring Boot 4.2 多模块后端；`hermitix-core` 提供临时目录边界，`hermitix-app` 提供应用入口和健康检查。
- `hermitix-web/`：React 19＋antd 6＋TypeScript 单 SPA，含类型检查、Vitest 和生产构建。
- `scripts/dev-env.sh`／`dev-env.ps1`：解析工作区隔离 JDK、Maven，统一 `.tmp`、依赖仓和 npm 缓存，不修改全局配置。
- `scripts/mvnw`／`mvnw.ps1`：从仓库根目录调用固定 Maven 3.10.2 Wrapper。
- `scripts/run-backend.sh`／`run-backend.ps1`：在 JVM 启动前固定临时目录并运行后端 JAR，避免启动器提前读取系统临时目录。
- `scripts/check-env.sh`／`check-env.ps1`：工程基线双入口检查（基线文件、Java 25、Node.js ≥ 22、`scripts/` 下交付 .ps1 的 UTF-8 BOM 校验——PS 5.1 对无 BOM 脚本按 ANSI 代码页解码会错位，见下）。

## 本地运行

```bash
# Bash：加载隔离工具链；PowerShell 使用 . .\scripts\dev-env.ps1
source scripts/dev-env.sh
./scripts/mvnw clean verify
(cd hermitix-web && npm ci && npm run verify)

# 后端：监听端口由 HERMITIX_PORT 注入，无代码兜底默认；运行脚本缺此变量显式失败
HERMITIX_PORT=8080 ./scripts/run-backend.sh
# 端点：http://127.0.0.1:${HERMITIX_PORT}/actuator/health

# 前端开发服务：dev/preview 自有 socket 默认 127.0.0.1:5173，可用 HERMITIX_DEV_HOST/HERMITIX_DEV_PORT 覆盖；
# 代理目标由 HERMITIX_BACKEND_ORIGIN 注入（如 http://127.0.0.1:8080），缺失即显式失败；vitest 不经代理无此要求
HERMITIX_BACKEND_ORIGIN=http://127.0.0.1:8080 npm run dev

# 原型静态预览：默认 127.0.0.1:4173，可用 HERMITIX_PROTO_PORT 覆盖；仅绑 localhost
bash scripts/serve-prototype.sh
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\serve-prototype.ps1
```

Maven 和 npm 锁文件均已入库。后端 `verify` 会校验 Java／Maven 版本、`HERMITIX_TMP_DIR` 和依赖完整性；缺少显式临时目录时构建或启动会失败，不回落系统临时目录。后端必须通过运行脚本或显式 `-Djava.io.tmpdir=<工作区目录>` 启动，不能直接依赖 JVM 的系统默认临时目录。

反硬编码口径：后端监听端口（`HERMITIX_PORT`）与前端 dev/preview 代理目标（`HERMITIX_BACKEND_ORIGIN`）均无代码兜底默认——缺失时启动脚本显式失败，不猜值；测试端口由测试夹具隔离（`server.port=0`），不进入应用默认配置。dev socket 主机／端口属工具自有参数，可覆盖且仅绑 localhost（原型预览 `HERMITIX_PROTO_PORT` 同此口径：工具自有参数、可覆盖、仅绑 localhost；解释器按「真能跑」选拔，WindowsApps 存根 python 只在场不能跑会显式失败并提示改用 .ps1 入口）。

## 其他资产

- `product/prototypes/`：页面结构与交互参考，不作为真实业务验收证据。
- `handoffs/`：批次交接、决策包与申请清单归档；外部输入对账见 `外部输入催办清单-v1.md`，对外催办消息按 `外部输入催办消息模板-v1.md` 套用；环境项最小规格与验收口径以 `BASE-02-外部依赖申请清单.md` 为单一真源，环境事实（端点/账号/命名/注入方式）登记处＝`环境清单登记台账-v1.md`；跨篇检索用 `handoffs/README.md` 索引（由 `tools/doclint/handoff_index.py` 生成）。
- `tools/doclint/delivery_gate.py`：当前三件交付物的结构、计数、编号、交叉引用和链接门禁。
- `backup/pre-rewrite-20261130-0544`：旧实现移除前的 Git 备份分支。

## 验证

```bash
python tools/doclint/delivery_gate.py
python tools/srclint/anti_hardcode.py
python tools/doclint/handoff_numbering.py
python tools/doclint/handoff_index.py --check
python tools/doclint/dgate.py
python tools/doclint/standards_audit.py
python tools/doclint/requirement_quality.py
python tools/doclint/yaml_audit.py
python tools/doclint/changelog_audit.py
python product/prototypes/tools/build.py
python product/prototypes/tools/validate.py
python product/prototypes/tools/verify_output.py
python product/prototypes/tools/anchor_check.py
python product/prototypes/tools/design_audit.py
python product/prototypes/tools/page_quality.py
python product/prototypes/tools/semantic_audit.py
python product/prototypes/tools/zero_drift.py
```

BASE-04 可复探证据流水线（不依赖外部实例部分）一键顺序执行四类本地门禁（docs＝三件交付物结构门禁＋源码反硬编码＋交接编号校验＋交接索引新鲜度校验＋D1 引用存在性（docs＋handoffs＋product 三层）／原型六步（生成→EXTRA 规格＋§4.1 pri 规则机检→产后验收→FR 锚点→设计契约机检→零漂移指纹）／前端类型测试构建／后端测试构建），每 gate 输出与退出码落盘 `.evidence/run-<UTC>/` 并生成 summary.md/summary.json，任一 gate 失败即阻断。bash 与 PowerShell 双入口命令逐条对齐、证据契约一致（零漂移指纹与摘要由 `product/prototypes/tools/zero_drift.py`、`scripts/evidence_summary.py` 单一实现）：

```bash
bash scripts/verify-all.sh
```

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\verify-all.ps1
```

当前工程验证只覆盖骨架、健康检查、依赖锁、前端静态交互与本地四门禁＋原型零漂移，不代表认证、数据库、部署、浏览器端到端或安全验收已通过；MySQL 真库数据验收、契约对面、CI 平台与浏览器流水线属 BASE-02/Q-12 依赖范围，完整证据门禁仍属于 BASE-04。

## 10 分钟项目总览

新接手/甲方评审先读 `handoffs/项目一页纸总览.md`（是什么/状态盘/三条命令/文档地图/阻塞项/质量声明），本 README 与各权威件是其延伸。
## 文档集结构（GB/T 8567-2006，2026-12-05 分类分存；目录名按 AGENTS.md 横切硬规则 #10 一律中文四字）

- `docs/文档索引/`：文档集符合性矩阵（16 件标准文档的落位与状态真源）
- `docs/需求文档/`：软件需求规格说明（GB/T 9385-2008 编制口径）
- `docs/方案文档/`：解决方案（结构设计说明）、实施计划（软件开发计划）、测试计划、配置管理计划、质量保证计划、详细设计说明、数据库设计说明
- `docs/交付成果/`：用户手册（功能章随切片交付补充）
- `product/design-docs/`：原型设计文档（界面设计说明层，职责矩阵见该目录 README）
- `handoffs/`：批次交接链（治理件）

文档验证命令（docs gate 八步，双入口同构）：
```bash
python tools/doclint/delivery_gate.py
python tools/srclint/anti_hardcode.py
python tools/doclint/handoff_numbering.py
python tools/doclint/handoff_index.py --check
python tools/doclint/dgate.py
python tools/doclint/standards_audit.py
python tools/doclint/requirement_quality.py
```

## 原型部署 dev01 共用容器（AGENTS 横切硬规则 #15）

```bash
./scripts/deploy-prototype.sh        # bash 入口
powershell -NoProfile -File scripts\deploy-prototype.ps1   # PowerShell 入口
# 流程：连通性前置 → 本地 build.py 重建 → tar.gz 打包 → scp → 解到 /data/proto-hub/hermitix-pmp/ →
#       共用容器 proto-hub 就绪（80 端口，不存在才创建，禁单会话独立容器）→ 在线验证
# 观览入口（#15 验收标准）：http://10.110.120.10/hermitix-pmp/ （HTTP 200＋内容正确）
# 三方向选型板：http://10.110.120.10/hermitix-pmp/directions.html
# 纪律：禁 Compress-Archive（反斜杠假成功）；解压后必须在线验证；机器不可达 fail-fast

# 共用容器健康自检（#15 验收的最小复跑，CI/交接前跑一次）
./scripts/hub-check.sh
# 增强：除容器/路径/页数外，抽检八轮修复的关键内容锚点
# （stats DOM／在线率量纲／环境筛选池／检查项配对）——机器恢复后一条命令验收全批
```

## 服务端部署测试（AGENTS 横切硬规则 #11：一律用指定测试机 root@10.110.120.10）

```bash
# bash 入口（git-bash）
./scripts/deploy-test.sh
# PowerShell 入口
powershell -NoProfile -File scripts/deploy-test.ps1
# 可选环境变量：HERMITIX_TEST_HOST / HERMITIX_TEST_DIR / HERMITIX_DEPLOY_PORT
# 断言：/actuator/health 必须 200 且 status=UP，否则 exit 1 并落 .evidence/deploy-<UTC>/（反例阻断）
# 前置：本地已构建 hermitix-orbit（jar 在 hermitix-app/target/）；测试机需 SSH 免信＋Docker＋registry 可达
# 注意：容器必须注入 HERMITIX_TMP_DIR（IR-15 fail-closed，脚本已自动处理）
```
