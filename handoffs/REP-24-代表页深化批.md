# 交接文档：首批 24 代表页原型深化（REP-24 批次）

> 日期：2026-12-02｜任务：#34｜性质：原型口径深化（不改页面清单、不动门禁期望）
> 上游裁诀：用户选定「C：首批 24 代表页原型深化」（承接 FP 待挂闭包后）

## 1. 任务目标

对 manifest 中 `rep=True` 的 24 个首批代表页逐页深化，锚定两条依据：
① `docs/01_需求文档/需求文档-v1.md` 同域 FR「验收标准」列原文（不发明产品事实）；
② `product/design-docs/test-domain-layering-persona.md` §3 人群矩阵＋§4 逐域定制（高频人群吃效率清晰、低频深决策吃证据可控、横切吃解释归因）。
约束：每处增补可溯源；不新增物理页、不动 render/manifest 结构与门禁期望值；EXTRA 沿用既有结构；过 build＋verify 双门禁与零漂移复核。

## 2. 完成范围

24/24 代表页全部完成深化（23 个壳件页走 EXTRA banner/purpose/links/stats/actions 增补；m01-01-login 属 `NO_SHELL`（render.py:16），验收口径落 custom body）：

| 页 | 域/FR | 深化要点（溯源） |
|---|---|---|
| m01-01-login | M01/FR-M01 | body 补「登录失败留风控记录；登出立即使服务端会话失效」 |
| m01-05-projects | M01/FR-M01 | banner「非成员不见项目：条目与计数同时裁剪（fail-closed）」＋成员管理链接 |
| m01-06-space-shell | M01/FR-M02 | banner「403 不泄露存在性；二级菜单按权限点裁剪」 |
| m01-09-notifications | M04/FR-M04 | banner「已读未读计数一致；失败稳定错误码；重投幂等」＋订阅规则链接 |
| m01-15-plugins | M01/FR-M01 | banner「插件停用时宿主仍可用（fail-closed）」 |
| m01-19-dashboard | M09/FR-M09 | banner「聚合壳件只读；无执行证据完成态置灰不显示」＋消息中心链接 |
| m02-02-permissions | M02/FR-M02 | banner「目录＝单一真源；无权限时路由/按钮/接口/导出均拒绝」＋M29 两页链接 |
| m03-01-audit | M03/FR-M03 | 动作增「清理（合法范围）」；banner 补「非法清理范围拒绝；审计与事件投递不混写」 |
| m06-04-requirements | M06/FR-M06 | banner 补「被基线/用例/缺陷引用时禁删」 |
| m07-01-release-checks | M07/FR-M07 | banner 补「未过检查禁发布、验收项未全过禁完成、签收后只读」＋验收单链接 |
| m08-01-board | M08/FR-M08 | banner「非法看板导入拒绝；进度按统一口径汇总」＋迭代进度链接 |
| m09-01-plans | M09/FR-M09 | banner 补「无执行证据的完成态置灰禁显示」 |
| m10-01-cases | M10/FR-M10 | purpose 改「默认按评审状态分组＋批量向导/行内转缺陷为 P0 主操作」（persona §4.1）；banner 锚 FR-M10 禁删/版本反查；＋m10-10 链接 |
| m11-01-defects | M11/FR-M11 | 增 stats 三项（统计聚合位独立，persona §4.1）；banner「关闭须留验证记录；分类统计与明细一致；行内转缺陷前置」；＋m11-02 流转链接 |
| m12-01-datasets | M12/FR-M12 | banner 补「租约可释放；数据行可追脚本与取用记录」 |
| m13-01-scenarios | M13/FR-M13 | banner「校验失败脚本禁生效；报告只能由真实执行记录生成」（persona §4.3）＋压测监控链接 |
| m14-01-exec-nodes | M15/FR-M15 | banner 补「未就绪节点拒接任务」＋指令回执链接 |
| m14-04-exec-tasks | M15/FR-M15 | banner 补「claim/progress/report 幂等，乱序回执不覆盖较新状态」 |
| m16-01-mock-instances | M16/FR-M16 | 既有 banner 已含重复启动 409/fail-hold，复核维持 |
| m17-11-events | M17/FR-M17 | banner 补「事件可分派和升级；重复事件幂等」＋风险台账链接 |
| m18-01-surveys | M18/FR-M18 | 「待建候选」陈旧表述改「条件范围门控：未批准前不得开发或计入完成率」（persona §4.4）；m18-02 同步 |
| m04-01-channels | M04/FR-M04 | banner「连通测试通过方可启用；失败稳定错误码；重投幂等」＋投递/订阅/消息中心链接 |
| m05-01-clients | M05/FR-M05 | banner 补「签名失败拒绝；重放幂等」 |
| m19-01-trace | M19/FR-M19 | banner「双向关联一致；矩阵可导出且与页面同源；无权限内容不出现在结果与计数中」（persona §4.1 T4） |

