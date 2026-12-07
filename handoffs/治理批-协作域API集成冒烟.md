# 治理批-协作域API集成冒烟

## 1. 交付

- fullChainApiSmoke：API 层八步全链（迭代→看板→进度→纪要→便签→工时→汇报→导出）——S63 core 冒烟的 API 版。

## 2. 架构口径

- core 冒烟＋API 冒烟两层互补（S63 口径的完整落地）。

## 3. 验证证据

- mvnw clean verify PASS（365 测试）；verify-all 19 门禁 rc=0。

