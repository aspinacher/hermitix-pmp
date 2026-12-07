# 研发阶段切片S3-CORE-01批

## 1. 背景

- 研发阶段重构规划 S3：组织与项目（FR-M01 组织项目成员＋原型 m01-05/06/07）。
- FR-M01 反例核心：非成员不见项目；附件令牌失效返回 404；插件停用时宿主仍可用（后两条归后续切片）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.org）

| 元素 | 职责 |
|---|---|
| Organization / Project / MemberAssignment | 组织（code 小写约束）／项目（org 维度＋负责人＋状态）／成员事实（ joinedAt/leftAt 双时刻） |
| Visibility(VISIBLE/HIDDEN) | 条目裁剪语义；HIDDEN 零字段（禁据其反推存在） |
| ProjectView | 空间壳视图：成员→VISIBLE＋项目＋在册成员；非成员/不存在→HIDDEN 同构 |
| OrganizationService | organizations/projects(username,org) 裁剪列表／createProject（创建者即负责人＋首成员）／addMember/removeMember 即时生效／members 在册列表 |
| MemberOperationException(7 Reason) | ORG/PROJECT_NOT_FOUND、ALREADY_MEMBER、MEMBER_NOT_FOUND、LAST_OWNER_CANNOT_LEAVE 等 |

### 2.2 API 层（hermitix-app OrgController，5 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| GET /api/v1/orgs/projects | 成员只见自己项目（org 过滤） | 非成员/不存在 org 均 total=0（不可区分）｜无会话 401 |
| POST /api/v1/orgs/projects | 创建即负责人＋可立即进空间壳 | 组织不存在 409 |
| GET /api/v1/orgs/projects/{code} | 成员 VISIBLE＋members | 非成员/不存在 404 同款「项目不存在」（禁 403） |
| POST .../members | 添加即时可见 | 重复 409｜项目不存在 404 |
| POST .../members/{u}/leave | 移出即时失效 | 最后负责人 409｜成员不存在 404 |

## 3. 正反案例（19 新增，累计 78 全绿）

- core 11：创建者可见/组织过滤/非成员裁剪不可区分/HIDDEN 零字段（与不存在同构）/成员视图全量/添加即时/重复拒/移出拒同款/最后负责人禁退/移出即时失效/组织不存在拒；
- app 8：成员只见自己/非成员列表 0 同款/空间壳 404 同款/创建即进壳/增删即时闭环/重复 409/最后负责人 409/无会话 401。

## 4. 实施期修复（错误即重构，含 S2 缺陷复发根治）

1. **S2 种子时序缺陷第二次复发**：OrganizationService 构造时钟 T1 早于 `repository.seedDemo()` 写入 T2 → 成员 joinedAt>T1 判「未生效」→ 列表空＋重复加入失守（实测 total=0＋201）。S2 曾在 AccessSeed 修过一次（EPOCH），S3 又犯——根因＝修症状未修 pattern。**根治双管**：① 构造顺序先种子后建服务；② 时效型种子一律 EPOCH 自始有效（禁插值当前时刻）。已写入实现注释＋阶段总结；
2. MemberRolePort 双抽象方法非函数式接口 → 匿名类（lambda 编译错误）；
3. 测试写法缺陷三次复发：setUp/login 方法体缺闭合 ×2、andExpect 链缺分号 ×1——均 javac 报错定位后即时修复；
4. docs 门禁：delivery_gate EXPECTED 补登记 `docs/数据资料/文档尺寸待拆清单-v1.md`（AGENTS #22 复盘产物）。

## 5. AGENTS #22 执行（新硬规则当回合落地）

- 扫 docs/＋product/design-docs：4 份超限（解决方案 17,089／实施计划 20,375／design-index 21,164／需求文档 14,823 临界）；
- 建 `docs/数据资料/文档尺寸待拆清单-v1.md`：只登记＋呈报不自动拆（GB/T 三件套受 standards_audit 结构门禁约束，擅拆破门禁——待用户裁示）；
- 本会话产物均在限内（阶段总结 6,850／规划 2,587／事实卡 2,295；代码最大 287 行/800 上限）。

## 6. 挂起与下一步

- Q1 持久化排期（S1/S2/S3 均内存端口）——建议 S4 MGMT-01 前连片落切片 DDL＋可重复初始化（IR-13）；
- FR-M01 剩余面（个人资料/附件令牌 404/登录来源/插件停用宿主可用）按规划归后续切片；
- 下一步第一动作：S4 MGMT-01 需求与设计（FR-M06＋解法 M06＋原型 m06-01..05），复制 auth-slices.ps1 门禁口径扩展。

## 7. 验证证据

- mvnw clean verify PASS：core 60＋app 18（S3 新增 19）；
- scripts/gates/auth-slices.ps1（S1–S3 合一）PASS；verify-all 19 门禁 rc=0；
- 阶段总结 §8；delivery_gate PASS（登记后复跑）。

