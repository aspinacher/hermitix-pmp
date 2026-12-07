# 研发阶段切片S2-AUTH-03批

## 1. 背景

- 研发阶段重构规划 S2：权限目录（FR-M02＋解法 M02＋原型 m02-01/02/03）。
- FR-M02 四验收点：目录与我的权限一致；授权变更按批准时效生效；无权限时路由/按钮/接口/导出均拒绝；每次受保护请求执行功能权限与数据范围判定。

## 2. 交付

### 2.1 领域层（hermitix-core, cn.hermitix.pmp.access）

| 元素 | 职责 |
|---|---|
| PermissionPoint | 权限点目录条目（code=module:action 小写约束；module=命名空间） |
| Role / RoleGrant / MemberRole | 角色（作用范围＋启用态）／角色授权（权限点×范围×批准时效×撤销时刻）／成员归属（同时效语义） |
| DataScope | 数据范围四轴 ALL/ORG/PROJECT/SELF（序号序＝宽窄序，并集取最广） |
| EffectivePermission | 自证视图条目（权限点＋来源角色＋生效范围） |
| Decision | 判定结果（allowed/scope/reason；deny 时 scope/reason 全 null——禁推断存在性） |
| AuthorizationService | 目录检索／effectivePermissions 自证（多角色取最广范围）／consistentWithCatalog 一致性／authorize／authorizeOrThrow |

### 2.2 API 层（hermitix-app）

| 端点 | 契约 | 反例 |
|---|---|---|
| GET /api/v1/access/catalog | 目录只读＋keyword 检索 | 无命中返空列表 |
| GET /api/v1/access/my-permissions | 自证视图＋consistentWithCatalog | 无会话 401 |
| POST /api/v1/access/authorize | {permission}→allowed+scope | 无权限/无会话/权限点不存在 三重 403 同款消息（禁探活） |

AuthController 增补 currentUser(header) 公开解析（跨控制器身份复用，与 AccessController 会话约定一致）。

## 3. 正反案例（24 新增，累计 59 全绿）

- core 14：目录全量/分组/四字段检索/无命中空/自证一致/ghost 用户空自证/已授权放行带范围/跨用户隔离/deny 不泄露（missing vs noGrant 全等）/OrThrow 统一（含不存在路径同款）/范围并集/批准时效未到/撤销即时/停用角色/成员撤销/目录外授权点不可见；
- app 5：目录可检索/自证 consistentWithCatalog=true/无会话 401/已授权 allowed+scope=项目/403 三重同款＋scope 不存在。

## 4. 实施期修复（错误即重构）

1. 类名 PermissionCatalog 与构造器 AuthorizationService 不匹配 → 类更名（javac 无效语句根因）；
2. RolePort.all() 与 CatalogPort.all() 同名不同返回型不能同一实现类 → roles()（端口命名撞车缺陷）；
3. Decision.allow/deny 包私有 → public 工厂（跨包调用不可见）；
4. **种子构造时序缺陷（生产同款隐患）**：AuthorizationService 构造时钟 T1 早于 ApplicationReadyEvent 种子写入 T2，MemberRole.effectiveAt=T2>T1 → 演示授权全部判定「未到批准时效」不生效（实测 authorizeGranted 403＋自证空）。修为种子 EPOCH 语义：演示数据自始有效；真实授权由审批流切片按事件写入。教训：**时效型领域对象的种子/初始化数据必须用「自始有效」或构造前时刻，禁用写入时刻**——否则一切迟于服务构造的授权都不生效。

## 5. 挂起与下一步

- Q1 持久化（S1 内存存储＋S2 内存端口）仍排期，建议 S3 CORE-01 连片落切片 DDL；
- 下一步第一动作：S3 CORE-01 组织与项目（FR-M01 组织项目成员＋原型 m01-05/06/07），复制 auth-slice 门禁为 slices 脚本；反例核心＝非成员不见项目（数据范围 SELF/ORG/PROJECT 与成员关系交叉）。

## 6. 验证证据

- mvnw clean verify PASS：core 49＋app 10 测试全绿；
- auth-slice gate PASS；verify-all 19 门禁判定 PASS（execSync rc=0 外部核实）；
- 阶段总结 §7 追加本片记录；docs 八步门禁全 PASS。

