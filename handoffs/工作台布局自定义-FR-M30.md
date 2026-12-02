# 工作台布局自定义（FR-M30 / CORE-07）交接文档

> 依据：用户指令「界面布局支持调整的功能缺失，请重新实现该功能：使界面布局可由用户自定义调整，例如通过拖拽调整面板的大小和位置，支持保存与恢复用户的布局偏好，并确保调整后的布局在不同设备和屏幕尺寸下均能正常显示与持久化。」（2026-12-02）
> 本文档为批次交接（七要素结构），对应提交见 §7。

## 1. 任务目标

补齐缺失的**用户级界面布局自定义**能力：在项目空间工作台类聚合页（T4 模板：首页／仪表盘）通过拖拽调整面板位置与大小，保存与恢复个人布局偏好；布局按响应式断点分别记录，在不同设备与屏幕尺寸下正常显示；偏好数据损坏或版本不匹配时回落默认布局，页面不白屏。按设计纪律先登记需求（FR-M30／CORE-07）后实现。

## 2. 完成范围

- **需求登记（三件套 v1.4→v1.5）**：需求文档新增 FR-M30（工作台布局自定义，横切新增、无旧 FP 挂点，FR 29→30）及 §11 裁诀记录（与平台管理员级「菜单布局」FR-M01／CORE-04 分层）；实施计划新增 CORE-07 切片（任务 42→43，阶段 1）与 2026-12-02 执行状态、变更记录；解决方案 §3.5 补布局自定义方案响应；`tools/doclint/delivery_gate.py` 期望值 FR=30／tasks=43。
- **前端实现（hermitix-web，主实现面）**：新增 `src/layout/` 七个模块——
  - `layout.config.ts`：断点表（lg/md/sm/xs，阈值与列数）、行高/间距、存储键、schema 版本、断点解析——几何配置单一真源；
  - `layout.model.ts`：布局模型与纯函数（默认 packing、移动/缩放、碰撞避让、垂直紧凑、持久化数据清洗归一）；
  - `layout.geometry.ts`：像素↔格子换算纯函数（拖拽落点/预览定位）；
  - `layout.storage.ts`：localStorage 读写（版本不符/损坏→null 回落；写入失败→显式 `LayoutStorageError`）；
  - `useWorkspaceLayout.ts`：断点订阅、草稿/已保存双状态、保存/恢复/重置/脏检查；
  - `Workspace.tsx`＋`workspace.css`：栅格渲染、拖动换位（实时预览）、缩放手柄、键盘等价操作（方向键移动／Shift+方向键缩放）、编辑态工具条；
  - `panels.ts`：骨架期面板登记表（应用组成定义，占位说明不附虚构数值）。
  - `App.tsx` 挂接 Workspace（保留原健康检查基线内容与测试不动）。
- **测试（vitest 42 例）**：config/model/storage/geometry 纯函数、hook 状态机、组件交互（默认渲染、编辑态工具条、键盘移动/缩放、pointer 拖拽序列、缩放手柄、持久化优先、损坏回落、非编辑态拒绝操作、保存失败显式报错）。
- **契约与原型同步**：`page-layout-spec.md` 新增 §7 布局自定义契约（七条：栅格断点/编辑态/冲突语义/键盘可达/持久化回落/权限一致/跨设备同步）；`design-style.md` §3 组件规范补 `.layout-demo*` 行；原型 m01-19-dashboard body 布局自定义编辑态演示区块＋app.css 样式；spec_f1 purpose/banner 与 manifest docstring 补 FR-M30 锚点（FR 29→30，anchor_check 双向校验通过）。

## 3. 关键改动与决策

1. **需求分层**：FR-M30 为用户级工作台偏好，与 FR-M01 平台管理员「菜单布局」分立，两份需求文档 §11 与 page-layout-spec §7 均明文「不得互相替代」。
2. **反硬编码合规**：断点阈值/列数/行高/间距集中于 `layout.config.ts` 单一真源（口径由解决方案 §3.5 与 page-layout-spec 锁定，属设计契约固定的呈现层工程参数，非业务字典/种子/用户数据）；` panels.ts` 定位为应用组成定义（与路由表同级），真实业务面板由切片注册替换；存储键为本地命名空间标识，不含端点/端口信息。`anti_hardcode` 门禁 PASS（38 文件 0 命中）。
3. **冲突语义**：目标格被占时按 (y,x) 序在后的面板被推到前一块正下方，随后垂直紧凑；拖拽预览与落库调用同一 `movePanel`，保证 WYSIWYG（无「预览有、落库无」）。
4. **持久化语义**：schema 版本不符或 JSON 损坏→整块回落默认（不猜半份）；单块 placement 小问题（越界/未登记/重复）就地修复（丢弃/钳制/补齐）；保存失败（配额/隐私模式）页面内显式 Alert，`save()` 返回 false，不静默吞掉。
5. **跨设备同步边界**：同账号跨设备同步以后端用户偏好接口就绪为前提（依赖 BASE-02，待 CORE-07 后端部分）；本期交付本地持久化＋断点分布局，FR-M30 验收点中该同步项显式记未验。
6. **无新增依赖**：拖拽/缩放用原生 pointer events＋window 级监听（`setPointerCapture` 能力探测），不引第三方栅格库；antd 6 既有能力承载工具条。
7. **原型演示纪律**：静态演示区不设主操作按钮（守 design-style「主操作 Primary 一页一个」），点击不落库；m01-22 purpose 受 validate ≤120 字约束压措辞（最终 118 字，FR-M30 锚点保留）。
8. **dgate.py 不在门禁链**：`python tools/doclint/dgate.py` 的 D8 判据（裸 m 前缀未登记）在 HEAD 即 FAIL（存量 4 处，已用 HEAD 副本复证），pipeline（verify-all 双入口＋ci.yml）不包含该脚本；本批新内容已按反引号口径书写，未新增违例。该脚本的处置（接线或退役）留待门禁负责人裁定。

