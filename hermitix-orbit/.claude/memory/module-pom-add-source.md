---
name: module-pom-add-source
description: "app/modules 新增模块必须登记进 backend pom 的 build-helper add-source，否则模块类不在后端测试 classpath"
metadata:
  node_type: memory
  type: project
---

# 模块新增必须登记 backend pom add-source

**现象**：ContractDrivenApiTests 对 lifecycle 路由回 404（受保护操作应 401）——测试服务器实例化 lifecycle 处理器失败（2026-11-23 实测，openapi.json 重导出后暴露）。

**Why**：backend pom 的 build-helper-maven-plugin add-source 清单决定哪些 app/modules/<id> 源码并入后端编译与测试 classpath；lifecycle 当初新建模块时没登记 ⇒ 处理器类在 ContractDrivenApiTests 起的测试服务器里 ClassNotFoundException ⇒ PluginRuntime 只报 ERROR 日志、路由不注册。

**How to apply**：
- 新建任何 app/modules/<id> 模块，同 commit 内在 app/backend/pom.xml 的 add-source 清单加一行；
- 清单注释里有完整纪律（含「已删除模块目录同步移除」）；
- 验证：跑 ContractDrivenApiTests（它以 openapi.json 为入参打每个操作，模块路由缺席当场红）。
