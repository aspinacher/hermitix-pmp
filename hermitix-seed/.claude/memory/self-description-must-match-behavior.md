---
name: self-description-must-match-behavior
description: params()/describe() 这类自描述接口是表单与提示的唯一数据源，与真实行为不一致就是静默丢功能
metadata:
  type: feedback
---

**任何「自描述」接口（`Generator.params()`、`ParamSpec`、`GeneratorCatalog`）都与
真实行为一一对应，两个方向都不许漂。** 声明了代码不读 = 界面骗人；读了没声明 =
用户配不到且不报错。

**Why:** 2026-11-10 我在 hermitix-seed 写测试夹具时误用了 `str` 的 `prefix`，
造出来是随机字母——参数被静默忽略。顺着一查发现是系统性问题：`Generator.params()`
是 GUI/Web 字段表单的**唯一数据源**（`WorkspaceViewModel.paramFields` 与
`WebServer` 的 `/api/generators`），而实测 8 个内置生成器读了参数却完全不声明
（`seq` 的 `prefix/width/start/step`、`decimal` 的 `min/max/scale`……用户想配
只能手改脚本），另有 3 个声明了纯虚构的字段（`uscc.region`、`name.givenLength`
——后者标签还写着「1=固定」，最骗人的一种）。
最该记的是：`GeneratorCatalog` 的中文说明**早就写着「可配前缀/宽度」**，
两处自相矛盾却长期没人发现——因为这类不一致**不报错**。
相关：[[mechanical-refactor-hidden-references]]（同样属「元数据与实现漂移」）。

**How to apply:**
1. 新增/改生成器（或任何带自描述的组件）时，**改完立刻同步 `params()` 与
   `GeneratorParamsConsistencyTest` 的期望表**——那张表是手工维护的，
   靠 review 与测试双向卡住（声明 ⊆ 实读、实读 ⊆ 声明）。
2. **删自描述项之前先 grep 确认代码真的不读**。我删 `uscc.region` 前逐个复核，
   因此放过了 `email.domain` 和 `phone.prefix`——它们同样曾被列为嫌疑，但确有读取。
3. 说明文字（label/description）承诺的能力，必须真的能配；发现对不上时优先
   「让代码配到」而不是「删掉说明」。
4. 顺手发现的行为变更（如真实现 `givenLength` 会改变产物分布）**单独立项**，
   别夹带在补声明的提交里。
5. **修「文档说谎」要一次修完所有说谎处，别只修自己撞见的那处。**
   同一个 `Sink.params()` 无人调用的事实，散布在四处：接口 Javadoc、docs/06 §2.2
    （作者读设计）、docs/23 §6（作者读指南）、`plugin new` 生成的 README
   （作者第一眼看的东西）。我分两次提交才补齐——**第一处改完时就该 grep
    「还有哪些地方写着同样的承诺」**。
6. 自描述接口若**根本没有消费方**（如 `Sink.params()`），它比「声明错了」更糟：
   第三方作者照做完全白费。至少要在 Javadoc 写清「尚无调用方」，
   并在设计文档里登记为待决策，别留着假装它有用。
