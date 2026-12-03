# 测试域 Maven 模块化重构方案（按测试类型独立 jar，不拆服务）

- 日期：2026-12-03
- 类型：架构实施方案（待评审后实施；不动部署形态、不动 SPA、不动平台既有模块）
- 用户口径（2026-12-03 19:0x 三轮收敛）：① 不拆一堆微服务；② 不改现有架构，聚焦测试类型组织的功能问题；③ 按测试类型将测试相关代码拆为独立 jar，单一职责、明确对外依赖与公共抽象、无循环依赖，保留现有调用方式与行为兼容，为后续微服务拆分预留接口边界、配置隔离、扩展点。

## 1. 目标与边界

**做什么**：hermitix-orbit 多模块扩展，测试相关代码按测试类型独立成 Maven 子模块（各自产 jar）；公共契约上提一层；类型模块间零依赖；为将来「某类型独立成服务」预留契约/配置/装配三个边界。

**不做什么**（边界即防越界）：不拆部署单元（仍单体启动，单 jar 可执行包不变）；不改 hermitix-web 单 SPA；不引入分布式基础设施（注册中心/网关/RPC）；不动认证/组织/项目/审计等平台既有模块；不改现有三骨架类的调用方与行为。

## 2. 现状实测（重构输入）

| 面 | 现状 | 对本方案的含义 |
|---|---|---|
| Maven 模块 | hermitix-core（骨架：WorkspaceTemp 临时目录强制器）＋hermitix-app（HermitixApplication＋WorkspaceTempHealthIndicator），pom `<modules>` 两项 | 测试类型模块全部为**新增**，无存量包结构冲突（重构成本≈0，仅新增 modules 条目） |
| 测试业务代码 | 0（QA-01/QA-02 等切片未启动） | 无存量迁移；随切片增量迁入，方案即未来切片的落位规则 |
| 前端 | 单 SPA，页面按 pages 组织 | 不改；前端路由后续可嵌子类型视图，不在本方案 |
| 构建/CI | 根 pom modules 手工列举；lockfile.json 版本锁；CI deliverables/backend job 跑根目录构建 | 新增模块须同步 modules＋重新生成 lockfile；backend job 无需改（根构建自动覆盖全模块） |
| 反硬编码 | anti_hardcode 机检覆盖 hermitix-orbit 的 java/yml/xml（排除 target） | 新模块的配置前缀规则天然受检，无需扩机检 |
| 分层权威 | layering-persona §2：L1 主流程（M10 用例资产/执行/缺陷/追溯）＋L3 专业纵深（M13 性能、M20 混沌、M21 自动化、M22 前端、M23 安全、M24 精准） | 模块划分直接映射 L3 各类型＋L1 主流程域；纪律「依赖单向/公共不反依赖」落成 Maven 依赖方向 |

## 3. 模块划分（9 个 jar，职责单一）

