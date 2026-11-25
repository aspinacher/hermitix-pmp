# T-17b 施工方案：pm_policy 三表迁 policy 插件（§施工项一）

> 依据：[09_决策记录/2026-11-13-T-17b-内核边界复核.md](../../09_决策记录/2026-11-13-T-17b-内核边界复核.md)（裁决已定）＋ 数据库重建政策（2026-11-19 用户定：只重建不迁移）。
> 流程：本方案落盘 → 用户评审 → 排期实施 → 全量验证 → 提交推送。

## 一、现状盘点（对着代码取证）

| 件 | 现状 | 问题 |
|---|---|---|
| 三表 DDL | kernel V1 与 policy 插件 V1 **双份**（`create table if not exists` 幂等掩盖） | 表的归属权不清，违反「插件域资产进插件」 |
| SQL 键 | 25 键在 kernel.sql：`kernel.policyProfile.*` 9 ＋ `kernel.policyRule.*` 9 ＋ `kernel.policyViolation.*` 6 ＋ `policy.rule.listEffective` 1 | 键在内核源，表却是插件域 |
| 调用方 | ① policy 插件 7 个 handler（管理面 CRUD，21 键）② 内核 PolicyEnforcer（violation.insert 留痕，try/catch 容错已有）③ 内核 PolicyEngine（listEffective 评估读规则） | — |

## 二、目标态（T-17b 裁决落地）

- 三表 DDL **只留 policy 插件** `db/migration/V1__init.sql`（重建政策：kernel V1 直接删，无 ALTER）；
- 25 键全部迁 **policy 插件源** `app/modules/policy/sql/policy.sql`，键名规范化：
  `kernel.policyProfile.*`→`policy.profile.*`、`kernel.policyRule.*`→`policy.rule.*`、`kernel.policyViolation.*`→`policy.violation.*`；
- 引擎（PolicyEngine/PolicyEnforcer）**留内核**，读径改经插件源：
  插件未装载＝键未登记＝**查无规则＝放行**（PolicyEngine.effectiveRules 加 IllegalStateException 容错→空规则）；
  留痕失败原 try/catch 保留（不影响主流程）；
- 内核 kernel.sql 97→73 键（-24）＋policy.rule.listEffective（-1）＝73。

## 三、施工步骤

| # | 步骤 | 状态 |
|---|---|---|
| 1 | 建 `policy/sql/policy.sql`（25 键重命名迁入） | ✅ |
| 2 | kernel.sql 键边界切片删 25 键 | ✅ |
| 3 | kernel V1 删三表 DDL | ✅ |
| 4 | 7 个 handler 改键前缀 | ✅（中途被 checkout 回滚一次，已重做并全仓 grep 终检） |
| 5 | PolicyEnforcer / PolicyEngine 改键＋容错 | ✅ |
| 6 | 测试夹具：装载 policy 源＋跑 policy V1＋守卫键换常驻键＋防重装载守卫 | ✅ |
| 7 | 子集验证：policy 域 5 类 50 项 + Api 33 项 + Smoke 24 项 = **107/107 绿** | ✅ |
| 8 | **全量回归**（基线 1765 不倒退） | ⏳ 待评审后执行 |
| 9 | **重建库 deploy + api_smoke 903 项** | ⏳ 待评审后执行 |
| 10 | 提交（单 commit）＋推送＋台账登记 | ⏳ 待评审后执行 |

## 四、风险与回滚

- 行为变化点仅一处：插件禁用/未装载时策略评估放行（T-17b 裁决的语义，非遗留行为）；
- 回滚：单 commit revert 即可（等价迁移，无数据操作）。

## 五、验收标准

1. 全量测试 0 失败 0 错误；
2. 全新库 deploy 后 25 张 history 表齐全、api_smoke 903 项 0 失败；
3. `kernel.policy` 全仓 grep 零残留（静态调用＋数据驱动两路）。
