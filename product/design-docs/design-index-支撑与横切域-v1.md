# 设计索引分册 · 支撑与横切域（design-index）

| 文档版本 | v1.0（2026-12-07 自母索引拆分） | 文档状态 | 评审稿 | 母文件 | product/design-docs/design-index.md |

> 本文件为 `product/design-docs/design-index.md` 的分册（AGENTS 硬规则 22 按域簇拆分）；随 build.py 重新生成。
> 指针：本文件为分册，职责矩阵见 `product/design-docs/README.md`（见该索引的分册登记；母文件指针同）。

## 逐页规格（44 行）
| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 54 | m09-01-plans.html | 计划制订 | /plans | M09 测试计划 | 1 | form | P1 | G6★ | 开/403/链 mock（默认） | ★ |  | 测试计划制订页：计划 CRUD＋范围挂载（用例/迭代）＋状态机（草稿→激活→归档），承载 plan 读写面。 |
| 55 | m09-02-plans-executions.html | 计划执行跟踪 | /plans/executions | M09 测试计划 | 2 | list | P0 | G6★ | 开/403/链 mock（默认） |  |  | 计划执行跟踪页：执行记录＋排期/实际偏差视图＋hook 触发日志，执行完成事件供报告中心与看板消费。 |
| 67 | m11-01-defects.html | 缺陷台账 | /defects | M11 缺陷 | 1 | list | P0 | L1 | 开/403/链 mock（默认） | ★ |  | 缺陷台账：列表＋详情抽屉，状态机待确认→修复中→待验证→关闭，转缺陷与遗留清单的汇总源。 |
| 68 | m11-02-defect-flow.html | 缺陷流转 | 详情内流转条 | M11 缺陷 | 2 | detail | P0 | L2 | 开/403/链 mock（默认） |  |  | 缺陷流转：详情内流转条，流转＋驳回必填意见＋附件，非法跃迁 409（M10_STATE_ILLEGAL）拦截。 |
| 69 | m11-03-defect-convert.html | 一键转缺陷 | 来源页动作（用例执行/值班事件） | M11 缺陷 | 3 | custom | P0 | L6 | 开/403/链 mock（默认） |  |  | 一键转缺陷：来源页动作（用例执行/值班事件），从执行失败/事件预填＋带现场证据（截图/日志 file_key）。 |
| 70 | m11-04-defect-links.html | 缺陷关联 | 详情关联面板 | M11 缺陷 | 4 | detail | P0 | L3 | 开/403/链 mock（默认） |  |  | 缺陷关联：详情关联面板，挂需求/用例/发布单，双向互见；跨模块目标禁 DB FK、应用层校验＋孤儿扫描。 |
| 71 | m11-05-defect-stats.html | 缺陷统计 | /defects/stats | M11 缺陷 | 5 | list | P1 | L4 | 开/403/链 mock（默认） |  |  | 缺陷统计：按状态/类型/严重度图表（复用报告域图表件，M12/M14 同源）。 |
| 72 | m11-06-defect-categories.html | 类型配置 | /defects/categories | M11 缺陷 | 6 | form | P2 | L4 | 开/403/链 mock（默认） |  |  | 缺陷类型配置：类型 CRUD（defect_category），名称唯一（uk_名称），台账筛选值来源。 |
| 73 | m11-07-defect-legacy.html | 遗留清单 | 发布单挂入视图 | M11 缺陷 | 7 | list | P1 | —（M1 衍生） | 开/403/链 mock（默认） |  |  | 遗留清单：某发布版本未关闭缺陷聚合，发布单挂入视图（M1 衍生），随发布单归档。 |
| 74 | m12-01-datasets.html | 测试数据集 | /datasets | M12 数据与知识 | 1 | custom | P1 | K2 | 开/403/链 mock（默认） | ★ |  | CSV/Excel 数据集登记与取值池管理：claim/release 领取释放，lease 租约过期倒计时。 |
| 75 | m12-02-dataset-claims.html | 取值记录 | 同域 claims tab | M12 数据与知识 | 2 | list | P1 | K3 | 开/403/链 mock（默认） |  |  | 取值池租约台账，记录谁、何时、领取了哪种数据集，lease 到期自动释放。 |
| 76 | m12-03-docs.html | 项目文档 | /docs | M12 数据与知识 | 3 | list | P1 | N1 | 开/403/链 mock（默认） | ★ |  | 项目文档树与在线编辑器，每次编辑生成原子版本，个人文档并入项目树默认折叠。 |
| 77 | m12-04-doc-versions.html | 文档版本 | 同域 versions tab | M12 数据与知识 | 4 | detail | P1 | N1 | 开/403/链 mock（默认） |  |  | 文档原子版本列表，版本 diff 对比视图与历史版本恢复留痕。 |
| 78 | m12-05-doc-share.html | 文档分享 | 同域 share tab | M12 数据与知识 | 5 | detail | P2 | N1 | 开（token 有效）/失效 404/链 mock |  |  | 文档匿名分享链接管理：短效可撤令牌，过期或撤销后外链访问失效。 |
| 79 | m12-06-knowledge.html | 知识条目 | /knowledge | M12 数据与知识 | 6 | list | P1 | N2 | 开/403/链 mock（默认） |  |  | 知识条目新建、编辑与点赞，沉淀团队测试与运维经验。 |
| 80 | m12-07-reports.html | 报告中心 | /reports | M12 数据与知识 | 7 | list | P1 | N3 | 开/403/链 mock（默认） | ★ |  | 测试报告统一列表，挂接模板生成，用例结果归入报告详情。 |
| 81 | m12-08-report-templates.html | 报告模板 | /reports/templates | M12 数据与知识 | 8 | form | P2 | N3 | 开/403/链 mock（默认） |  |  | 报告模板 CRUD：模板名称、适用范围与报表页眉配置。 |
| 92 | m14-01-exec-nodes.html | 执行机节点 | /exec/nodes | M14 制品与引擎 | 1 | list | P1 | I1 | 开/403/链 mock（默认） | ★ |  | 执行机节点接入管理与租约监控：注册/心跳/上下线/维护七动作，WS 15s 未心跳判失联置 degraded |
| 93 | m14-02-node-installs.html | 节点装机 | 节点详情 installs tab | M14 制品与引擎 | 2 | detail | P2 | I1 | 开/403/链 mock（默认） | ★ |  | 节点维度装机管理：引擎安装/部署/版本对账四动作，版本握手失败 409 专用对话框提示 |
| 94 | m14-03-exec-agents.html | 机器通道 | /exec/agents | M14 制品与引擎 | 3 | monitor | P1 | H3 | 开/403/链 mock（默认） |  |  | 机器指令通道只读监控：指令下发与回执 claim/result 双列对账，缺失回执高亮待追 |
| 95 | m14-04-exec-tasks.html | 任务队列 | /exec/tasks | M14 制品与引擎 | 4 | list | P0 | H3 | 开/403/链 mock（默认） | ★ |  | 执行任务队列领取与跟踪：领取/进度/报告三动作，失败任务自动回队列重派提示 |
| 96 | m14-06-artifacts.html | 制品库 | /exec/artifacts | M14 制品与引擎 | 6 | list | P1 | I2 | 开/403/链 mock（默认） |  |  | 制品库统一管理：分类目录与制品引用记录查询，支持下载与公开令牌访问 |
| 97 | m14-07-artifact-tokens.html | 公开令牌 | /exec/artifacts/tokens | M14 制品与引擎 | 7 | form | P2 | I2 | 开/403/链 mock（默认） |  |  | 制品公开令牌签发与吊销：secret 只显一次并遮罩，失效 410 引导重新签发 |
| 98 | （共页）　↳m14-01-exec-nodes | 执行机节点 | /exec/nodes | M15 执行机与调度 | 1 | list | （共页） | I1 | 开/403/链 mock |  | 共页 | executor 前端包整族平入；M14/M15 共页（域册双列实数） |
| 99 | （共页）　↳m14-02-node-installs | 节点装机 | 节点详情 installs tab | M15 执行机与调度 | 2 | list | （共页） | I1 | 开/403/链 mock |  | 共页 | 合并（自 ops engine-installs）；共页 |
| 100 | （共页）　↳m14-03-exec-agents | 机器通道 | /exec/agents | M15 执行机与调度 | 3 | list | （共页） | H3 | 开/403/链 mock |  | 共页 | 合并（自 ops/agent claim-result）；共页 |
| 101 | （共页）　↳m14-04-exec-tasks | 任务队列 | /exec/tasks | M15 执行机与调度 | 4 | list | （共页） | H3 | 开/403/链 mock |  | 共页 | 合并（自 spec-performance executions claim）；共页 |
| 102 | m16-01-mock-instances.html | Mock 实例 | /mock/instances | M16 挡板联调 | 1 | list | P1 | J1 | 开/403/链 mock（默认） | ★ |  | 挡板实例：实例 CRUD＋status/dispatched，重复启动 409（M14_INSTANCE_ALREADY_RUNNING）拦截。 |
| 103 | m16-02-mock-rules.html | Mock 规则 | 实例详情 rules tab | M16 挡板联调 | 2 | detail | P1 | J2 | 开/403/链 mock（默认） |  |  | 挡板规则：实例详情 rules tab，规则 CRUD（{instanceId}/rules 4），匹配条件＋响应体。 |
| 104 | m16-03-mock-package.html | 交易组 | 实例详情 package tab | M16 挡板联调 | 3 | detail | P1 | J3 | 开/403/链 mock（默认） |  |  | 交易组：实例详情 package tab，package GET＋conf GET/PUT，fail-hold：保存失败保留原配置。 |
| 105 | m16-04-mock-runtimes.html | 运行态 | /mock/runtimes | M16 挡板联调 | 4 | monitor | P1 | J4 | 开/403/链 mock（默认） |  |  | 挡板运行态：mock-runtimes 只读监控，2s 轮询，实例/健康/最近活动快照。 |
| 106 | m17-01-resources.html | 资源浏览器 | /ops/resources | M17 运维值班 | 1 | list | P1 | O1 | 开/403/链 mock（默认） |  |  | K8s 类集群资源受控管理：只读 CRUD 面，破坏性动作走二次确认 |
| 107 | m17-02-pipelines.html | 编排流水线 | /ops/pipelines | M17 运维值班 | 2 | list | P1 | I3 | 开/403/链 mock（默认） |  |  | 编排流水线触发执行与运行历史管理：触发 run、历史查询与删除 |
| 108 | m17-03-pools.html | 资源池 | /ops/pools | M17 运维值班 | 3 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 资源池容量与调度维护：池节点、用量统计与 CRUD 管理 |
| 109 | m17-04-interpreters.html | 解释器 | /ops/interpreters | M17 运维值班 | 4 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 解释器登记管理：零 permission 端点显式化，补齐治理自证 |
| 110 | m17-05-device-types.html | 设备类型 | /ops/device-types | M17 运维值班 | 5 | form | P2 | O2 | 开/403/链 mock（默认） |  |  | 设备类型字典维护：零 permission 端点显式化，支撑节点与资源池分类 |
| 111 | m17-06-chaos.html | 混沌场景 | /ops/chaos | M17 运维值班 | 6 | list | P2 | O3 | 开/403/链 mock（默认） | ★ |  | 混沌演练场景管理：稳态指标与验证假设声明、故障注入、爆炸半径与中止回滚、演练记录（FR-M20 五要素） |
| 112 | m17-07-chaos-templates.html | 故障模板 | /ops/chaos/templates | M17 运维值班 | 7 | form | P2 | O3 | 开/403/链 mock（默认） |  |  | 混沌故障模板维护：故障参数定义，供场景注入引用，无模板 404 引导新建 |
| 113 | m17-09-diag-rules.html | 诊断规则 | /ops/diagnosis/rules | M17 运维值班 | 9 | form | P2 | O4 | 开/403/链 mock（默认） |  |  | 诊断规则优先级与匹配条件配置：触发自动分析，同优先级冲突 409 提示 |
| 114 | m17-10-duty.html | 值班表 | /ops/duty | M17 运维值班 | 10 | form | P2 | O5 | 开/403/链 mock（默认） |  |  | 值班排班管理：班次安排、备份值班人与轮换周期维护 |
| 115 | m17-11-events.html | 值班事件 | /ops/events | M17 运维值班 | 11 | list | P0 | O5 | 开/403/链 mock（默认） | ★ |  | 值班事件登记与流转：状态机 transition、一键转缺陷、Jira 限流等待提示 |
| 116 | m17-12-retros.html | 复盘 | /ops/retros | M17 运维值班 | 12 | form | P0 | O6 | 开/403/链 mock（默认） |  |  | 值班复盘记录：改进项沉淀与关联事件回放（表归 M07 持账） |
| 117 | m18-01-surveys.html | 问卷管理 | /surveys | M18 调研与问卷 | 1 | form | P3 | H8★ | 开/403/链 mock（默认） | ★ |  | 问卷管理（FR-M18 条件范围）：问卷 CRUD、字段编辑器与发布/回收状态机；定档纳入前不计入默认完成率。 |
| 118 | m18-02-survey-answers.html | 作答监控 | /surveys/answers | M18 调研与问卷 | 2 | list | P3 | H8★ | 开/403/链 mock（默认） |  |  | 问卷作答监控（FR-M18 条件范围）：作答列表、字段统计与导出。 |
