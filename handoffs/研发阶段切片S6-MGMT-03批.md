# 研发阶段切片S6-MGMT-03批

## 1. 背景

- 研发阶段重构规划 S6＋：管理轮主链 MGMT-03（FR-M06 首句「立项状态机、里程碑、干系人」＋原型 m06-01/02/03）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.mgmt.CharterService）

| 元素 | 职责 |
|---|---|
| Charter(code,name,owner,status,activatedAt) | 立项单（激活打时刻） |
| Milestone(code,charter,name,amount,dueDate) | 里程碑金额/日期最小集；负金额值对象即拒 |
| Stakeholder(id,charter,name,role,influence,channel,notify,referencedBy) | 干系人；引用集只增不减 |
| TRANSITIONS | DRAFT→ACTIVATED→CLOSED 单向链；ACTIVATED/CLOSED 零出边（非法跃迁单一真源） |
| attachRequirement | 草稿态禁挂（CHARTER_NOT_ACTIVATED）；演示期以 REQ: 里程碑承载事实 |
| addStakeholderReference/removeStakeholder | 引用登记；被引用禁删；未引用移除＝停通知留记录 |

### 2.2 API 层（hermitix-app CharterController，9 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| GET/POST /api/v1/mgmt/charters | 列表＋创建 | 空列表 409（规则22⑨）｜无会话 401 |
| POST /charters/{code}/transitions | DRAFT→ACTIVATED | 直跃 CLOSED 409 同款 |
| POST /charters/{code}/requirements/{req} | 激活后可挂（201） | 草稿挂 409「立项单未激活，禁止挂需求」 |
| GET/POST /charters/{code}/milestones | 列表（过滤 REQ: 前缀）＋创建 | 立项不存在 409｜金额负由值对象拒 |
| GET/POST /charters/{code}/stakeholders | 列表＋添加 | 不存在 409｜无会话 401 |
| POST /stakeholders/{id}/references | 登记引用（201） | 干系人不存在 409 |
| POST /stakeholders/{id}/removal | 未引用移除（204） | **被引用移除 409「干系人已被通知/验收引用，禁止移除」** |

## 3. 正反案例（13 新增，累计 122 全绿）

- core 7：创建/激活打时刻/非法跃迁/草稿禁挂/里程碑最小集＋负金额拒/被引用干系人禁删/未引用移除留记录；
- app 6：列表种子/直跃 409 同款/草稿挂 409＋激活后可挂/里程碑金额透出/干系人引用→移除 409 同款/无会话 401。

## 4. FR-M06 契约闭合

- S4 MGMT-01（需求维护/基线/设计评审/定稿快照）＋S5 MGMT-02（差异/影响/追溯/意见）＋S6 MGMT-03（立项状态机/里程碑/干系人）——**FR-M06 全句「立项状态机、里程碑、干系人、需求维护、基线、设计评审、定稿快照与差异比较」逐项机器化完结**，五反例＋首句验收点全覆盖。

## 5. input_guard 自指误伤（上线当天补验证）

- 现象：verify-all FAIL——守卫把自己写的治理交接/阶段总结（判据清单行）当违规；
- 根因：白名单边界验证得不够——上轮只用探针验三路，没验证「描述该规则的自家文档」；
- 修复：叙述行加 `<!-- input-synthesis-ok -->` 豁免（精准豁免，非放宽判据）；
- 教训固化：**禁入规则上线当天必须用真实文档（而非仅探针）验证误伤边界**。

## 6. 验证证据

- mvnw clean verify：core 80＋app 37＝117，S6 新增 13，累计 122；
- verify-all 19 门禁 rc=0（含 input_guard 豁免修复后复跑）；
- 阶段总结 §14。

## 7. 挂起

- Q1 持久化排期不变；下一步切片 S7 MGMT-04 评审意见闭环/评审单（m06-07/09 深链页）或 REL-01 发布检查（按规划 S5＋ 路线 MGMT-02..09 顺序）。

