# vite preview 代理链路修复（第九批）

> 2026-12-02 · 基线起点 `9f63854`（第八批）· 反硬编码／代理链主线收尾：补上 preview 模式最后一处口径漏洞

## 1. 任务目标

第六批改写 `vite.config.ts` 时，文档与交接口径均承诺「serve/preview 缺 `HERMITIX_BACKEND_ORIGIN` 即 throw」——逐行复核发现 **preview 块没有 proxy**：vite preview 时 `command === 'serve'`（fail-fast 确实覆盖），但 `/actuator` 只挂在 `server.proxy` 上，preview 启动后健康检查请求无人代理，生产构建的本地验证链路实际是断的。本批补齐 preview 代理，使 serve/preview 口径与文档一致。

## 2. 完成范围

单文件 `hermitix-web/vite.config.ts`：preview 块增 `proxy: backendOrigin ? { '/actuator': backendOrigin } : undefined`，与 server 块同口径（一行＋注释）。throw 条件、豁免标记、dev socket 默认值均未动。

## 3. 关键改动与决策

| 决策点 | 结论 | 理由 |
|---|---|---|
| preview 是否该有代理 | 有，且与 server 同注入源 | preview 的用途就是本地验证生产构建；健康检查按钮在 preview 下必须可用，否则「构建通过」掩盖「链路断裂」 |
| 代理目标来源 | 同一 `HERMITIX_BACKEND_ORIGIN` | 不新增第二个环境变量——同一后端地址，duplicated 配置入口违反反硬编码纪律的单一注入原则 |
| preview 端口 env 命名 | 沿用 `HERMITIX_DEV_PORT`（默认 4173） | 本批不扩：dev/preview 共用覆盖变量是 README 既述口径，两者不同时启动无冲突；若将来要拆，随专门批次处理并同步文档 |

## 4. 验证方式及结果

- **冒烟（正例）**：`HERMITIX_PORT=18080 run-backend.sh` 起后端 → `HERMITIX_BACKEND_ORIGIN=http://127.0.0.1:18080 npm run preview` → `curl http://127.0.0.1:4173/actuator/health` 透出 `{"groups":["liveness","readiness"],"status":"UP"}`——preview 代理链路端到端成立。
- **负例**：`npm run preview`（无 `HERMITIX_BACKEND_ORIGIN`）→ `Error: HERMITIX_BACKEND_ORIGIN must point to the backend origin...`，exit 1——fail-fast 对 preview 分支同样生效。
- **前端 gate**：`npm run verify` EXIT=0，`Tests 4 passed (4)`、build 198ms（proxy 增配不影响 vitest/build）。
- **双入口全量证据**：bash `run-20261202T025729Z` 四门禁 PASS；PowerShell `run-20261202T025826Z` 四门禁 PASS，exit 0（末行乱码＝已知捕获假象）。

## 5. 已知限制或风险

- 冒烟杀进程踩坑复现一次：bash 内 kill npm 子 shell 后 4173 仍有 node 残留监听，仍须 `Get-NetTCPConnection -LocalPort` 反查清除（已清，端口确认 RELEASED）。此坑第八批已记录，本批再次印证——后续所有 npm 起服冒烟一律端口反查收尾。
- preview 默认端口 4173 与 `HERMITIX_DEV_PORT` 共用：同时跑 dev 与 preview 且设置了该变量会撞端口（strictPort 会显式失败而非换端口，行为可预期）。

## 6. 未完成事项

- 全局未决不变：Q-07/Q-10/Q-13/Q-14 收敛待用户拍板；BASE-02 八项外部依赖待甲方指派。

## 7. 后续接手所需上下文

- 本批收口了 serve/preview 代理链路口径：preview 与 server 共享同一 `HERMITIX_BACKEND_ORIGIN` 注入，改其一必同步其二。
- 反硬编码／代理链主线（第六～九批）至此完整：配置注入（六）、门禁化（七）、中文文案锁（八）、preview 链路（九）；后续新链路（如生产 nginx/网关同源配置）属部署域，随 BASE-02/Q-12 平台裁定再议。
- 双入口 run ID 见 §4；`.evidence/` git 忽略。