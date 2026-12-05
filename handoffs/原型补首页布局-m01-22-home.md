# 交接文档 · 原型补首页布局（m01-22-home）

## 1. 任务目标

用户反馈「原型设计 没有首页的布局」。按「明确问题直修」纪律（无需复现、直接定位修复），在原型门户中补建**登录落地首页**：登录成功后有一个按当前角色定制的个人工作入口一屏，与既有 m01-19 仪表盘明确分工，全部入口经 fail-closed 权限过滤。

## 2. 完成范围

- `product/prototypes/tools/manifest.py`：M01 域 19→20 页，新增 `P("m01-22-home", "首页", "/w/home", D01, 22, kind="custom", fp="—（聚合）")`；行数自检断言 126→127；docstring 去重口径改为「随 manifest 实算」表述。
- `product/prototypes/tools/spec_f1.py`：新增 m01-22-home EXTRA 规格（purpose＋banner＋links，锚 FR-M02/M04/M09/M17/M28＋persona §3/§4）；docstring M01 计数 19→20、F1 合计 25→26 物理页；m01-01-login 与 m01-02-sso-callback 的 links 联动指向首页（登录落地链路闭合）。
- `product/prototypes/tools/bodies/m01-22-home.html`（新建）：首页 custom body——persona §3 六人群主链入口定制表（平台管理员／项目经理／测试工程师／开发工程师／运维值班／客户验收方，定制依据引 §4 分层原则＋专业纵深人群经域导航进入）＋跨域个人待办聚合表（5 行＋抽屉 `home-todo`）＋fail-closed 反例演示＋FR-M09 计划口径 banner＋Ctrl+K 检索提示。
- `product/prototypes/tools/build.py`：docstring 与「校验通过」打印的硬编码 121/123 改为 manifest 实算。
- `product/prototypes/tools/verify_output.py`：三处硬编码期望（121 文件／121 索引条／126 design-index 行）全部改为由 manifest 推导（`len(PHYS)`／`len(MANIFEST_PAGES)`），消除「清单变更须手改门禁」漂移面；docstring 同步。
- 文档同步：`product/design-docs/page-layout-spec.md`（状态行、文件数 121→122、门禁期望表述）、`management-portal-design.md`（§8 现有管理向页面 122 页口径＋新增条目、§10 裁定记录第 5 条）、`docs/02_方案文档/实施计划-v1.md` 2026-12-02 复核记录续记。
- 全量重建产物：122 个物理页＋index.html＋pages-index.js（122 条）＋design-index.md（127 行，头部口径自动实算）。

## 3. 关键改动与决策

- **定位决策**：首页≠仪表盘。m01-19-dashboard 是度量/汇总向聚合壳件（待办/项目/告警入口卡＋计划口径汇总），与「个人工作入口」职责不同；persona §4 分层纪律要求入口与度量分离承载。故新建 m01-22-home（fp=—（聚合），不新建 FR），metadata 与目的文案均明示分工。
- **路由归属**：/w/home 与 m01-19（/w/dashboard）、m01-09（/w/notifications）同属 /w 个人面，落 M01 域壳件，侧面导航 F1 组自动出现；登录（m01-01）与 SSO 回调（m01-02）links 联动指向首页，落地链路闭合。
- **人群定制锚点**：主表用顶栏角色切换器六角色（演示注记级，app.js 不改行为）；persona §3 专业纵深人群（测试开发/性能/前端/安全/横切变更响应）以 dim 行经域导航接入，不进主表避免平铺。
- **fail-closed 反例**：沿用 m01-20-portfolio 反例演示惯用法（empty 块明示「计入即失败」），锚 FR-M02「无权限时路由、按钮、接口和导出均拒绝」。
- **计数口径治理**：门户/design-index 早已实算，本次把 build/verify 两处仅存硬编码也改实算——manifest 成为唯一计数真源，后续增删页不再需要手改任何脚本期望值。

## 4. 验证方式及结果（命令＋真实输出）

