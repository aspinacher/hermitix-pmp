# 运维中心 EngineInstall 声明式装机与资源浏览器（R4）

> **S-309 R4 方案**（用户指令 2026-11-21「优先主功能可见进展；方案先行」）。
> 上游：[32_运维中心资源模型设计](32_运维中心资源模型设计.md)（R1–R3 已收官）·
> [31_引擎部署](31_引擎部署.md)（S-158，P1 已交付 / P2·P3 未实施）·
> [39_引擎管理通用化](39_引擎管理通用化.md)（引擎本体与包管理域无关化）。
> **状态：待用户评审**——评审通过后排期实施，未评审不写代码。

## 一、背景与现状

| # | 现状 | 证据 |
|---|---|---|
| 1 | 资源模型 R1–R3 收官：ops_resource 单表 + 9 kind 注册表 + 统一 API + ActionTemplate/Pipeline/Run 三 kind 已接入，smoke 911 项含统一 API 落位断言 | 14 号清单 FP-08 ✅ |
| 2 | `EngineInstall` kind 在 V2 已注册（plural=`engineinstalls`）但**零实现**——没有处理器、没有页面、没有一条资源 | V2 迁移 kind 注册表 |
| 3 | S-158 **P1 已交付**（引擎包台账 + download_token + 匿名下载）；**P2 未做**（两条内置动作「引擎部署/卸载」+ 部署端点）；**P3 未做**（deployments 汇总 + 多台） | 31 册 §七分期表 |
| 4 | 前端：运维中心页面仍走旧四页形态；资源模型没有用户可见界面 | 32 册 §七 |

**R4 要回答的两个问题**：①引擎装机怎么从「S-158 的命令式编排」升级成**声明式资源 + 控制器**；
②资源模型怎么变成**用户看得见的界面**。

## 二、目标与验收

| 目标 | 验收标准 |
|---|---|
| 声明式装机：用户只声明「这台机器要装哪个引擎的哪个版本」，控制器负责达成 | `lab_up` 起 2 台容器机 → 建两条 EngineInstall 声明 → 控制器自动生成编排并跑 → 目标机 `<baseDir>/<version>` 出现可运行引擎；声明 status 回写 Installed |
| deployments 聚合：按机器/引擎看「装了什么版本」 | `GET /api/v1/ops/resources/engineinstalls` 按 labelSelector 一次查全；聚合端点按机器分组返回已装清单 |
| 用户可见主界面：资源浏览器 | 浏览器页可按 kind 分栏浏览全部资源、按 label 筛选、查看 YAML、看 Events 时间线；页面可点验 |
| 与既有件零重复 | 控制器**只生成 ops 编排**（复用 R3 的 Pipeline/Run 链路）；**不新造下发通道**、不给 agent 加装机专用逻辑 |

## 三、行业参考（联网调研 2026-11-21）

| 参考 | 取什么 | 弃什么 |
|---|---|---|
| **Kubernetes 控制器协调模式**（kubernetes.io/docs/concepts/architecture/controller；controller-runtime Reconciler 接口） | **期望态 vs 观测态 + 调谐循环**：资源只存「想要什么」（spec），控制器比对实际（status.observed），有差异就执行动作并回写；**幂等重入**——调谐失败可重试，不丢声明 | 不搬 informer/watch 机制——本平台规模用**触发式调谐**（建声明时/定时兜底）即可，不引入常驻 watch |
| **GitOps（Flux/Argo）**（learn.microsoft.com Azure AKS GitOps 蓝图） | **声明即真源**：装机的期望写在资源里而非一次性命令；每条声明带**最近一次调谐的 runId**（可审计） | 不做 Git 仓库同步——声明的真源就是 ops_resource 表本身 |
| **K8s 仪表盘 / kubeglass / radarhq 资源浏览器**（kubeglass.com/docs/guides/dashboard） | **kind 分栏导航 + label 筛选 + YAML 视图 + 按类别分组**；资源种类从**注册表动态取**（本项目有现成 `ops.resource.kindList`） | 不做全集群实时 watch 刷新——列表页手动刷新 + 详情页按需拉取 |

## 四、方案

### 4.1 EngineInstall 资源模型（kind=EngineInstall，plural=engineinstalls，V2 已注册）

```
name:  install-<engineCode>-<version>-<node短名>     （唯一键语义）
labels: { engine: <engineCode>, node: <node短名> }   （labelSelector 的筛选维度）
spec:  {
  engineCode, version,                               ← 期望：装什么
  packToken, packFilename,                           ← 引擎包匿名下载令牌（P1 已有）
  targetNode,                                        ← 期望：装到哪（REMOTE ops_node 名，与 lab_up 同名桥接）
  baseDir                                            ← 目标机安装根（agent 既有约定，不改）
}
status: {
  phase: Pending | Installing | Installed | Failed,  ← 观测：装到哪一步
  runId,                                             ← 最近一次调谐生成的编排运行 id（审计缝）
  observedVersion, lastError, reconciledAt           ← 最近观测
}
```

