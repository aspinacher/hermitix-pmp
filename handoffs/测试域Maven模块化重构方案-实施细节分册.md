# 测试域 Maven 模块化重构 · 分册（口径、冲突、验证与下一步）

| 文档版本 | v1.0（2026-12-07 自母文件拆分） | 文档状态 | 评审稿 | 母文件 | handoffs/测试域Maven模块化重构方案.md |

> 本文件为母交接的分册（AGENTS 硬规则 22 按关注点拆分）；真理源归母文件，修订先改分册再同步指针。

## 1. 接口边界与微服务预留（三件套）

1. **接口边界**：每个类型模块的业务能力以 `XxxTestService` 接口暴露（模块内 `service` 包），REST 控制器统一留在 app 层（`cn.hermitix.pmp.test.<type>.web`）——将来某类型独立成服务时，把该模块＋其控制器包整体搬出，契约不变；
2. **配置隔离**：每个类型模块只读自有前缀 `hermitix.test.<type>.*`（enabled/endpoint/threshold/policy 等），缺必配项启动显式失败（与 WorkspaceTemp 同款纪律，禁兜底默认）；`enabled=false` 时经 `@ConditionalOnProperty` 不注册 bean（单体内可按类型裁剪，也是服务化的「部署开关」预演）；
3. **扩展点**：新增测试类型＝① 复制一个类型模块骨架（含 Service 接口＋自持表 DDL）＋② `hermitix.test.types` 注册表加一条字典项（名称/规格 schema/门禁模板/执行器契约）＋③ app 加装配行；core/app/既有类型模块零改动——「类型注册表外置」使新类型不进代码只进配置。

## 2. 需迁移的代码范围

**存量＝0**（3 骨架类不动：WorkspaceTemp 留 core，HermitixApplication/HealthIndicator 留 app）。未来随切片增量迁入，落位规则：

| 未来切片内容 | 落位模块 | 依据 |
|---|---|---|
| QA-01 G1–G4 用例规格（功能/自动化/前端/安全四类规格） | 四个类型模块的 `spec` 包 | FR-M10/M21/M22/M23 |
| QA-02 各域执行记录（自持建表、版本外键） | 各类型模块的 `execution` 包（MyBatis mapper 按模块分包） | Q-08 |
| M13 性能场景/报告 | performance 模块 | FR-M13 |
| OPS-02 混沌演练 | chaos 模块 | FR-M20 |
| M24 精准映射（横切消费） | precision 模块（只读投影经 api DTO） | FR-M24 |
| 测试计划/缺陷/追溯矩阵聚合 | app 编排层（不进任何类型模块） | FR-M09/M11/M19 |

## 3. 兼容性风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| 根 pom `<modules>` 手工列举，漏加模块→构建静默少产物 | 中 | modules 新增条目＋CI backend job 已覆盖根构建（自动全模块）；补一条机检：modules 列表 vs 目录集合实算比对 |
| lockfile.json 未随模块扩展重新生成 | 中（依赖锁失真，NFR-01 违反） | 每批模块变更后重跑依赖锁命令并提交；verify-all backend 步已有干净环境构建兜底 |
| bean 装配顺序破坏健康检查行为 | 高（现有 HermitixApplicationTest 依赖 health UP） | 类型 bean 全部 `@ConditionalOnProperty(enabled)` 默认按批启用；启动路径唯一入口不变；测试零改回归 |
| MyBatis mapper 扫描路径分裂 | 中（跨模块 mapper 互扫导致包耦合） | app 统一 `@MapperScan` 按模块 `cn.hermitix.pmp.test.*.data` 分包注册；类型模块只含自有 mapper，不扫他模块 |
| 事件轨/回执契约在 api 与 core 双落点漂移 | 中 | 唯一落点＝api；core 只保留平台级事件原语；dgate D1 层不覆盖 java（后续 srclint 补 import 规则机检） |
| 误把类型模块间 import 当成「就近复用」 | 高（循环/兄弟依赖，直接违反铁律） | 见验证方案反例阻断＋Enforcer bannedDependencies 名单（`hermitix-test-*` 之间横向依赖显式 ban） |

## 4. 验证方案（命令级，可复探）

1. **结构零循环**：`mvn -q -pl hermitix-app -am dependency:tree`，断言：七个类型模块互不出现在同一子树；类型模块不依赖 app；无一模块依赖 api 之外的类型实现类（grep import）。
2. **依赖卫生**：`mvn dependency:analyze` 在每模块零 used-undeclared／零 declared-unused；`mvn-enforcer-plugin` `bannedDependencies`（模块间横向依赖）+ `dependencyConvergence`。
3. **行为兼容**：现有 `WorkspaceTempTest`（4 用例）＋`HermitixApplicationTest`（health UP 含 workspaceTemp）**零改通过**；`/actuator/health` 行为不回退；`HERMITIX_PORT` 删除→启动显式失败（反例实测）。
4. **配置隔离反例**：删 `hermitix.test.<type>.enabled` 行→该类型 bean 不注册且启动不报错（预期）；删其必配阈值→启动显式失败（防兜底默认）。
5. **循环依赖反例阻断**：在 functional 内加 `import chaos` 的临时提交→`mvn verify` FAIL（enforcer 实测留证后回退）。
6. **门禁回归**：`bash scripts/verify-all.sh` 四类 gate PASS＋零漂移；anti_hardcode 对新模块 yml/java 沿用现有机检。
7. **门禁新增（Phase 3）**：srclint 增加 Maven 模块依赖规则机检（modules 目录集合 vs pom 列表；类型模块白名单依赖），并入 docs 五步之外的后端步或独立 srclint 规则集。
