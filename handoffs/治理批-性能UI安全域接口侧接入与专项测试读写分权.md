# 治理批-性能UI安全域接口侧接入与专项测试读写分权

- 日期：2026-12-08（跨零点执行，落档日期以本节为准）
- 类型：治理修正批（未接权限点的域逐域接入——性能/UI/安全 3 专项测试域）
- 上游依据：用户目标「按照方案和原型设计重构当前项目……错误的设计或实现**联网参考优秀实践**直接重构，正反案例都要验证……**出现分歧时可以多个方案都实现，后续由我根据使用情况决策保留哪个**」＋G32 登记的「其余 14 个未接控制器分批接入（每批 2–3 个域）」。

## 1. 任务目标

按「权限点＋角色授权＋端点判定」成套动作接入 **3 个专项测试域**（性能 6／UI 5／安全 6＝17 端点），落实 FR-M02 接口侧读写分权。

## 2. 范围

- 在：权限点目录扩域（performance/uitest/security:read/write 六点）＋qa-lead 授权；3 控制器接线＋17 端点接入判定；正反案例 3 例。
- 不在：其余 11 个未接控制器（留下批）；业务数据挂项目空间 L1 的根因改造；M02 角色持久化；前端接线。
- 边界：本批只接入 3 个专项测试域。

## 3. 关键改动与决策

1. **口径裁决（读/写二分，三域同构）**：
   - performance：GET /scenarios/{code}/runs → `performance:read`；脚本/场景/发起演练/挂监控/出报告 → `performance:write`
   - uitest：GET /{code}/versions、/{code}/runs → `uitest:read`；登记用例/执行/定视觉基线 → `uitest:write`
   - security：GET /{code}/versions、/runs/{runId}/evidences、/{code}/runs → `security:read`；登记用例/执行/挂证据 → `security:write`
   - 角色：qa-lead 持六点（测试工程师执行对应专项测试合理；既有测试用 zhangqm 不误伤）。
2. **三处测试生成缺陷（本批踩坑，逐一定位修复）**：
   - ① UiTest/SecurityTest 控制器**无 `user(header)` 辅助方法**（守卫是内联 currentUser 形态）→ 判定块引用 `user` 编译报「找不到符号」→ 定向补 `private String user(String header)` 辅助（与其他控制器同款）——**守卫改写脚本今后必须检查目标控制器是否已有 user() 辅助**；
   - ② `auth()` 已返回 `Bearer ` 前缀 → 模板再拼 `"Bearer " + auth()` 得双重前缀 401；**修复脚本又误删引号破坏字面量**（`"auth()))`）→ 定向按整行/片段精确修复——**教训：修复脚本必须先读目标行实态，禁止按记忆串写**（横切规则 28 同源）；
   - ③ 反例② URL 写成 `POST /{code}/UC-NEW` 不匹配任何端点 → Spring 404（saveCase 是 POST 集合根，无 `/{code}` 后缀）→ 改 POST 集合根——**生成测试前必须核对目标端点的真实路径模板**；
   - ④ 正例的 GET versions 在无种子码时得 409（对象不存在语义，与 FR 口径一致非空态误用）→ 正例改为**先建用例再查版本**（唯一码 UC-PERM/SEC-PERM，测试序独立）。

## 4. 验证方式及结果

- `mvn clean verify`：BUILD SUCCESS。
- 前端 `npm run verify`：exit 0（typecheck ＋ 126 用例全绿（19 文件）＋ production build；本批无前端改动即无回归）。
- 新增 3 例：PerformanceControllerTest 5 例／UiTestControllerTest 3 例／SecurityTestControllerTest 3 例全绿——正反闭环：有权限放行 200；无权限查看 403／写入 403（统一文案）。
- 既有无回归：Access 5＋DataFactory 4（20 例同跑全过）。
- 仓库 `scripts/verify-all.ps1`：五类 gate rc=0（证据 `.evidence/run-20261210T041959Z/`）；IT 守恒 31 源==31 报告==43 用例。

## 5. 已知限制与风险

- 其余 11 个未接控制器（AccessPolicy/Automation/CaseReview/Delivery/Layout/Notification/OpenApi/OpenIntegration/Performance 已接除外：Portfolio/Scheduler/Stub + OpenApi/OpenIntegration 等）仍全员可读可写——已登记为后续分批项；OpenApi/OpenIntegration 属对外通道，接入前须先取 FR-M29 访问策略口径，禁照抄 ops 模式。
- **根因级缺口**：按需求文档 L0/L1 分层，用例／计划／缺陷等「工具轮」业务数据**应挂项目空间 L1**，但当前记录无 projectCode → 只能走全局视图判定。发布单已用领域守卫强制项目必填，其余域待同样处理——**影响面大**（数据模型改造），需独立批次。
- `report:export` 仍无接入域；M02 角色仍在内存 `AccessSeed`（持久化随 Q1 排期）。
- **行为变化提示**：三域读写此前任何已登录用户均可调用；接入后需对应权限（wangwu 被拒）。属 FR-M02 要求的收紧，非回归。

## 6. 未完成事项

1. 其余 11 个未接控制器分批接入（OpenApi/OpenIntegration 先取 FR-M29 口径）。
2. 根因级：业务数据挂项目空间 L1（projectCode 补齐）——需独立批次与数据迁移方案。
3. **用户决策**：审批可见性（union/member）与工时报告可见性（union/self）各保留哪个（多方案已实现待选）。
4. M02 角色持久化＋存量数据回填。
5. 前端业务页 6/122→按域逐条垂直切片接线。
6. 其余域默认内存模式的跨控制器同源化＋空态 409 误用在其余列表 API 的统一清理。
7. 后端剩余投影缺口：DesignBaseline 增 projectCode、发布单增待放行时刻、Project 增 createdAt、审批中心历史统计、组合总览里程碑进度/健康度。

## 7. 后续接手

1. 首动作：`git status`＋`powershell -NoProfile -ExecutionPolicy Bypass -File scripts\\verify-all.ps1` 实测当前态；再用「未注入 AccessController 的控制器」扫描复现清单（预期 11 个）。
2. 接手叙事从本篇与 `docs/交付成果/阶段总结-运维域接口侧接入批次-v1.md` §133 起读。
3. 下一批切片口径见 `docs/方案文档/研发阶段重构规划-v1.md` 的 G32 行。
4. **测试生成新增判据（本批三条踩坑固化为判据 ⑤⑥⑦）**：⑤ 生成前必须核对目标控制器**是否已有 `user(header)` 辅助方法**（无则先补辅助或用 authController.currentUser 形态）；⑥ **auth()/token() 返回形态先读源码确认**（是否含 Bearer 前缀），模板禁止按记忆拼前缀；⑦ **写端点反例 URL 必须匹配真实路径模板**（集合根 POST 无 /{code} 后缀；带码端点先建对象再查，测试序独立用唯一码）。
5. 已固化做法：Java 字符串必须**双引号**；antd 6 `Descriptions` 无 `loading` 属性；测试 mock 每次返回新 Response；大段脚本用 `tools.write` 直接写文件（禁在 run_code 里拼 Python 源码）；**长提交信息一律 `git commit -F <文件>`**；证据路径必须来自 verify-all 实跑输出；>8 KB 文档追加前先读索引对账（标题/条数/字节）。
