# 治理批-追溯域JPA持久化投影

## 1. 交付

- TraceEntities＋TraceJpaAdapter（5 端口，trace=jpa 开关；基线面委托 RequirementBaselineJpaAdapter）；
- TraceController ObjectProvider 装配（jpa 分支不 seedDemo）；
- TraceJpaAdapterIT H2 往返（基线面委托/评论落库；mvnw verify 含 IT PASS）。

## 2. 里程碑（复扫收官）

- 机器化复扫确认 31 有状态服务全覆盖（30 直接 JPA＋1 委托）——S86 盘点的 14 缺口全部闭合。

## 3. 踩坑

- 新仓接口名先全包搜重（ReviewCommentJpaRepository 重名）；
- 委托≠实现（IT 用原 adapter 造数据）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

