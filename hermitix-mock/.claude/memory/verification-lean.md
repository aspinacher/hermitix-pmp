---
name: verification-lean
description: 功能验证要适度——小改动只做针对性验证，全量 e2e 仅在大改动或用户要求时跑
metadata: 
  node_type: memory
  type: feedback
  originSessionId: d8b8bb41-f02d-4395-84c8-c4c10ecd080a
  modified: 2026-09-20T11:46:54.063Z
---

功能验证要适度，不要过度验证。

**Why:** 用户 2026-09-20 明确反馈「进行适当的功能验证，不要过度验证」——此前每轮小改动都跑全量 e2e 72 项（5 分钟+），浪费时间。

**How to apply:**
- 小改动（样式/文案/单函数）→ 针对性验证（语法检查 + 相关功能单点冒烟）
- 功能性改动 → 关键路径冒烟（登录 + 受影响页面的 API 链）
- 结构性/跨模块改动 或 用户要求 → 全量 e2e
- 提交前不强制全量；上一次全量通过后的小迭代可跳过

相关：[[llm-runtime-rules]]
