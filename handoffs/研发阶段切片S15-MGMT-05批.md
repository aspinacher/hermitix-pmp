# 研发阶段切片S15-MGMT-05批

## 1. 背景

- 研发阶段重构规划 S15＋：MGMT-05 干系人通知（FR-M01 O6「干系人通知」＋原型 m01-09 通知中心；S6 干系人基础已铺）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.mgmt.NotificationService）

| 元素 | 职责 |
|---|---|
| Notification(id,eventRef,charterCode,recipientId,channel,content,sentAt,read) | 通知记录（append-only） |
| StakeholderPort | 复用 S6 干系人存储（渠道单一定义在干系人目录） |
| send | 静音干系人拒收（RECIPIENT_DISABLED）＋事件引用必填 |
| markRead | 已读回执（唯一可变位，内容不变） |
| notificationsFor | 按干系人筛选 |

### 2.2 API 层（hermitix-app NotificationController，3 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| POST /api/v1/mgmt/notifications | 发送（201 渠道来自干系人） | 静音 409「接收人已静音，禁止发送」 |
| POST /{id}/read | 已读（200） | 不存在 409 |
| GET /notifications?recipient= | 按人筛选 | 无会话 401 |

## 3. 正反案例（7 新增，累计 217 全绿）

- core 5：发送（渠道来自干系人）/静音拒（未落任何记录）/无事件引用拒/已读回执内容不变/按人筛选；
- app 2：全生命周期（发送→静音拒→已读→筛选）/无会话 401。

## 4. 架构口径

- 「静音≠移除」的镜像口径：静音的干系人拒收**新**通知，历史通知保留可查——跨域规则复用（同缺陷驳回纪律、Q 项口径）。

## 5. 验证证据

- mvnw clean verify：core 135＋app 81＝216，S15 新增 7，累计 217；
- verify-all 19 门禁 rc=0；阶段总结研发切片追加册 §29。

## 6. 挂起

- 下一步切片 S16：按规划 S5＋ 队列推进；
- Q1 已收官（jpa 模式可用）。

