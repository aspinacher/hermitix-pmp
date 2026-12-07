# 研发阶段切片S7-MGMT-04批

## 1. 背景

- 研发阶段重构规划 S7＋：管理轮主链 MGMT-04（FR-M06「设计评审」＋原型 m06-07 评审单／m06-09 意见深链）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.mgmt.ReviewService）

| 元素 | 职责 |
|---|---|
| Review(code,target,kind,owner,status,openedAt,closedAt) | 评审单 |
| Comment(id,review,author,content,at,resolved) | 意见体（与 S5 同构；一族文件视为一份逻辑文档的代码侧落点） |
| TRANSITIONS | OPEN→IN_REVIEW→PASSED/REJECTED 单向链；终态零出边 |
| reject() | **驳回无意见拦截**：无未解决意见→REJECT_REQUIRES_OPEN_COMMENT |
| pass() | **通过前提**：有未解决意见→PASS_REQUIRES_NO_OPEN_COMMENT |
| addComment()/resolveComment() | 意见追加＋resolved 唯一可变位（无删改端口） |

### 2.2 API 层（hermitix-app ReviewController，8 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| GET/POST /api/v1/mgmt/reviews | 列表＋发起 | 空列表 409｜无会话 401 |
| POST /reviews/{code}/transitions | IN_REVIEW 流转 | 直跃 409 同款 |
| POST /reviews/{code}/rejection | 挂意见后可驳回 | **无未解决意见 409「驳回必须挂未解决意见」** |
| POST /reviews/{code}/approval | 意见清空后通过 | **有未解决意见 409「存在未解决意见，禁止通过」** |
| GET/POST /reviews/{code}/comments | 列表＋追加 | 无会话 401 |
| POST /reviews/comments/{id}/resolve | resolved 翻转 | 意见不存在 409 |

## 3. 正反案例（13 新增，累计 135 全绿）

- core 7：发起/流转/非法跃迁/驳回无意见拦截/全解决后禁驳回/有未解决禁通过/意见 append-only；
- app 6：列表/驳回拦截＋挂后可驳/通过拦截＋解决后可过/非法跃迁/意见列表只增/无会话 401。

## 4. 测试隔离教训（本批新增类型）

- 现象：两个 API 用例先后操作同一种子对象（RV-1/RV-2）互相污染——先跑的用例给对象挂了意见，后跑的 total/状态断言对不上；
- 根因：MockMvc 全上下文测试的演示种子**跨用例共享**，凡断言全局计数（total/列表）的用例复用种子即互相污染；
- 修法：断言全局状态的用例改用**本用例自建对象**（RV-3 现场发起），不复用种子；
- 沉淀：这不是实现缺陷而是测试设计缺陷（判据＝失败是否因用例执行顺序而变）。

## 5. 验证证据

- mvnw clean verify：core 87＋app 43＝130，S7 新增 13，累计 135；
- verify-all 19 门禁 rc=0；
- 阶段总结 §15。

## 6. 挂起

- Q1 持久化排期不变；下一步切片 S8 MGMT-05 或按规划推进（MGMT 域剩余面：评审类型/待评审提醒等，或转 REL-01 发布检查）。

