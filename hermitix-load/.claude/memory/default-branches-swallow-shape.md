---
name: default-branches-swallow-shape
description: 类型转换的 default 分支是最常见的静默降级点——"table: 0x..." 让嵌套报文整段丢失且无人报错
metadata:
  type: feedback
---

写 `switch` 转换（尤其语言边界：Lua/JSON/C）时，**default 分支不要用
`v.String()` 兜底**。它对简单标量无害，对复合类型会把结构降级成
一个看着合法的字符串，于是**没有任何一方会报错，只是数据丢了**。

**Why:** 2026-11-10 修 `pkg/lua` 的 `luaToAny`。它的 default 是
`return v.String()`，而 Lua 表的 `String()` 是 `"table: 0x776322be120"`。
于是 `api.send("发包", {header={len=10}})` 交给驱动的是
`map[string]any{"header": "table: 0x..."}`。

**为什么这类 bug 特别难查**：驱动收到的是**合法值**（一个字符串），
不会报错，只是拼出来的报文缺了整段。驱动侧看到"header 是个怪字符串"，
脚本作者以为表已透传——两边认知对不上，没有一方会报错。
比"字段缺失"更难查，因为确实有个值在那里。

**How to apply:**
- 转换函数逐个类型列 case：nil / string / bool / number /
  **table（复合类型）** / default 留给真正意外的类型。
- 复合类型要区分 map 与数组：键全是连续整数 `1..n` → 有序数组
  （消费者按顺序读；转 map 会丢顺序，而 map 遍历还是随机的）。
- **递归必须防环**：`t.self = t` 会无限递归，栈溢出的表现是
  进程在半路崩，很难联想到是脚本一行自引用。
  用一个 `seen map[*T]bool`，撞环返回 nil，外层字段仍完整。
- 兜底断言写"结果里不该出现 X"（如 `strings.Contains(dump, "table:")`），
  比逐形状断言覆盖得全——它抓"我没想到的形状"。
- **别让单测只覆盖扁平结构**：`pkg/lua` 原有的 send 测试早就有，
  但它只测 `{payload="hello", seq=7, urgent=true}` 一层，
  恰好绕开了 default 分支。加一条嵌套的就红了。

相关：[[verify-behavior-not-return-values]]、
[[zero-coverage-packages-hide-real-bugs]]。

## 修一侧转换 bug，要把对侧也跑一遍

同日修的第二处（`977fe5b`）就是这个教训的例证。
`pkg/lua` 有一对互逆转换：

| 方向 | 函数 | 问题 |
|---|---|---|
| Lua → Go | `luaToAny` | 嵌套表 → `"table: 0x..."`（4c02549 修） |
| Go → Lua | `anyToLua` | map → `"map[a:1 b:x]"` 文本 |

修完前者后，**后者才显形**：`ctx:set("cfg", {a=1})` 存的是 map，
`ctx:get("cfg")` 读回来是那段文本。而修之前它藏得很深——
存进去的本来就是 `"table: 0x..."`，读回来是文本倒像"一致"的。

**判据**：语言/序列化边界上的转换函数几乎总是成对的
（encode/decode、marshal/unmarshal、toGo/fromGo）。
修其一，立刻给另一侧写一条**往返测试**（`set` 再 `get`，
比对两边的形状）。单侧测试全绿不代表边界是对的。
