# 前端健康检查测试锁（第八批）

> 2026-12-02 · 基线起点 `557ce79`（第七批）· 补齐反硬编码门禁的中文文案盲区

## 1. 任务目标

侦察确认：后端 `WorkspaceTempTest` 已健全（4 例：必填/空白/目录内外边界），无缺口；前端 `App.test.tsx` 三个测试只断言失败态**标题**，第六批改过的 **description 文案与 fetch 调用路径均无断言**。而第七批上线的反硬编码门禁正则只认 `port/PORT` 关键字与 URL 字面量——**中文「端口」话术与绝对地址文案恰是其盲区**。本批以测试锁兜底：description 必须 env 驱动无数字、fetch 必须走相对路径。

## 2. 完成范围

单文件 `hermitix-web/src/App.test.tsx`：新增第 4 个测试 `keeps failure guidance env-driven and proxied, without hardcoded ports`，含三条断言：

1. 失败态 description 必须含 `HERMITIX_BACKEND_ORIGIN`（口径锁：代理目标只能 env 注入）；
2. description 文本 `not.toMatch(/\d+/)`（禁任何端口/版本类数字字面量——8080、5173 等回潮即拦）；
3. `fetchMock` 必须被以 `/actuator/health` 相对路径调用（禁绝对地址，锁 dev 代理链路）。

## 3. 关键改动与决策

| 决策点 | 结论 | 理由 |
|---|---|---|
| 测试锁 vs 扩门禁正则 | 测试断言 | 中文数字话术无穷变体（「8080 端口」「在 8080 上」…），正则追不全；描述节点文本一次断言全覆盖，且失败时测试名直接说明锁的是什么 |
| 断言粒度 | 整个 description 节点 `not.toMatch(/\d+/)` | 比枚举禁用词更严：任何数字都不该出现在操作指引里（Java 25 等在别的节点，不受影响） |
| fetch 断言方式 | `toHaveBeenCalledWith('/actuator/health', expect.anything())` | 锁第一参数（相对路径）；第二参数是 headers，用 anything 放过，避免过度耦合 |

## 4. 验证方式及结果

- **正向**：前端 gate `npm run verify` → EXIT=0，`Test Files 1 passed (1)`、`Tests 4 passed (4)`（3 旧＋1 新）。
- **反例一（文案回潮）**：`sed` 把 description 改回「请确认后端已在 8080 端口启动」→ 新测试 FAIL（`Tests 1 failed | 3 passed`）→ `git checkout` 恢复。
- **反例二（绝对地址）**：`sed` 把 fetch 改为 `http://127.0.0.1:8080/actuator/health` → 新测试 FAIL → 恢复后 `Tests 4 passed (4)`。
- **双入口全量证据**：bash `run-20261202T024950Z` 四门禁 PASS；PowerShell `run-20261202T025031Z` 四门禁 PASS，exit 0（末行乱码＝已知捕获假象）。

## 5. 已知限制或风险

- 锁的粒度是「当前两个节点」：未来若 health 指引拆成多个 Alert/新增配置类文案，本测试不自动覆盖新节点——新文案出现时应同步补断言（第七批门禁兜底 URL/端口字面量，本测试兜底中文语境）。
- `not.toMatch(/\d+/)` 禁的是 description 节点全部数字：若将来指引确需含数字（如超时秒数），需改断言并说明理由，禁静默放宽。

## 6. 未完成事项

- 全局未决不变：Q-07/Q-10/Q-13/Q-14 收敛待用户拍板；BASE-02 八项外部依赖待甲方指派。

## 7. 后续接手所需上下文

- 本测试是第六批 App.tsx 文案口径的守护者：改 description 前先想清楚是否要同步改锁；改锁＝改测试并附理由。
- 反例手法可复用：`sed` 注入→`npm test` 看 FAIL→`git checkout -- src/App.tsx` 恢复（本批两例均此法，恢复后必须复跑 4/4 确认）。
- 前端 gate 现为 4 测试；双入口 run ID 见 §4，`.evidence/` git 忽略。