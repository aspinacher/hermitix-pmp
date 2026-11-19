---
name: silent-failure-has-two-directions
description: 「配了不生效」有两个方向——声明了不读、写了没人读；后者我曾以为安全，实测 param set 全程不报错
metadata:
  type: feedback
---

一个配置"看着生效、实际无效"的失败模式有**两个方向**，堵一个不算完：

1. **声明了不读**：`Generator.params()` 登记了 `prefix/width`，代码却不读。
   症状是表单上画个没用的输入框（幽灵字段）。
2. **写了没人读**：用户写下一个任何生成器都不认的键。
   ——2026-11-11 实测：`param set <脚本> 人员 城市 unicorn 1` 照写进脚本，
   `check` 报「校验通过」0 条问题，`run` 照常产出，**退出码全 0**，
   `unicorn = 1` 就那么安静地躺在脚本里永不生效。

**Why**: 我原以为守住了方向 1（`GeneratorParamsConsistencyTest` 双向盯着），
方向 2 就是安全的。实际两个方向给用户的结果完全一样——白费力气且不报警。
方向 2 更隐蔽，因为它连"声明"都没有，静态分析不到。

**How to apply**: 每个**写配置的入口**都问一句「这个键有谁读？」。
`ParamService.write` 是 CLI/Web/GUI 三端共用的唯一落盘点，
加重载收 `GeneratorRegistry`，在**写盘之前**校验并列出可用参数
（只说"不让设"而说不出该设什么，等于没校验）。

两条边界：生成器未注册、或没实现 `params()` 自描述时**放行**——
那时无从判断，报错会把合法写入全挡住。宁可漏报，不要误报。
不传真注册表时行为与从前完全一致（非破坏性）。

推论：这类"静默失败"的共性是**没有任何断言为它红**。
所以每开一个新的写入口，都要配一条"非法键必须被拒"的测试，
并注入"退回不校验"确认它真的会红。

相关：[[self-description-must-match-behavior]]、[[suspect-your-own-fixture-first]]
