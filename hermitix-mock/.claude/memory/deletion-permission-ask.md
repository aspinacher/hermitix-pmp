---
name: deletion-permission-ask
description: 删除文件被权限拦截时先找用户授权，不要反复重试同一删除动作
metadata:
  node_type: memory
  type: feedback
  originSessionId: cabce2e1-5ddc-477a-810b-be6d21cbf020
  modified: 2026-10-01T16:17:24.031Z
---

删除文件若被权限系统拦截（工具返回拒绝），应**立即停下来向用户请求授权**，而不是反复重试同一删除动作。

**Why:** 反复重试不会改变权限结果，只消耗轮次、把真正的阻塞点淹没在噪音里（用户 2026-10-01 反馈：「无权限删除文件应该先找我授权而不是一直重试」）。

**How to apply:** 删除被拒时，用一句话说明「要删哪个文件、为什么删」，请用户授权，或改走别的方式（清空内容、移出目录）让其决定。若一次尝试就成功（如走 `python os.remove` 未被拦），照常继续。注意与 [[plugin-migration-retire-without-asking]] 区分：那条授权的是**要不要删**（迁移后删冗余文件不必问），本条讲的是**删除动作本身被权限拦住时怎么办**。