| Maven 模块 | 职责（单一职责） | 对外暴露 | 禁入项（负面清单） |
|---|---|---|---|
| `hermitix-test-api`（新） | 测试域**公共契约**：用例规格基型接口、执行回执模型、门禁判定 SPI、事件载荷（IR-07）、跨类型只读 DTO。零实现零 bean | 接口/枚举/record/DTO；`@AutoConfiguration` 不做（纯契约） | 不依赖任何类型模块；不引 Spring Data/MyBatis；不放业务实现 |
| `hermitix-test-functional`（新） | 功能测试（G1/FR-M10）：用例登记/步骤/版本/评审/功能执行回执处理 | Service 接口；自持功能执行记录（Q-08）；事件发事件轨 | 不感知其他类型模块；不直写公共执行记录表 |
| `hermitix-test-automation`（新） | 自动化（G2/FR-M21）：脚本规格/框架适配/触发编排（手动/定时/事件）/flaky 隔离与重试策略 | Service 接口；框架适配 SPI 实现舱 | 不引用 functional 的类型细节（仅经 api 引用用例基型） |
| `hermitix-test-frontend`（新） | 前端测试（G3/FR-M22）：UI 用例/浏览器驱动执行/视觉基线管理 | Service 接口；视觉基线存储抽象 | 不引 selenium 具体依赖到 api（具体驱动留在模块内） |
| `hermitix-test-security`（新） | 安全测试（G4/FR-M23）：安全用例/执行/证据附件管理 | Service 接口；证据附件契约 | 不做平台级安全（认证授权归 core） |
| `hermitix-test-performance`（新） | 性能（FR-M13）：目标/脚本/场景编排/监控/历史/报告；**执行器经节点契约下沉** | Service 接口；节点派发契约实现 | 平台不内嵌压测引擎进程（保持单体内聚，引擎在节点） |
| `hermitix-test-chaos`（新） | 混沌（FR-M20/O3）：场景/稳态指标/故障模板/爆炸半径/中止回滚 | Service 接口；故障模板注册 | 同上不内嵌注入引擎 |
| `hermitix-test-precision`（新） | 精准测试（FR-M24，横切）：用例↔代码覆盖双向映射/变更影响推荐/采纳记录 | Service 接口；推荐算法 SPI | **只消费各类型规格的只读投影，不持有执行记录**；不反向依赖类型模块（数据经 api DTO 流入） |
| `hermitix-app`（改，装配层） | 组装：REST 控制器、跨类型编排（计划/追溯矩阵聚合）、MyBatis 扫描、菜单/权限注册 | 对外 HTTP 契约（原样保留） | 不含类型业务实现（搬到各类型模块） |

`hermitix-test-support`（造数 M12/挡板 M16/测试计划 M09）**本轮不建**：属 L2 支撑公共工具而非测试类型，待 M12/M16 切片启动时按「统一契约门槛」评估是否独立——默认并入公共实现层，不预设。

## 4. 依赖关系（三层单向，零循环）

```
                  ┌────────────────────────────┐
                  │        hermitix-core        │ 平台原语（认证/组织/项目/审计/临时目录）
                  └─────────────┬──────────────┘
                                │ 仅此一个向下依赖
                  ┌─────────────▼──────────────┐
                  │      hermitix-test-api     │ 测试域公共契约（零实现）
                  └─────────────┬──────────────┘
        ┌──────────┬───────────┼───────────┬──────────┐
        ▼          ▼           ▼           ▼          ▼
   functional  automation  frontend  security  performance  chaos  precision
   （七个类型模块，两两零依赖，全部只依赖 api＋core）
        └──────────┴───────────┼───────────┴──────────┘
                                ▼
                  ┌────────────────────────────┐
                  │         hermitix-app       │ 装配/编排/REST/MyBatis 扫描
                  └────────────────────────────┘
```

**三条铁律**（写进解法实现纪律＋评审清单）：
1. **单向**：任何模块只允许依赖其上层相邻层（core→api，api 不变，类型→api/core，app→全部），类型模块之间、类型→app 一律禁止；
2. **倒置**：跨类型交互一律经 `hermitix-test-api` 契约＋app 编排落点，禁止「import 兄弟模块的具体类」——这是未来拆微服务时「契约即服务边界」的种子；
3. **公共抽象最小化**（沿用需求约束 8）：api 只放**确有跨类型重复**的抽象（用例基型/回执/门禁 SPI/事件载荷）；每新增一个 api 类型须在 javadoc 注明复用点，否则放回模块私有。

## 5. 接口边界与微服务预留（三件套）