同步清理（同类缺陷防蔓延）：
- `spec_f1..f6` 六个 docstring 中废弃 authority 路径 `docs/03_领域设计/…页面交互总览-v1.md` 全部改为现行口径（docs/01_需求文档/需求文档-v1.md＋docs/02_方案文档/解决方案-v1.md＋旧基线存档仅作提炼）；
- `render.py` design-index 尾部、`manifest.py` docstring「FR-M01～M28」→M29（FR-M29 补建后陈旧）。

## 3. 关键改动与决策

1. **深化只走 EXTRA 既有结构**（purpose/banner/links/stats/actions），不引新版式、不改 render/manifest 结构——避免扩大变更面，门禁期望值（FR=29/NFR=11/tasks=42）不动。
2. **NO_SHELL 例外**：m01-01-login 无双壳不渲染 banner/links，验收口径改写 custom body（tools/bodies/m01-01-login.html）；EXTRA 中同文 banner 保留作文档化规格（不渲染无害）。
3. **m18 口径变更**：「待建候选」→「条件范围门控」，依据＝页面已在 manifest（rep=True, fp=H8★）且 persona §2.3「页面已就位，仅范围门控」；变更同时落到 m18-02 及区块注释，保持两页一致。
4. **m10-01-cases purpose 重写**：吸收 persona §4.1「按评审状态分组＋批量向导/一键转缺陷 P0 前置」；原文中「case-steps 公共件宿主 shared/」信息并入 banner 的打开/403/链带口径（公共件描述保留在 m10-02）。
5. 无新增页面、无新增 FR/IR/NFR/task——本批不改三件套。

## 4. 验证方式及结果

| 门禁 | 命令 | 结果 |
|---|---|---|
| 原型构建 | `HERMITIX_TMP_DIR=D:/workspace/hermitix-pmp/.tmp python product/prototypes/tools/build.py` | 校验通过：121/121 EXTRA 全覆盖、links 可解析、试渲染无异常 |
| 产后验收 | `python product/prototypes/tools/verify_output.py` | PASS：pages 121/121；死链 0；外网依赖 0；壳要件齐备；pages-index 121 条；design-index 126 行 |
| 零漂移 | 连续两次全量重建 Python sha256 指纹比对（125 文件） | DRIFT NONE（本机 `find -exec`/`xargs` 报 environment too large，勿用） |
| 文档门禁 | `python tools/doclint/delivery_gate.py` | PASS docs=3 FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6 |
| 关键词抽验 | 21 壳件页＋login body 逐页 grep 深化锚点词 | 21/21＋2 辅助页全部命中 1 处（m02-02 因多处含「单一真源」计 3） |

## 5. 已知限制或风险

- 深化均以 banner/purpose 文案承载，属口径层；不替代实现——对应验收由 BASE-03 后端切片与 BASE-04 前端证据流水线落地。
- m01-01-login 的 EXTRA banner/links 不渲染（NO_SHELL 设计如此），未来若给登录页加壳需同步评估 A-A-A 演示态。
- 前端四 job 本地复验中 vite.config.ts 要求 `HERMITIX_TMP_DIR` 显式指向仓库 `.tmp`（fail-fast 护栏，非缺陷）；后端 mvnw 需 JDK 25（`JAVA_HOME=C:/Users/aspinacher/.jdks/jdk-25.0.5+8`）。

## 6. 未完成事项

- 业务侧：BASE-02 外部依赖落实（申请清单已交 `handoffs/BASE-02-外部依赖申请清单.md`：测试 IdP、MySQL 8、Kafka、依赖仓、制品库、CI 平台、通知/外部缺陷实例、三环境＋负责人待定）；BASE-04/AUTH-01/DATA-01 均阻塞于它。
- 非代表页（97 个）的同等口径深化未在本批范围；可参照本批溯源表按域续推。

## 7. 后续接手所需上下文

- 单一真源：`product/prototypes/tools/manifest.py`（126 行＝121 物理页＋5 共页挂注）；EXTRA 规格＝`spec_f1.py`～`spec_f6.py`；NO_SHELL＝{m01-01-login, m01-02-sso-callback}。
- 生成物：`product/prototypes/pages/*.html`、`index.html`、`assets/pages-index.js`、`product/design-docs/design-index.md`（自动生成勿手改）。
- 深化锚点引用源：`docs/01_需求文档/需求文档-v1.md` FR 验收列＋`product/design-docs/test-domain-layering-persona.md` §3/§4；旧基线仅存档 `backup/docs-legacy-20261130/` 禁引为现行规格。
- 验收命令四条见 §4；临时目录硬约束＝必须显式传 `HERMITIX_TMP_DIR=D:/workspace/hermitix-pmp/.tmp`。