```
$ cd product/prototypes && python tools/build.py && python tools/verify_output.py
manifest 行数 127（物理页 122＋共页挂注 5）；EXTRA 覆盖 123
校验通过：122/122 物理页 EXTRA 全覆盖、links 可解析、试渲染无异常。
已生成：pages/*.html ×122、index.html、assets/pages-index.js、design-docs/design-index.md
产后验收 PASS：pages/ 122 个物理页与 manifest 一致；死链 0；外网依赖 0；壳要件齐备；
pages-index.js 122 条；design-index.md 127 行。

$ python tools/zero_drift.py
零漂移指纹：126 文件，NONE（一致）        rc=0

$ python tools/doclint/delivery_gate.py
DELIVERY_GATE: PASS docs=3 FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6
```

补充核实：新页 drawer 钩子 5 处全部指向本页唯一 id `home-todo`（build 的 check_overlay_hooks 通过）；门户行 `m01-22-home / 首页 / /w/home` 在列、统计「122 个物理页」「首批 24 代表页」不变（首页 rep=False，不动甲方选定首批集）；FR-M02/M04/M06/M07/M09/M11/M17/M19 引用全部对照需求文档验收原文核实。

浏览器走查（后补，2026-12-02，本地静态服务 127.0.0.1:8791＋内置浏览器实测）：
- 正常态全貌：壳要件齐备（面包屑／F1 导航「首页」高亮／page-head custom 标签／page-sub 定位行），统计卡 4 张（待办 14／待审批 7／未读 26／事件 2）、筛选栏、fail-closed banner 均正确渲染；
- 六人群入口定制表 6 行全渲染（角色／频率 badge／主链入口链接／定制依据），专业纵深 dim 行（m10-06／m13-01／m10-07／m10-08／m10-11 链接）在表；
- 跨域待办表 5 行渲染（P0/P1/P2 badge、来源域、截止、入口列），分页「共 14 条」与 dim 同源说明在页；「无权限不进计数」反例 empty 块在页；Ctrl+K banner、两组 page-links、page-foot 元数据（M01·域内序号 22｜/w/home｜FP —（聚合）｜物理页 m01-22-home.html）均在页；
- A-A-A：状态演示器切至「403 无权限」正常呈现拒绝态块（切回正常态经由键盘操作 select 有焦点串扰，属工具操作问题，非页面缺陷）；
- 抽屉：点击首行「详情」弹出 `home-todo` 抽屉（事项／来源域／优先级／截止四字段＋处理说明＋前往处理/取消），Esc 正常关闭。

## 5. 已知限制或风险

- 首页 body 内引用 FR-M11「关闭留验证记录」为验收原文摘引，非新增口径；FR-M28/M04/M17 计数为演示虚构数据（与全原型一致，禁则不变：静态数据不当真实验收）。
- 顶栏角色切换器仍仅是演示注记（app.js 既有行为，未改）——六人群定制以静态对照表呈现，非运行时真权限计算。
- 浏览器走查经内置浏览器实测完成（见第 4 节，截图存档于本次会话）；其中「加载中（链 mock）」态未单独截图——该态由全站同一 demo-stack 机制渲染，与 403/空态同构，不构成本页特有风险。
- `tools/requirements/` 与两件 `requirements-traceability*.json` 仍为未跟踪旧基线产物，未提交（既定边界）。

## 6. 未完成事项

- Q-07/Q-10/Q-13/Q-14 收敛呈批仍待用户逐项决策（决策包 `handoffs/Q-收敛呈批-决策包.md`，本任务不涉三件套口径变更）。
- BASE-02 外部依赖 8 项申请单落实；BASE-04 完整验收（MySQL 真库/契约/CI 平台/浏览器）与全部垂直切片仍阻塞（Q-12 口径不变）。

## 7. 后续接手所需上下文

- 单一真源：`product/prototypes/tools/manifest.py`（127 行/122 物理页）+ spec_f1..f6 EXTRA + bodies/*.html；任何新页走 manifest→spec→body 三件式，计数自动实算。
- 重建验收链：`python product/prototypes/tools/build.py` → `verify_output.py` → `zero_drift.py` → `python tools/doclint/delivery_gate.py`（FR=29/NFR=11/tasks=42 期望不变）。
- 页面定位约定：首页＝个人工作入口（六人群定制主链）；仪表盘＝度量汇总；管理端两通道＝m01-20-portfolio（FR-M27）/m01-21-approvals（FR-M28）。
- 基线：本任务提交于 e0e090e 之后，分支 rewrite/from-scratch（Gitee），提交后须 `git ls-remote` 核实。