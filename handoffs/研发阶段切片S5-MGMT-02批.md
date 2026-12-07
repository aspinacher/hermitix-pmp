# 研发阶段切片S5-MGMT-02批

## 1. 背景

- 研发阶段重构规划 S5＋：管理轮主链余片 MGMT-02（FR-M06 下半契约：定稿快照与差异比较／变更影响提示／追溯矩阵；评审意见只增不删见原型 m06-09）。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.mgmt.TraceabilityService）

| 元素 | 职责 |
|---|---|
| SnapshotDiff(from,to,added,removed,modified) | 快照差异只读计算结果（两份 BASELINE items 集差运算＋位序变化） |
| ReviewComment | 评审意见（resolved 唯一可变位；无删改端口＝只增不删由端口缺失保障） |
| TraceRow(requirement,referencedBy,baselineCodes) | 追溯矩阵行（三方自证视图） |
| diff() | 差异计算；快照不存在即 NOT_FOUND（禁空集冒充无差异） |
| impactOf() | 变更影响面＝需求引用者集合（只给事实，禁授权判断） |
| matrix()/consistent() | 全量矩阵＋缺链检测（已基线但零痕迹＝不一致，禁静默补齐） |
| addComment()/resolveComment() | 意见追加＋resolved 标记（唯一可变位） |

### 2.2 API 层（hermitix-app TraceController，6 端点）

| 端点 | 正例 | 反例 |
|---|---|---|
| GET /api/v1/mgmt/trace/matrix | 矩阵＋consistent | 空矩阵 409（规则22⑨：判失效不判通过）｜无会话 401 |
| GET /baselines/{from}/diff/{to} | 自比 added/removed 空 | 快照不存在 404 同款（禁空集冒充无差异） |
| GET /requirements/{code}/impact | 影响面＝引用者 | 无引用返空列表（事实透出） |
| GET/POST /comments | 列表＋提交 | 无会话 401 |
| POST /comments/{id}/resolve | resolved 翻转 | 意见不存在 404 |

## 3. 正反案例（12 新增，累计 109 全绿）

- core 5：差异计算/差异拒不存在/矩阵一致/矩阵缺链不一致/意见 append-only＋resolve；
- app 7：矩阵 consistent/自比差异空/差异 404 同款/影响面/意见提交→resolve 原文不变/resolve 404/无会话 401。

## 4. 实施期修复

1. Repository 端口初版缺 baselines() 列表方法（diff/matrix 需要）——补方法；
2. **setUp 缺闭合第 5 次同根复发**（测试 fixture 纪律连续违规 5 次）→ 纪律再升级：**fixture 一律 JSON 载荷一次性写完整文件（写完立即编译），禁手拼 L.push 数组拼字符串**；
3. trace/matrix 端点按规则22⑨ 加"结果集空即 409"（与四门禁断言同构的 API 层落点）。

## 5. FR-M06 契约闭合度

- S4 MGMT-01：需求维护/基线/设计评审/定稿快照（五反例）；
- S5 MGMT-02：差异比较/变更影响/追溯/评审意见；
- FR-M06 反例列 5/5 机器化＋正例面（差异/影响/追溯/意见）闭环，"定稿快照与差异比较"验收点可指。

## 6. 验证证据

- mvnw clean verify：core 74＋app 31＝105＋应用启动例，S5 新增 12；
- verify-all 19 门禁 rc=0；
- 阶段总结 §12。

## 7. 挂起

- Q1 持久化排期不变；下一步切片 S6 MGMT-03 立项状态机/里程碑/干系人（FR-M06 首句剩余面：立项状态机、里程碑、干系人）。