**存储/读写一律走既有件**：行落 `ops_resource`（EngineInstall kind），CRUD 走统一资源 API
（R1 的 OpsResourceHandler 已支持 LIST/GET/POST/PATCH/DELETE，**后端零新增表**）。

### 4.2 装机控制器（协调循环，复用 R3 链路）

```
触发：POST/PATCH EngineInstall（新建/改声明）＋ 定时兜底（复用系统调度器，扫 Pending/Failed）
调谐一次：
  1. 读声明 → 找「引擎部署」内置动作（S-158 P2 两条内置动作，本节点一并落地）
  2. 生成一条 ops Pipeline（REMOTE 单步：curl 下载 + 解包 + 校验，命令模板 S-158 §二既有）
     → POST /ops/pipelines/{id}/run（R3 链路复用，平台不中转字节）
  3. status.phase=Installing + runId 回写（PATCH）
  4. Run 终态回读：SUCCESS → Installed + observedVersion；FAILED → Failed + lastError
幂等：声明已 Installed 且 observedVersion==spec.version → 直接返回（不重装）
卸载：DELETE 声明 → 控制器生成「引擎卸载」编排（删目录）→ 删资源行
```

**明确不做什么**：不引 watch/长驻控制器进程；不做分片并发（多台=多条声明，天然并行）；
不做增量/断点续传（31 册 §六边界沿用）。

### 4.3 deployments 聚合

`GET /api/v1/ops/resources/engineinstalls` 本身就是聚合源（labelSelector=node/<name> 或 engine/<code>）。
补一个**按机器分组**的读模型端点：`GET /api/v1/engine-installs/deployments` →
`[{node, installs:[{engineCode, version, phase}]}]`（由 EngineInstall 资源行聚合，无新表）。

### 4.4 前端资源浏览器（用户可见主界面）

- **新页面 `/ops/resources`**（布局系统注册菜单）：左侧 kind 分栏（**动态取** `GET /ops/resources`
  种类注册表，不硬编码 kind 清单）；列表 = name/labels 关键列 + 搜索框；
- **label 筛选**：labelSelector 输入（key=value,逗号分隔，服务端 `matchLabels` 已支持）；
- **详情抽屉**：YAML 视图（labels/spec/status 原文格式化）+ Events 时间线
  （Events kind，R2 已接入；按资源 uid 过滤）；
- **EngineInstall 操作**：浏览器内建声明（选引擎包+目标机）+ phase 状态列 + 「重新调谐」按钮；
- 旧四页（动作/编排/机器/设备类型）**本期不删**（R5 收口），浏览器先行并行。

## 五、功能点分解与验收

| FP | 内容 | 验收标准 |
|---|---|---|
| R4-1 | S-158 P2 两条内置动作落地（引擎部署/卸载，数据行种子进 ops_resource）+ EngineInstall CRUD 处理器（走统一 API，含 spec 校验） | 上传引擎包 → 建 EngineInstall 声明 → 控制器生成编排 → lab_up 容器机 `<baseDir>/<version>` 出现引擎；status=Installed |
| R4-2 | 协调循环（触发式 + 定时兜底）+ 幂等重入 + deployments 聚合端点 | 重复 PATCH 同声明不重装；声明 Failed 后改 spec.version 重调谐能自愈；deployments 按机器分组正确 |
| R4-3 | 前端资源浏览器页（kind 分栏动态取 + label 筛选 + YAML 视图 + 列表/详情） | 页面可点验：切 kind、筛 label、看 YAML，与统一 API 数据一致 |
| R4-4 | EngineInstall 浏览器操作（建声明/状态列/重新调谐）+ Events 时间线 + 集成验证 | 浏览器内建声明 → 自动装机 → 状态列变 Installed；Events 有调谐记录；全量回归 + smoke 新段全绿 |

## 六、里程碑与排期（评审后细化）

| 里程碑 | 内容 | 可独立验 |
|---|---|---|
| M1（R4-1+R4-2 后端） | 内置动作 + EngineInstall 处理器 + 控制器 + deployments | lab_up → 建声明 → 自动装机 → 目录断言 |
| M2（R4-3+R4-4 前端） | 资源浏览器页 + 操作 + Events | 页面点验 + 全量回归 + smoke |

## 七、风险与未决（评审时定）

1. **定时兜底的频率**：装机调谐的定时扫描间隔（建议 60s，与系统调度器既有粒度对齐）——评审定。
2. **并发声明同一机器同一引擎**：两条声明同机同引擎不同版本 → 控制器按创建序串行调谐（先到先装）——评审确认是否够。
3. **卸载语义**：DELETE 声明是否必须等卸载编排跑完再删资源行（建议：先跑卸载编排，终态后删行，避免孤儿目录）——评审定。
4. **前端形态**：资源浏览器为独立页还是嵌入运维中心既有工作台（建议独立页 + 菜单注册，R5 再考虑入口合并）——评审定。
