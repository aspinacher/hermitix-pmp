# BASE-03 新工程骨架交接文档

| 项目 | 内容 |
|---|---|
| 任务 ID | BASE-03 |
| 交接日期 | 2026-12-01 |
| 分支 | `rewrite/from-scratch` |
| 起始基线 | `e29dbae`（`docs: 确认六项前置裁诀并完成 BASE-01`） |
| 完成口径 | 本地独立验收已完成并推送 Gitee；GitHub Actions 配置未在当前 Gitee 远端触发 |

## 1. 任务目标

建立 Java／React 单仓工程骨架，固定依赖与工具版本，提供后端健康检查、前端最小健康交互、统一临时目录和真实构建门禁；验证禁止路径未被使用时仍可构建、启动并提供健康检查。本任务只交付工程底座，不提前实现认证、数据库或业务切片。

## 2. 完成范围

- 后端：`hermitix-orbit/` Maven 多模块工程。
  - `hermitix-core`：统一临时目录配置与边界校验。
  - `hermitix-app`：Spring Boot 应用入口、Actuator 健康检查和 `workspaceTemp` 健康指示器。
- 前端：`hermitix-web/` React 19＋antd 6＋TypeScript 单 SPA，含最小工程基线页、后端健康检查交互及成功／失败测试。
- 工具链：工作区隔离 Temurin JDK `25.0.5.1+2`、Maven `3.10.2`，不修改全局 `JAVA_HOME`。
- 可复现构建：三个 Maven v2 锁文件、前端 `package-lock.json`、Maven Wrapper、Java／Maven 版本强制检查。
- 运行入口：Bash／PowerShell 环境脚本、根目录 Maven 入口和后端运行脚本。
- CI：文档、原型、后端、前端四类检查；不构成 BASE-04 完整证据流水线。
- 文档：README、WORKSPACE、解决方案和实施计划同步当前工程边界。

## 3. 关键改动与决策

1. **模块化单体与单 SPA**：后端采用 Java 25／Spring Boot 4.2，前端采用 React 19／antd 6；未恢复任何旧源码。
2. **依赖完整性**：Maven Lockfile `5.19.1` 在 `validate` 阶段校验父工程及两个子模块锁文件；前端通过 `npm ci` 按锁文件安装。
3. **临时目录约束前移**：Spring Boot 启动器可能早于应用 `main()` 读取临时目录，因此正式入口在 JVM 启动前传入 `-Djava.io.tmpdir=<工作区目录>`，不能只依赖应用内配置。
4. **无系统临时目录兜底**：缺少 `HERMITIX_TMP_DIR` 时构建或启动失败；后端、前端、Maven、npm 和 Node 编译缓存均显式指向工作区 `.tmp`。
5. **Windows 路径处理**：Git Bash 使用 `cygpath -m` 转换路径，避免原生 JVM 将 `/d/...` 误解析。
6. **健康信息最小公开**：Actuator 默认只暴露 `health` 且不公开详情；运行验收时通过命令行临时开启详情。
7. **换行与入口一致性**：`.gitattributes` 固定 Shell／Maven Wrapper 使用 LF，PowerShell／CMD 使用 CRLF。
8. **失败证据保留**：首轮负向测试因 JVM／Node 初始目录配置过晚而失败，未将其包装为通过；修正入口后使用全新禁止路径重新验收。

## 4. 验证方式及结果

### 4.1 后端最终构建

```bash
source scripts/dev-env.sh
./scripts/mvnw clean verify --no-transfer-progress
```

实测于 2026-12-01 07:52（UTC+8）完成：

- 三个模块均输出 `Lockfile successfully validated`。
- `WorkspaceTempTest`：4 项通过，失败 0，错误 0。
- `HermitixApplicationTest`：1 项通过，失败 0，错误 0；覆盖 `/actuator/health` 的总状态与 `workspaceTemp` 状态。
- Maven Reactor 三个模块全部 `SUCCESS`，最终结果 `BUILD SUCCESS`，总耗时 13.072 秒。

### 4.2 前端最终构建

```bash
source scripts/dev-env.sh
(cd hermitix-web && npm ci --no-audit --no-fund && npm run verify)
```

实测结果：

- 按锁文件安装 164 个包。
- TypeScript 类型检查通过。
- Vitest：1 个测试文件、3 项测试全部通过。
- Vite：1490 个模块完成转换，生产构建成功。
- 主 JavaScript 包 599.89 kB，gzip 194.18 kB；单包体积警告见第 5 节。

### 4.3 临时目录负向运行验收

修正进程入口后，使用全新禁止路径 `C:/hermitix-pmp-forbidden-runtime-v2` 验收：

- 后端在 `18080` 端口启动，健康状态为 `UP`。
- `workspaceTemp.temporaryDirectory` 与 `effectiveTemp` 均为 `D:\workspace\hermitix-pmp\.tmp\runtime-v2`。
- 前端生产预览在 `4173` 返回真实 HTML。
- Tomcat、JVM 性能数据、Vite 和 Node 编译缓存均位于 `.tmp/runtime-v2`。
- 测试结束后禁止路径仍不存在，结果为 `TEMP_BOUNDARY: PASS forbidden path was not created`。
- 2026-12-01 交付复核时该禁止路径仍不存在。