1. **接口边界**：每个类型模块的业务能力以 `XxxTestService` 接口暴露（模块内 `service` 包），REST 控制器统一留在 app 层（`cn.hermitix.pmp.test.<type>.web`）——将来某类型独立成服务时，把该模块＋其控制器包整体搬出，契约不变；
2. **配置隔离**：每个类型模块只读自有前缀 `hermitix.test.<type>.*`（enabled/endpoint/threshold/policy 等），缺必配项启动显式失败（与 WorkspaceTemp 同款纪律，禁兜底默认）；`enabled=false` 时经 `@ConditionalOnProperty` 不注册 bean（单体内可按类型裁剪，也是服务化的「部署开关」预演）；
3. **扩展点**：新增测试类型＝① 复制一个类型模块骨架（含 Service 接口＋自持表 DDL）＋② `hermitix.test.types` 注册表加一条字典项（名称/规格 schema/门禁模板/执行器契约）＋③ app 加装配行；core/app/既有类型模块零改动——「类型注册表外置」使新类型不进代码只进配置。

## 6. 需迁移的代码范围

**存量＝0**（3 骨架类不动：WorkspaceTemp 留 core，HermitixApplication/HealthIndicator 留 app）。未来随切片增量迁入，落位规则：

| 未来切片内容 | 落位模块 | 依据 |
|---|---|---|
| QA-01 G1–G4 用例规格（功能/自动化/前端/安全四类规格） | 四个类型模块的 `spec` 包 | FR-M10/M21/M22/M23 |
| QA-02 各域执行记录（自持建表、版本外键） | 各类型模块的 `execution` 包（MyBatis mapper 按模块分包） | Q-08 |
| M13 性能场景/报告 | performance 模块 | FR-M13 |
| OPS-02 混沌演练 | chaos 模块 | FR-M20 |
| M24 精准映射（横切消费） | precision 模块（只读投影经 api DTO） | FR-M24 |
| 测试计划/缺陷/追溯矩阵聚合 | app 编排层（不进任何类型模块） | FR-M09/M11/M19 |

## 7. 兼容性风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| 根 pom `<modules>` 手工列举，漏加模块→构建静默少产物 | 中 | modules 新增条目＋CI backend job 已覆盖根构建（自动全模块）；补一条机检：modules 列表 vs 目录集合实算比对 |
| lockfile.json 未随模块扩展重新生成 | 中（依赖锁失真，NFR-01 违反） | 每批模块变更后重跑依赖锁命令并提交；verify-all backend 步已有干净环境构建兜底 |
| bean 装配顺序破坏健康检查行为 | 高（现有 HermitixApplicationTest 依赖 health UP） | 类型 bean 全部 `@ConditionalOnProperty(enabled)` 默认按批启用；启动路径唯一入口不变；测试零改回归 |
| MyBatis mapper 扫描路径分裂 | 中（跨模块 mapper 互扫导致包耦合） | app 统一 `@MapperScan` 按模块 `cn.hermitix.pmp.test.*.data` 分包注册；类型模块只含自有 mapper，不扫他模块 |
| 事件轨/回执契约在 api 与 core 双落点漂移 | 中 | 唯一落点＝api；core 只保留平台级事件原语；dgate D1 层不覆盖 java（后续 srclint 补 import 规则机检） |
| 误把类型模块间 import 当成「就近复用」 | 高（循环/兄弟依赖，直接违反铁律） | 见验证方案反例阻断＋Enforcer bannedDependencies 名单（`hermitix-test-*` 之间横向依赖显式 ban） |

## 8. 验证方案（命令级，可复探）

1. **结构零循环**：`mvn -q -pl hermitix-app -am dependency:tree`，断言：七个类型模块互不出现在同一子树；类型模块不依赖 app；无一模块依赖 api 之外的类型实现类（grep import）。
2. **依赖卫生**：`mvn dependency:analyze` 在每模块零 used-undeclared／零 declared-unused；`mvn-enforcer-plugin` `bannedDependencies`（模块间横向依赖）+ `dependencyConvergence`。
3. **行为兼容**：现有 `WorkspaceTempTest`（4 用例）＋`HermitixApplicationTest`（health UP 含 workspaceTemp）**零改通过**；`/actuator/health` 行为不回退；`HERMITIX_PORT` 删除→启动显式失败（反例实测）。
4. **配置隔离反例**：删 `hermitix.test.<type>.enabled` 行→该类型 bean 不注册且启动不报错（预期）；删其必配阈值→启动显式失败（防兜底默认）。
5. **循环依赖反例阻断**：在 functional 内加 `import chaos` 的临时提交→`mvn verify` FAIL（enforcer 实测留证后回退）。
6. **门禁回归**：`bash scripts/verify-all.sh` 四类 gate PASS＋零漂移；anti_hardcode 对新模块 yml/java 沿用现有机检。
7. **门禁新增（Phase 3）**：srclint 增加 Maven 模块依赖规则机检（modules 目录集合 vs pom 列表；类型模块白名单依赖），并入 docs 五步之外的后端步或独立 srclint 规则集。

