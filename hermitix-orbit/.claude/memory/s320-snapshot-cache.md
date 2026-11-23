---
name: s320-snapshot-cache
description: "useSyncExternalStore 的 getSnapshot 必须返回稳定引用：每次调用造新对象 ⇒ React #185 无限重绘"
metadata:
  node_type: memory
  type: project
---

# S-320：useSyncExternalStore 快照必须缓存

**现象**：凡渲染订阅组件的页面整页进错误边界（「页面出错」+ Minified React error #185）——S-129 覆盖层 useTextOverrideState 上线后，snapshot() 每次调用返回新对象 { locale, overrides, version }。

**Why**：useSyncExternalStore 用 Object.is 比对 getSnapshot 返回值判定是否需要重渲染；引用不稳定 ⇒ React 判定「快照一直在变」⇒ 无限重绘。React 官方文档明确要求 getSnapshot 返回缓存值。

**How to apply**：
- 模块级 store 的 getSnapshot 一律配 cachedSnapshot 变量，只在 emit()（状态变更广播）时置空重建；
- 新写任何 useSyncExternalStore 接入点，先看这条；浏览器层 e2e（如 e2e/verify-s129-hint-texts.mjs）是唯一能揭出它的验证——API 冒烟打不出来。
