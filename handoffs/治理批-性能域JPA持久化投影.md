# 治理批-性能域JPA持久化投影

## 1. 交付

- PerformanceEntities 五聚合＋PerformanceJpaAdapter（10 端口，performance=jpa 开关）；
- PerformanceController ObjectProvider 装配（fallback memory）；
- PerformanceJpaAdapterIT H2 往返（五面 round-trip；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 7→6（第 8 例闭合）；FR-M13★ 双模式可选——采样/报告按 runId 派生查询。

## 3. 踩坑

- saveScript 5 参含校验谓词／run 触发描述承载 runId（先列公开方法判据第七例持续应用）。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

