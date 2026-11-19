---
name: refactor-no-backcompat
description: 用户 2026-09-27 定：本阶段重构不兼容旧代码——旧名字/旧表结构直接换掉，不做迁移与兼容读
metadata:
  node_type: memory
  type: project
  originSessionId: 99f68e4d-3a0f-4597-b785-5af122a47581
  modified: 2026-09-27T07:11:41.580Z
---

用户 2026-09-27 明确指示：**重构时不需要兼容旧代码**。落到具体决定：

- `ansible-tasks` → `deploy-tasks`（S2/F2c）：**直接改表结构，放弃原规划的 `SchemaManager`
  一次性迁移**（旧表 `manager_ansible_tasks` 成惰性孤儿，删表由人工决定）。原先「建新表 + 搬数据 +
  保留旧表」的保守方案作废。
- `config/storage.yaml` → `config/bootstrap.yaml`（S1b-2）：删掉了旧名的兼容读垫片
  （`StorageSettings.LEGACY_FILE`），只认新名。
- 若确需保数据：用 S1c 的全量导出做一次人工备份，而不是在代码里留迁移分支。

**Why**：这是重构期（版本 0.0.1、历史已压平），兼容垫片会让旧名字/旧结构被永久固化，
且迁移分支本身是后续要维护的负担。

**How to apply**：改动命名或表结构时不要再写「旧名照读 / 旧表搬数据」这类分支；
验收里也不要出现「迁移后数据不丢」这种要求。相关规划正文已同步标注（《任务优先级重排》
S2 小节与风险表、待确认项）。见 [[project-roadmap-phases]]、[[llm-runtime-rules]]。