## 9. 分阶段路线

- **Phase 0（本批）**：方案评审（本文件）＋需求/解法侧口径登记（FR-M10 措辞扩类——**勘误：本行原写 FR-M01（平台壳与认证），与 §6 落位表首行承载 FR-M10（功能测试）明显不符，2026-12-04 改为 FR-M10**、解法 D1 注记「按域拆服务仍禁、按类型建 Maven 模块允许」、实施计划 QA-01/QA-02 切片范围重排为按类型落位）。
- **Phase 1（骨架）**：建 `hermitix-test-api`＋2 个样板类型模块（functional、automation）；根 pom modules 扩展；lockfile 重生成；验证方案 1–6 全跑一遍（样板模块即反例载体）。预计不动 app 现有行为。
- **Phase 2（随切片迁入）**：QA-01 四类规格、QA-02 各域记录按 §6 落位表增量迁入；每批同步 modules/锁/门禁。
- **Phase 3（全量＋机检）**：七类型模块齐；srclint 依赖规则机检上线；解法升 v2.0（结构性变更）；门禁全量 PASS 后宣告完成。

## 10. 与既有裁诀的一致性

- D1「不按 19 域直接拆 19 个服务」：**不违反**——本方案拆的是构建/契约边界（jar），不是部署单元；
- D2「单 SPA，构建边界隔离」：不违反——前端不动；
- 需求约束 8「非必要不引入公共契约」：不违反——api 层有 §4 铁律 3 的复用点举证门槛；
- Q-08「各域执行记录自持」：**本方案是其最自然的代码层落点**（每类型模块一张自持表）；
- IR-07/FR-M15 统一事件轨/调度回执：唯一跨类型公共契约，落 api。
- **门户平级能力模块模型（2026-12-03 用户连续修正，提交 3d6f2d3；layering §2.2 第 0 条）**：**相互印证**——① 门户首屏七测试类型卡（功能/自动化/前端/安全/精准/性能/混沌）与本方案七个类型模块一一对应，「类型即模块」从导航呈现层贯通到构建层；② 监控（m13-06，自 M13 析出）与制品（m14-02/06/07）是页面级/能力级析出，域归 M13/M14 不变，不进测试类型模块划分（监控属性能域内呈现、制品属解法 §3.3「横切与汇合」模块组），与九模块划分无冲突；③ 挡板联调（M16）与运维值班（M17 非混沌页）在门户为平级支撑能力卡，在本方案对应 `hermitix-test-support` 暂缓项与 app 装配/既有运维域——呈现层平级不等于构建层同层，两者以「manifest 域不动」为共同锚点；④ 测试管理（M09/M11）与交付生命周期不占门户首屏的口径，与本方案「测试类型模块不含计划/缺陷」（计划属 support、缺陷属公共能力模块组）同构。

## 11. 未完成事项（待评审确认后实施）

- 本文件为方案态，无代码改动；实施须你确认 Phase 0 口径后按 Phase 1 起步。
- 需求/解法/实施计划的对应修订条目见 §9 Phase 0，未先行改文档（先评审后实施纪律）。
- 型模块内执行器细化契约（节点派发的负载/超时/取消语义）待 EXEC-01 切片启动时补齐，本方案只占位。