---
name: wiring-a-check-to-a-hot-path-exposes-latent-crashes
description: 把只在校验工具里跑的代码接到 run 上，炸出了一条潜伏两年的 InvalidPathException——这是发现它的手段，不是引入它的原因
metadata:
  type: feedback
---

把一道只在校验工具里跑的检查接到**热路径**上，预期会炸——
炸出来的通常是潜伏缺陷，该修，而不是把接过去的那条撤回去。

2026-11-11 实例：我给 `run` 补了静态警告（因为 `run` 才是 CI 真正跑的，
而 `check` 只有人在检查脚本时才跑）。刚接上，一条既有测试立刻 rc=1，
剥出来是：

```
InvalidPathException: Illegal char <:> at index 13: {entity}_{seq:2}.txt
  at ScriptValidator.validateOutputPath
```

而那一行 `Path.of(path).isAbsolute()` **是上一轮我自己写的**。
病根：`{seq:N}` 的冒号在 Windows 上是非法路径字符，而 `{seq:N}`
恰是**最常见的模板写法**。于是 `check` 对最常见路径抛裸 JDK 异常：
无错误码、无中文说明、rc=2。

**Why**: 这条崩溃质量很差却躲了两年——因为**跑 `check` 的人本来就在检查脚本**，
撞上只会想"哦我写错了"；而 `run` 的用户会一头雾水。
"只在校验工具里跑"的代码，等于从未被真实路径验证过。

**How to apply**:
- 判绝对路径这类判断**不要构造 `Path`**：模板串（`{seq:2}`/`{param:x}`/
  `{值:字段}`）不是合法路径。用纯字符串（盘符 `C:\`/`C:/`、UNC `\\`、POSIX `/`）。
- 接到热路径后跑既有测试——**它们就是最好的探雷器**
  （`CompositeSplitDictParamTest` 内部调 `run`，一下子就炸了）。
- 修法要保留原有拦截能力：本例五种真绝对路径仍照旧报 SINK15，
  只是不再误伤模板。配正反两条用例，并注入"全部判为绝对路径"确认
  **既有反证也跟着红**（证明判定被新旧用例同时盯着）。
- 同类要顺手扫：任何对**未渲染模板串**调 `Path.of`/`Paths.get`/`toFile` 的地方
  都可能踩同一个坑（路径含 `{}`、冒号、`*`、`?`）。

相关：[[walkthrough-exit-code-is-not-proof]]、
[[fix-one-instance-of-a-class-then-resweep-the-class]]