## 4. 验证方式及结果

- 前端：`cd hermitix-web && npm run verify`（typecheck→test→build）全绿；vitest **42/42 PASS**（6 文件：layout.model 11、layout.storage 7、layout.geometry 5、useWorkspaceLayout 7、Workspace 8、App 4）。
- 原型六步链：`build.py`（122/122）→`validate.py` PASS→`verify_output.py` PASS（122 物理页/死链 0/外网依赖 0/design-index 127 行）→`anchor_check.py` PASS（登记 **30 条** FR 全部有页面锚点；FP 挂点 72/78）→`design_audit.py` PASS（122 页七项不变量，Primary≤1 复核通过）→`zero_drift.py` **126 文件 NONE**。
- 双入口全量证据流水线：`bash scripts/verify-all.sh` → `.evidence/run-20261202T113512Z` 四 gate 全 PASS；PowerShell `scripts\verify-all.ps1` → `.evidence/run-20261202T113552Z` 四 gate 全 PASS（EXIT=0；末尾乱码为 PS 5.1 重定向显示层假象，退出码为准）。
- docs 门禁：`DELIVERY_GATE: PASS docs=3 FR=30 IR=17 NFR=11 Q=15 tasks=43 milestones=6 xref=0`；反硬编码 PASS；交接编号 PASS。

## 5. 已知限制或风险

- **跨设备同步未交付**：换设备/换浏览器布局不自动同步（本地存储按浏览器profile隔离）；后端用户偏好接口就绪前该能力记未验（依赖 BASE-02）。
- **骨架期面板为占位**：`panels.ts` 五项面板内容均为占位说明，无真实业务数据；业务切片接入时需保持布局引擎与持久化不变。
- **冲突策略为「排序在后者避让」**：拖拽面板撞上已占格时，被拖面板可能落到占用者下方（预览同此，WYSIWYG 保证预期一致）；与「被拖面板恒定胜出」类产品策略不同，产品化前可评审调整。
- **jsdom 无真实布局**：拖拽测试依赖 mock `getBoundingClientRect`，真实浏览器端到端（BASE-04 浏览器流水线）待 BASE-02 与 Q-12。
- **dgate.py 存量 FAIL**（见 §3.8）：不阻断本批，但暴露了「未接线门禁腐烂」风险。

## 6. 未完成事项

- CORE-07 后端部分：用户偏好接口（布局存取与跨设备同步）、权限与审计口径，随 AUTH/CORE 切片与 BASE-02 推进。
- 原型 m01-22-home 未加布局演示区块（layout 演示收敛在 m01-19，避免双份维护；m01-22 purpose 已锚 FR-M30）。
- P0–P3 逐页标注、design-style 面包屑口径内部矛盾、m10-10 动作条撰稿观察项（历史遗留，不属本批）。

## 7. 后续接手所需上下文

- 布局模块单一入口：`hermitix-web/src/layout/layout.config.ts`（改几何/断点只改此文件）；模型运算单测在 `layout.model.test.ts`，改语义必须同步该组用例。
- 持久化 schema：`STORAGE_KEY='hermitix.workspace.layout'`＋`SCHEMA_VERSION=1`；升版会整块作废旧偏好（预期行为，FR-M30 验收点），升版需评估用户影响。
- 需求/计划编号：FR-M30（需求文档 §5 末行）、CORE-07（实施计划 §3.2）；三件套已 v1.5，docs gate 期望 FR=30/tasks=43。
- 证据目录：`.evidence/run-20261202T113512Z`（bash）／`.evidence/run-20261202T113552Z`（PowerShell）。
- 提交：见 git log 顶部「FR-M30 工作台布局自定义」提交（推送后经 `git ls-remote` 核实远程 SHA）。