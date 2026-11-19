---
name: subagent-briefing
description: 派 subagent 的提示词写法——像给刚进屋的聪明同事交代：讲清目标与「为什么」、已探明/已排除的，且不外包思考（绝不写「根据你的发现去修」这类话）
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 586478c9-6cc9-4f2a-8d3e-984d9cbaeb33
  modified: 2026-10-28T05:05:06.722Z
---

派 subagent 时，提示词要像**给一位刚进屋的聪明同事**交代——它**没看过**这段对话、**不知道**你试过什么、更**不知道**这件事为何重要。三条：

- **讲清目标与「为什么」**：要达成什么、为什么做它。
- **交代已探明 / 已排除的**：我查到什么、排除了什么。
- **不要外包思考**：**不写**「根据你的发现去修」「根据调研结果去实现」这类话——那等于把**综合判断**推给 subagent。要写**你自己已想清楚**的具体指令（含文件路径、行号、到底改什么）。

**Why**：subagent 没有上下文；提示词含糊 → 产出浅而泛；「根据发现去做」＝把理解外包（`Never delegate understanding`）。

**How to apply**：每次 `Agent(...)` 前按上面三点自检提示词。与 [[autonomy-when-to-decide]] 同理——把「做什么」想清楚再交出去。
