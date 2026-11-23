---
name: sql-key-catalog-registration
description: "handler 引用的 SQL key 必须登记进模块 sql 目录——缺席一调即 500 且启动期不校验（S-315/S-319 同型两犯）"
metadata:
  node_type: memory
  type: project
---

# SQL 键必须登记目录（S-315 / S-319 同型两犯）

**现象**：接口一调即 500，启动期一切正常——handler 里 ctx.sql("x.y.z") 引用的键在模块 sql/*.sql 里**从未登记**：
- S-315：spec-performance.surveyRule.listEnabled（SurveyParse 引用，S-220 交付时无测试触达）
- S-319：ops 的 node.usage.byPool（OpsNodeUsage 引用，首查询在 try 外）

**Why**：SqlCatalog 启动期只装载不校验引用；键缺失要到**运行时第一次执行该语句**才抛——测试不触达的链路可以带病上线很久。

**How to apply**：
- 新写 handler 引用任何 ctx.sql(key) 前，先确认 key 在本模块 sql/*.sql 有 -- name: 登记；
- **结构性解法**（重构设计应内置）：启动期做「handler 引用键 ⊆ 目录键」对账，缺席即启动失败——把这类错误从运行时挪到启动期（doc_lint 已有 module.json requires 对账先例，同思路）。
