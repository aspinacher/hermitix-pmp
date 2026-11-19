---
name: hermitix-orbit-no-hardcode
description: 所有设计尽可能不用硬编码：配置/数据优先（sys_config·plugin.json·SQL 外置），代码里的字面量要有 Why；新项先问「能配置吗」
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 58cea1fe-8e48-43f5-b6a4-2eabafae2396
  modified: 2026-10-23T05:52:26.325Z
---

hermitix-orbit 的设计铁律：**所有设计尽可能不使用硬编码**。

**Why**：2026-10-23 我交付 S-60（roleGrants 模板补齐）后用户明示「所有的设计应该尽可能的不使用硬编码」。
此前已两次踩同族坑：S-60 模板键写 DEVELOPER 而库内真实角色是 CONTRIBUTOR（静默零权限）；
rust 分支 P-48 文档教跑已死的打包链。硬编码的病不在「写在代码里」，在**改一处别处不跟**——
以及**数据驱动的约定没有机器校验就必然漂移**。

**How to apply**（按优先级选实现形态）：
1. **行为开关/阈值/文案** → `sys_config`（热更，走 SystemConfig/SwitchableXxx 既有机制）；
2. **结构声明**（权限/菜单/授权/表） → `plugin.json` 清单 / SQL 外置 `sql/*.sql`（随插件版本化，不碰 Java）；
3. **兜底/降级语义**（表空回落之类） → 代码里**必须有**：①注释写明 Why 与取舍；②**可被数据压制**
   （表有值以表为准，代码只是默认档）；③**配套机械自检**（键与真实值互检，防静默漂移——
   如 compliance 的「roleGrants 键与内置角色一致」项）；
4. 实在必须写死的（平台自身常量，如错误码 1001-1007）→ **一处定义**，别处引用不复制。

**判断口诀**：新功能先问「这个值/行为将来会不会有人想改？」——会 → 配置或数据；
不会且属平台自身契约 → 常量一处定义。写完自查：grep 字面量，每个说得出 Why。

相关：[[hermitix-orbit-go-assistant-tool]]（V2-13 去硬编码待办）、[[hermitix-orbit-data-stack]]、
[[autonomy-when-to-decide]]（明显差距自己拍——含「做成可切换的」这一档）。
