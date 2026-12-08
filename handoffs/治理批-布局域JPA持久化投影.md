# 治理批-布局域JPA持久化投影

## 1. 交付

- LayoutEntities 复合键＋LayoutJpaAdapter（3 端口，layout=jpa 开关）；
- LayoutController ObjectProvider 装配（fallback memory）；
- LayoutJpaAdapterIT H2 往返（首存/upsert/删除三态；mvnw verify 含 IT PASS）。

## 2. 架构口径

- 路线图 14→13（第 1 例闭合）；复合键持久化＝派生查询＋upsert 口径。

## 3. 踩坑

- 替换锚串漏 public 前缀——替换前先打印目标区实文再构造替换串。

## 4. 验证证据

- mvnw verify（含 IT）PASS；verify-all 19 门禁 rc=0。

