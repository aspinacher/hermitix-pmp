# 源码反硬编码审计修复（第六批）

> 2026-12-02 · 基线起点 `4d8002d` · 用户级「反硬编码」纪律首次应用到源码侧

## 1. 任务目标

`hermitix-orbit`／`hermitix-web` 此前从未按用户级反硬编码纪律审计。本批消除已扫出的全部违例：**后端监听端口兜底默认**与**前端 dev 代理目标硬编码**改为必须由外部环境变量注入、缺失显式失败；修正面向用户的端口话术；同步 README 运行说明。不触碰三件套、不执行 Q 收敛决策。

## 2. 完成范围

七个文件（六改一文档）：

| 文件 | 改动 |
|---|---|
| `hermitix-web/vite.config.ts` | 重写为函数式 `defineConfig`，serve/preview 缺 `HERMITIX_BACKEND_ORIGIN` 即 throw |
| `hermitix-web/src/App.tsx` | 健康失败文案去 8080 硬编码，改指 `HERMITIX_BACKEND_ORIGIN` |
| `hermitix-orbit/hermitix-app/src/main/resources/application.yml` | `port: ${HERMITIX_PORT}`（删 `:8080` 兜底） |
| `hermitix-orbit/hermitix-app/src/test/java/cn/hermitix/pmp/HermitixApplicationTest.java` | 测试夹具增 `server.port=0`，与默认配置隔离 |
| `scripts/run-backend.sh` | 缺 `HERMITIX_PORT` 显式失败（`${HERMITIX_PORT:?}`，位于 source dev-env 之前） |
| `scripts/run-backend.ps1` | 缺 `HERMITIX_PORT` throw（BOM 复验保持） |
| `README.md` | 「本地运行」节重写：两个必填 env、反硬编码口径段 |

## 3. 关键改动与决策

**分层修复策略**（违例分三类，处置不同）：

1. **外部接口地址**（前端→后端代理目标）＝业务配置，禁硬编码：`HERMITIX_BACKEND_ORIGIN` 必填，serve/preview 缺失即 `throw`，不猜值；vitest 不经代理无此要求（`process.env.VITEST` 短路，与既有 `HERMITIX_TMP_DIR` fail-fast 同模式）。
2. **后端监听端口**：`${HERMITIX_PORT}` 无代码兜底；缺失时 run-backend 双入口在任何副作用前显式失败，错误信息指向「设变量」而非「用默认值」。
3. **测试端口**：`server.port=0` 由测试夹具注入，不进应用默认配置——`mvnw clean verify` 因此不依赖外部 `HERMITIX_PORT`（CI 四 job 无需新增变量）。

**显式豁免并注释分类**：dev/preview 自有 socket（`127.0.0.1:5173/4173`，可被 `HERMITIX_DEV_HOST/PORT` 覆盖）属工具参数非业务接口，保留本地默认并注释说明；错误信息里的 `http://127.0.0.1:8080` 仅为示例文案，非配置值。前端健康检查本就使用相对路径 `/actuator/health` 走代理，无硬编码，本批仅改文案。

## 4. 验证方式及结果

**正向**：

- `./scripts/mvnw clean verify` → `BUILD SUCCESS`，`Tests run: 1, Failures: 0`（夹具端口生效，无 `HERMITIX_PORT` 亦通过；与 CI 行为一致）。
- 前端 `npm run verify`（**不设** `HERMITIX_BACKEND_ORIGIN`）→ `EXIT=0`：`tsc --noEmit` 过、vitest `3 passed (3)`、`vite build` 1490 modules——serve 抛错分支未被 build/vitest 误触发。
- 冒烟链路（端口 18080，本机 8080 被占，沿用 BASE-03 口径）：`HERMITIX_PORT=18080 ./scripts/run-backend.sh` 起后端 → `/actuator/health` 返回 `{"status":"UP"}`；`HERMITIX_BACKEND_ORIGIN=http://127.0.0.1:18080 npm run dev` → `ready in 148 ms`；`curl http://127.0.0.1:5173/actuator/health` 经代理透出 `{"status":"UP"}`——serve 正例与代理链路同时成立。
- `./scripts/check-env.sh` → `RESULT: PASS`（含 `run-backend.ps1` UTF-8 BOM）。

**负例（fail-fast 实测）**：

- `./scripts/run-backend.sh`（无 `HERMITIX_PORT`）→ exit 1，stderr：`HERMITIX_PORT must be set (backend server port)`。
- `scripts\run-backend.ps1`（无 `HERMITIX_PORT`，PowerShell 工具实测）→ throw 同信息。
- `npm run dev`（无 `HERMITIX_BACKEND_ORIGIN`）→ vite 配置加载失败：`Error: HERMITIX_BACKEND_ORIGIN must point to the backend origin, e.g. http://127.0.0.1:8080`。

**双入口全量证据**：

- bash：`.evidence/run-20261202T020935Z` —— 四门禁 PASS（docs `FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6 xref=0`；prototype 122/122 物理页＋FR 锚点双向＋FP 72 登记＋零漂移 126 文件 NONE；frontend；backend）。
- PowerShell：`.evidence/run-20261202T021212Z` —— 四门禁 PASS，`PS_VERIFY_EXIT=0`（末行乱码为 PS 5.1 stdout UTF-16LE+BOM 已知捕获假象，非失败）。

## 5. 已知限制或风险

- 扫描口径：仅对 `*.java/*.ts/*.tsx/*.yml/*.properties` grep 了 `8080|5173|4173|127.0.0.1|localhost|URL` 模式；非上述后缀未全量扫（本项目 Maven 构建，无 gradle/kts）。
- dev socket 默认值按「工具参数」豁免保留是最宽解释；若后续审计口径收紧为「连工具默认也不许」，需再议并给覆盖文档。
- **冒烟杀进程踩坑**：bash 内对 `(cd ... && npm run dev)` 子 shell 做 `taskkill //T //F` 未杀净 npm 派生的 node 子进程，5173 残留监听；已用 `Get-NetTCPConnection -LocalPort 5173` 反查 PID 清除。后续同类冒烟应直接以监听端口反查 PID 终止，勿信子 shell 的 `$!`。

## 6. 未完成事项

- Q-07／Q-10／Q-13／Q-14 收敛决策（待用户逐项拍板，决策包已备，不在本批）。
- BASE-02 八项外部依赖（MySQL 真库、契约对面、CI 平台、浏览器端到端）仍阻塞中。

## 7. 后续接手所需上下文

- 反硬编码为用户级强制规则，两层豁免口径（工具 socket／测试夹具）已固化在 `vite.config.ts` 注释与 README「反硬编码口径」段，复审时按此判。
- `vite.config.ts` 同时承载既有 `HERMITIX_TMP_DIR` fail-fast 与本批新增 `HERMITIX_BACKEND_ORIGIN`，同一模式勿复制到别处。
- `.evidence/` git 忽略；双入口 run ID 见 §4。旧基线产物（`tools/requirements/`、`product/design-docs/requirements-traceability*.json`）仍不提交。