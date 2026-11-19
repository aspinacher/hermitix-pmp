---
name: library-first-antdx-echarts
description: 本项目做界面/可视化的偏好——优先用已选型的库（antd-x、echarts、dnd-kit、monaco），别用基础件手画；判断「有没有更好的 UI」先看现有页面结构
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 586478c9-6cc9-4f2a-8d3e-984d9cbaeb33
  modified: 2026-10-28T05:05:07.055Z
---

做界面 / 可视化时，**优先用项目已选型的库**，而不是拿基础件「手画」：

- **列表 / 表格 / 工具栏 / 按钮等** → 用 `antd` 与 **`antd-x`**（`ProTable` / `EditableProTable` / `X` 系列）的标准能力；
- **图表** → 用 **`echarts`**（不要自己拼 div 画图）；
- **拖拽** → `dnd-kit`；**代码编辑** → `monaco`。

并且，**先看当前页面是怎么搭的**（结构 / 组件），再判断「有没有更好的 UI」——不要脱离现状空谈。

**Why**：手搓基础件既费工、又与设计系统脱节；选型库自带一致性、交互与可访问性。

**How to apply**：新做或重构任何界面 / 图表前，先认准该场景对应的选型库、用其**高级组件**；「更好的 UI」的评估**以现有页面结构为起点**。合项目「公共件与复用」那条（一处实现、不重复造轮子）。
