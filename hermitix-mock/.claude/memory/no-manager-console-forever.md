---
name: no-manager-console-forever
description: 管理台已彻底移除且不再规划（2026-10-11 用户明确）；所有管台相关记忆条目已过时作废
metadata:
  node_type: memory
  type: project
  originSessionId: 380c7abc-66a9-4c19-a01a-6502eaec184e
  modified: 2026-10-11T14:07:28.289Z
---

用户 2026-10-11 明确：**本项目不需要管理台**。管台代码已于 2026-10-08 移除；2026-10-11 进一步清除了所有残留——
文档/注释里的管台引用、`.scratch/manager-redo/` 重做规格、本地备份分支 `manager-pre-removal-20261008` 与
tag `pre-manager-removal-20261008`、以及四条含管台基线的 `framework/*` 分支（已从 main 重建为无管台形态，
宿主入口 `--mode=` 必填、无默认值，无 Manager 分支）。

**Why:** 用户两次强调（先「彻底移除管台相关内容」，再澄清「我要求的是移除管台，当前项目不需要管台」）——
不是「移除待重做」，而是**不再规划**。此前文档保留的「管台将按新要求重做」说法已被删。

**How to apply:** 不要再提「管台重做」；涉及管理/观测能力时按「外部采集端/观测 API」表述。
历史记忆中以下条目全部**作废**（描述的管台代码/页面/插件已不存在）：
[[manager-console-refactor-2026-09]]、[[menu-db-driven-refactor]]、[[manager-deploy-testing-convention]]、
[[project-stub-instance-model]]、[[plugin-line-progress]]、[[plugin-migration-retire-without-asking]]。
本地远端注意：gitee 已更新（main + 新 framework/*）；origin（内网 10.110.110.2）暂不可达，
其上的旧 framework/*（含管台）与 main 落后 356 提交，网络恢复后需 force-push 同步。
