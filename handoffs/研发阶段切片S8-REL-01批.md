# 研发阶段切片S8-REL-01批

## 1. 背景

- 研发阶段重构规划 S8＋：REL-01 发布与验收（FR-M07「发布检查、验收单、客户签收与复盘关联」＋原型 m07-01/02/03）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.release.ReleaseService）

| 元素 | 职责 |
|---|---|
| CheckItem/CheckSheet | 检查项＋allConfirmed()/anyFailed() 判定（未全勾/有失败禁放行的判据） |
| ReleaseOrder | 发布单 DRAFT→RELEASED→REJECTED＋遗留缺陷集合（M11 挂入预留） |
| Acceptance/AcceptanceItem | 验收单 N:M 挂需求；allAccepted()＋签收后只读 |
| confirm() | 逐项确认；非草稿发布单禁改（RELEASE_NOT_DRAFT＝放行后冻结） |
| release() | CHECK_INCOMPLETE＋CHECK_FAILED 双闸门 |
| sign()/reopenItem() | 签收后只读（SIGNED_ITEM_READONLY）＋显式 reopen 解除路径 |
| completeAcceptance() | ACCEPTANCE_INCOMPLETE 闸门＋ACCEPTANCE_COMPLETED 只读 |
| linkRetrospective() | 复盘关联（FR-M07「复盘可关联发布」） |

### 2.2 API 层（hermitix-app ReleaseController，11 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| GET/POST /api/v1/release/orders | 列表＋创建 | 空列表 409｜无会话 401 |
| POST /orders/{code}/sheets | 建检查单（检查项集合） | 单已存在 409 |
| POST /orders/{code}/checks/{item} | 逐项确认 | 非草稿 409「发布单非草稿态」 |
| POST /orders/{code}/release | 全通过放行 | **未全勾 409「检查项未全部确认」/有失败 409「存在不通过检查项」** |
| POST /acceptances | 开验收单（N:M） | 重复 409 |
| POST /acceptances/{code}/signs | 签收 | **已签收只读 409「条目已签收，只读（需重开后重签）」** |
| POST /acceptances/{code}/items/{req}/reopen | 重开（合法解除路径） | 已完成 409 |
| POST /acceptances/{code}/completion | 全过完成 | **未全过 409「验收项未全部签收通过」／已完成只读 409** |
| POST /orders/{code}/retrospectives | 复盘关联 | 发布单不存在 409 |

## 3. 正反案例（13 新增，累计 148 全绿）

- core 8：未全勾禁放行/有失败禁放行/全勾放行＋放行后冻结/未全过禁完成/签收后只读＋reopen/已完成禁再签/复盘关联；
- app 5：未全勾 409/有失败 409/全勾放行 RELEASED/验收全套（未完成 409＋只读 409＋reopen 重签＋完成＋完成只读）/复盘 201/无会话 401。

## 4. 测试隔离纪律预防性应用

- S7 教训（MockMvc 种子跨用例共享）本批**设计期前置**：断言全局计数的放行系列用例一律 freshOrder() 自建发布单＋检查单，零顺序污染；
- 纪律固化为测试基模：凡断言列表 total/对象状态的 API 用例＝自建数据；种子只用于「存在性」断言。

## 5. 验证证据

- mvnw clean verify：core 94＋app 49＝143，S8 新增 13，累计 148；
- verify-all 19 门禁 rc=0；
- 阶段总结 §16。

## 6. 挂起

- Q1 持久化排期不变；下一步切片 S9：管理轮剩余（MGMT-05 待评审提醒/干系人通知）或按 FR 队列推进 QA-01（功能用例登记——FR-M10 被引用禁删/历史版本可回溯）。

