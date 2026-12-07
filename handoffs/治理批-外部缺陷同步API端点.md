# 治理批-外部缺陷同步API端点

## 1. 交付

- OpenIntegrationController POST /defect-sync（验签前置→重放幂等→DefectSinkPort 经 DefectService 建内部缺陷）＋API 测试三态闭环。

## 2. 架构口径

- 端到端闭环——S60 领域方法＋本批 HTTP 面＝外部缺陷同步全链。

## 3. 验证证据

- mvnw clean verify PASS（361 测试）；verify-all 19 门禁 rc=0。

