---
name: multi-consumer-hooks-need-list
description: 「组下线」类回调只留一个槽会被后注册者静默顶掉——本会话给 Go/Rust 的 Engine 补了多消费者，否则指标序列或闸表会静默泄漏
metadata:
  type: project
---

**生命周期钩子（组下线 / 资源释放 / 变更通知）若只设一个字段，新增第二个消费者时
必须改成列表——不能"替换"或"让新消费者自己另找时机"。**

**Why:** 2026-11-07 给 Go/Rust 补组级在途闸（`scriptMaxInflight`）时，需要"组下线时摘掉闸表"。
但 Engine 的 `onGroupRemoved` 已被指标占用（`m.ForgetGroup`，5 处启动路径都注册了）。

当时的两个选项都有毒：

- **替换** → 指标的 `ForgetGroup` 没人调 ⇒ 卸载组的 `/metrics` 序列**永久残留僵尸序列**
  （静默，无任何报错）；
- **不挂** → `gates` 表**只增不减**，且等不到放行的请求会永远挂着。

这类泄漏在本仓库是**惯犯**：CLAUDE.md 与《06》§4 都单独列了"组上下线要清计数"，
MQ 埋点、in-flight 计数都踩过。根因相同——**单槽钩子假设"只有一个消费者"**，
而实际情况是每加一个子系统就多一个。

**How to apply:**

- 看到 `private X onSomething;` + `setXxx(f)` 的 API，**新增消费者时直接改成 `List`**
  （保留 `Set` 作覆盖式兼容），并给每个消费者套 `recover/catch` —— 一个坏消费者不能拖死其余；
- Java 侧同理（本仓 Java 的组下线钩子目前仍是单槽，若后续要挂第二个消费者，照 Go/Rust
  这次的 `add_group_removed_hook` + `fire` 改法办）；
- 加一条**负向测试**：注册两个消费者，触发一次钩子，断言**两个都被调到**（只断言一个会
  在有人替换时静默通过）。

相关：[[three-end-consistency-status]]（三端差异清单，"已解决"常只落在一个端，
本坑同源——一处改了、另一端没改）。
