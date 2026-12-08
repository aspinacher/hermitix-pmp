# 治理批-JPA回读断言

## 1. 交付

- MgmtReleaseJpaAdapterIT 双域补断言（baseline/release 的 projectCode 落库回读）。

## 2. 架构口径

- 字段打通三段闭环——领域 record→内存仓→H2 持久化回读（Q1 jpa 模式交叉验证）。

## 3. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