本机 `8080` 被未知进程占用，因此运行验收使用 `18080`；未终止该未知进程。

### 4.4 产物指纹

以下为最终构建产物的 SHA-256：

| 产物 | SHA-256 |
|---|---|
| `hermitix-orbit/hermitix-app/target/hermitix-app-0.1.0-SNAPSHOT.jar` | `a8b79ed8e146b0b67c0ffbb60708fdba23271440d7f1628f499beb6852528b58` |
| `hermitix-web/dist/index.html` | `bfdd012054136df5f9fd6e89338e65ef622fc2ef7d97ca4658f4d142768bdb97` |
| `hermitix-web/dist/assets/index-DbWLzzT5.js` | `9d343049b77823968e30405d6852335c65661ddbfdeca5281c37a589f8fb2c0c` |
| `hermitix-web/dist/assets/index-_Zp-Ufn_.css` | `6eac23b3b747e5f3d0a0b74dfb99022591472a80c7ea15aff4804ed904b4c703` |

构建产物及 `.tmp/` 均被 Git 忽略；指纹用于复探，不表示产物已发布或部署。

### 4.5 既有资产与环境门禁

提交前执行以下命令：

```bash
python tools/doclint/delivery_gate.py
python product/prototypes/tools/build.py
python product/prototypes/tools/verify_output.py
bash scripts/check-env.sh
```

最终实测结果：文档 `DELIVERY_GATE: PASS`（3 件文档、19 个 FR、17 条 IR、12 条 NFR、15 个 Q、40 个任务、6 个里程碑）；原型 120／120 物理页通过、死链 0、外网依赖 0；环境检查 `RESULT: PASS`。Shell 语法和 PowerShell Maven 3.10.2／Java 25 入口亦通过。上述结果不替代真实业务验收。

## 5. 已知限制或风险

1. 前端主包超过 Vite 默认 500 kB 提示阈值，当前为 599.89 kB；不阻断骨架构建，后续业务切片应实施按需加载与拆包。
2. JDK 25 测试运行出现 Mockito 自动附加动态代理及 Byte Buddy 动态加载警告；当前测试通过，未来 JDK 升级前需改为显式代理配置。
3. 工作区 JDK、Maven 位于 Git 忽略的 `.tmp/toolchain/`，新机器须重新准备工具链或显式设置 `HERMITIX_JDK_HOME`／`HERMITIX_MAVEN_HOME`。
4. 首轮错误负向测试遗留 `C:/hermitix-pmp-forbidden-do-not-use`，本次未擅自删除；该目录不属于修正后验收路径，也不是运行依赖。
5. 当前 CI 只覆盖文档、原型、后端骨架和前端骨架，尚不具备 BASE-04 要求的浏览器、部署、迁移、反例阻断和产物复探完整证据链。
6. 文档／原型通过、单元测试通过和健康检查通过，不代表认证、数据库、权限、业务接口、端到端或安全验收通过。

## 6. 未完成事项

- BASE-02：测试 IdP、MySQL、Kafka、依赖仓、制品仓及负责人信息仍阻塞。
- BASE-04：完整 CI 证据门禁、真实浏览器、部署与产物复探尚未开始。
- BASE-05：Flyway、MySQL／H2 对账、备份与回滚尚未开始。
- AUTH／CORE／MGMT／QA 等后续业务垂直切片均未交付。
- 当前 `origin` 为 Gitee，提交 `9e570f2` 已推送并由 `git ls-remote` 核实；GitHub Actions 配置未在该远端触发，不能声明远端 GitHub 流水线已通过。

## 7. 后续接手所需上下文

1. 先执行 `git status --short --branch`，确认分支和工作树；不得将旧未跟踪产物 `tools/requirements/`、`product/design-docs/requirements-traceability.json`、`product/design-docs/requirements-traceability-report.json` 混入当前提交。
2. 本地使用 `source scripts/dev-env.sh` 或 `. .\scripts\dev-env.ps1` 加载隔离环境，再通过 `./scripts/mvnw clean verify` 和前端 `npm run verify` 复验。
3. 后端必须通过 `scripts/run-backend.sh`／`run-backend.ps1` 或显式 JVM 参数启动，不得依赖系统默认临时目录。
4. 当前 `docs/` 仍只包含需求、方案、实施计划三件评审稿；旧六册仅在 `backup/docs-legacy-20261130/` 作历史输入。
5. 后续任务必须保持 BASE-03 的边界表述，只有在真实接口、浏览器、迁移、部署和安全证据产生后，才能声明对应能力完成。
6. 每完成一个可独立验证或交付的最小任务，立即新增同类交接文档；未达到可交付状态时只记录阻塞原因，不提前宣告完成。
